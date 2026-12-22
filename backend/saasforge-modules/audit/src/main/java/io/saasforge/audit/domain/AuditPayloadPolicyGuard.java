package io.saasforge.audit.domain;

import io.saasforge.audit.event.AuditPayloadPersistencePolicy;
import io.saasforge.audit.event.AuditPayloadSensitivity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public final class AuditPayloadPolicyGuard {

    private static final Set<String> PUBLICATION_REQUEST_FIELDS = Set.of("operationId", "targetScope", "targetAppId", "targetTenantId",
            "resourceType", "resourceKey", "revisionId", "contentRevision", "publicationAction", "reason");
    private static final Set<String> PUBLICATION_RESULT_FIELDS = Set.of("callOutcome", "resultRevisionId", "failureCode");

    private static final Map<String, Set<String>> FULL_INTERNAL_ACTION_FIELD_CONTRACTS = Map.of(
            "data_exchange.query.retire", Set.of("retirementReason"),
            "data_exchange.data_source.retire", Set.of("retirementReason")
    );

    private static final Map<String, Set<String>> RETENTION_SUMMARY_ACTION_FIELD_CONTRACTS = Map.of(
            "internal_delete:data_retention_cleanup", Set.of(
                    "executionReference", "dryRun", "tenantCount", "candidateCount", "deletedCount",
                    "heldCount", "blockedCount", "failedTargetCount", "targetCount", "truncated"
            ),
            "internal_read:data_retention_dry_run", Set.of(
                    "executionReference", "dryRun", "tenantCount", "candidateCount", "deletedCount",
                    "heldCount", "blockedCount", "failedTargetCount", "targetCount", "truncated"
            ),
            "internal_create:data_retention_hold", Set.of("holdId", "targetCode"),
            "internal_update:data_retention_hold_release", Set.of("holdId", "targetCode")
    );

    private static final Set<String> FILE_ASSET_SECRET_REF_FIELDS = Set.of(
            "executionReference",
            "fileCode",
            "fileOwnerTenantId",
            "bizType",
            "bizId",
            "sourceAction"
    );

    private static final Set<String> FILE_ASSET_FALLBACK_SOURCE_ACTIONS = Set.of(
            "upload_presigned",
            "complete_upload",
            "reserve_internal_upload",
            "complete_internal_upload",
            "metadata_binding",
            "upload_direct",
            "upload",
            "replace",
            "attach_processing_binding",
            "internal_artifact_grant_created",
            "internal_artifact_finalized",
            "internal_artifact_direct_created"
    );

    private static final Set<String> FILE_ASSET_PROCESSING_SOURCE_ACTIONS = Set.of(
            "internal_processing:ai",
            "internal_processing:file-parse-archive-input",
            "internal_processing:file-parse-input",
            "internal_processing:file-parse-input-validate",
            "internal_processing:file-parse-preprocess-v2",
            "internal_processing:file-parse-artifact-preview",
            "internal_processing:file-parse-ocr-extract",
            "internal_processing:file-parse-stage-input-validate",
            "internal_processing:file-parse-stage-preprocess",
            "internal_processing:file-parse-stage-extract",
            "internal_processing:file-parse-stage-normalize",
            "internal_processing:file-parse-stage-business-match",
            "internal_processing:file-parse-stage-business-validate",
            "internal_processing:file-parse-stage-build-candidate",
            "internal_processing:file-parse-stage-restore",
            "internal_processing:file-parse-workspace-artifact-extract",
            "internal_processing:file-parse-multimodal-ai",
            "internal_processing:ocr",
            "internal_processing:document_template_source",
            "internal_processing:data-exchange:exchange_template_source",
            "internal_processing:data-exchange:import_source",
            "internal_processing:data-exchange:export_result",
            "internal_processing:data-exchange:import_error_report"
    );
    private static final String FILE_ASSET_SANDBOX_INPUT_SOURCE_ACTION_PREFIX = "internal_processing:sandbox-input:";

    private static final Set<String> FILE_ASSET_DELETE_SOURCE_ACTIONS = Set.of(
            "discard_upload",
            "internal_delete:data_retention_cleanup"
    );

    private static final Pattern FILE_REFERENCE_TOKEN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");
    private static final Pattern FILE_BIZ_TYPE_TOKEN = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,127}");

    private AuditPayloadPolicyGuard() {
    }

    public static Map<String, Object> validate(
            String action,
            String resourceType,
            AuditPayloadSensitivity sensitivity,
            AuditPayloadPersistencePolicy policy,
            Map<String, Object> payload
    ) {
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(resourceType, "resourceType must not be null");
        Objects.requireNonNull(sensitivity, "payloadSensitivity must not be null");
        Objects.requireNonNull(policy, "payloadPersistencePolicy must not be null");
        Map<String, Object> requiredPayload = deepCopyAndFreeze(Objects.requireNonNull(payload, "payload must not be null"));
        if (policy == AuditPayloadPersistencePolicy.NONE) {
            return Map.of();
        }
        if (sensitivity == AuditPayloadSensitivity.SECRET_REF) {
            if (policy != AuditPayloadPersistencePolicy.SUMMARY_ONLY) {
                throw new IllegalArgumentException("SECRET_REF payload persistence only supports NONE and SUMMARY_ONLY");
            }
            validateSecretReferences(action, resourceType, requiredPayload, "payload");
            return requiredPayload;
        }
        if (policy == AuditPayloadPersistencePolicy.FULL_INTERNAL
                && sensitivity != AuditPayloadSensitivity.PUBLIC
                && sensitivity != AuditPayloadSensitivity.INTERNAL) {
            throw new IllegalArgumentException("FULL_INTERNAL payload persistence requires PUBLIC or INTERNAL sensitivity");
        }
        return switch (policy) {
            case SUMMARY_ONLY -> {
                validateSummary(action, requiredPayload, "payload");
                yield requiredPayload;
            }
            case MASKED -> {
                validateMasked(requiredPayload, "payload");
                yield requiredPayload;
            }
            case FULL_INTERNAL -> {
                validateFullInternal(action, resourceType, requiredPayload);
                yield requiredPayload;
            }
            case NONE -> Map.of();
        };
    }

    private static void validateSummary(String action, Map<String, Object> payload, String path) {
        Set<String> actionContract = RETENTION_SUMMARY_ACTION_FIELD_CONTRACTS.get(action);
        if (actionContract != null) {
            validateRetentionSummary(actionContract, payload, path);
            return;
        }
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            validateStructuredField(entry.getKey(), entry.getValue(), path, false, false);
        }
    }

    private static void validateRetentionSummary(
            Set<String> allowedFields,
            Map<String, Object> payload,
            String path
    ) {
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            String fieldPath = path + "." + entry.getKey();
            if (!allowedFields.contains(entry.getKey())) {
                throw new IllegalArgumentException("retention audit payload field is not allowed: " + fieldPath);
            }
            rejectGloballyProhibitedPlaintext(entry.getKey(), entry.getValue(), fieldPath);
            validateReferenceValue(entry.getValue(), fieldPath);
        }
    }

    private static void validateMasked(Map<String, Object> payload, String path) {
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            validateStructuredField(entry.getKey(), entry.getValue(), path, true, false);
        }
    }

    private static void validateSecretReferences(
            String action,
            String resourceType,
            Map<String, Object> payload,
            String path
    ) {
        if (isFileAssetSecretReferenceContract(action, resourceType)) {
            validateFileAssetSecretReferences(payload, path);
            return;
        }
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            String fieldName = entry.getKey();
            String fieldPath = path + "." + fieldName;
            rejectGloballyProhibitedPlaintext(fieldName, entry.getValue(), fieldPath);
            if (isFileAssetSecretReferenceField(fieldName)) {
                throw new IllegalArgumentException("File audit SECRET_REF payload field is not allowed: " + fieldPath);
            }
            if (!isSecretReferenceField(fieldName)) {
                throw new IllegalArgumentException("SECRET_REF payload field is not allowed: " + fieldPath);
            }
            validateReferenceValue(entry.getValue(), fieldPath);
        }
    }

    private static void validateFileAssetSecretReferences(Map<String, Object> payload, String path) {
        if (!payload.containsKey("fileCode") || !payload.containsKey("sourceAction")) {
            throw new IllegalArgumentException("File audit SECRET_REF payload requires fileCode and sourceAction");
        }
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            String fieldName = entry.getKey();
            String fieldPath = path + "." + fieldName;
            if (!FILE_ASSET_SECRET_REF_FIELDS.contains(fieldName)) {
                throw new IllegalArgumentException("File audit SECRET_REF payload field is not allowed: " + fieldPath);
            }
            switch (fieldName) {
                case "fileCode", "bizId", "executionReference" -> validateFileReferenceToken(entry.getValue(), fieldPath);
                case "bizType" -> validateFileBizTypeToken(entry.getValue(), fieldPath);
                case "sourceAction" -> validateFileSourceAction(entry.getValue(), fieldPath);
                case "fileOwnerTenantId" -> {
                    if (!(entry.getValue() instanceof String ownerTenantId)
                            || !isCanonicalIdentifier(fieldName, ownerTenantId)) {
                        throw new IllegalArgumentException("file owner tenant reference must be a positive Long string: " + fieldPath);
                    }
                }
                default -> throw new IllegalArgumentException("File audit SECRET_REF payload field is not allowed: " + fieldPath);
            }
        }
    }

    private static boolean isFileAssetSecretReferenceContract(String action, String resourceType) {
        return action.startsWith("file.asset.") && resourceType.equals("file_asset");
    }

    private static boolean isFileAssetSecretReferenceField(String fieldName) {
        return switch (normalize(fieldName)) {
            case "filecode", "fileownertenantid", "biztype", "bizid", "sourceaction" -> true;
            default -> false;
        };
    }

    private static void validateFileReferenceToken(Object value, String path) {
        if (!(value instanceof String text) || !FILE_REFERENCE_TOKEN.matcher(text).matches()) {
            throw new IllegalArgumentException("file audit reference must be a code token: " + path);
        }
    }

    private static void validateFileBizTypeToken(Object value, String path) {
        if (!(value instanceof String text) || !FILE_BIZ_TYPE_TOKEN.matcher(text).matches()) {
            throw new IllegalArgumentException("file audit bizType must be a code token: " + path);
        }
    }

    private static void validateFileSourceAction(Object value, String path) {
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException("sourceAction must be a known file action: " + path);
        }
        String normalizedAction = text.toLowerCase(Locale.ROOT);
        if (normalizedAction.equals("preview")
                || normalizedAction.equals("download")
                || normalizedAction.equals("delete")
                || FILE_ASSET_FALLBACK_SOURCE_ACTIONS.contains(normalizedAction)
                || FILE_ASSET_PROCESSING_SOURCE_ACTIONS.contains(normalizedAction)
                || isSandboxInputProcessingSourceAction(normalizedAction)
                || FILE_ASSET_DELETE_SOURCE_ACTIONS.contains(normalizedAction)) {
            return;
        }
        throw new IllegalArgumentException("sourceAction must be a known file action: " + path);
    }

    private static boolean isSandboxInputProcessingSourceAction(String normalizedAction) {
        if (!normalizedAction.startsWith(FILE_ASSET_SANDBOX_INPUT_SOURCE_ACTION_PREFIX)) {
            return false;
        }
        String purpose = normalizedAction.substring(FILE_ASSET_SANDBOX_INPUT_SOURCE_ACTION_PREFIX.length());
        return !purpose.isBlank() && FILE_REFERENCE_TOKEN.matcher(purpose).matches();
    }

    private static void validateStructuredField(
            String fieldName,
            Object value,
            String path,
            boolean allowMasked,
            boolean nested
    ) {
        String fieldPath = path + "." + fieldName;
        if (allowMasked && isMaskedField(fieldName)) {
            validateMaskedValue(value, fieldPath);
            return;
        }
        rejectGloballyProhibitedPlaintext(fieldName, value, fieldPath);
        if (!isSummaryField(fieldName)) {
            throw new IllegalArgumentException("payload field is not allowed: " + fieldPath);
        }
        validateSummaryValue(fieldName, value, fieldPath, nested);
    }

    private static void validateSummaryValue(String fieldName, Object value, String path, boolean nested) {
        if (value instanceof Map<?, ?> map && isSummaryContainer(fieldName) && !nested) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                validateStructuredField(String.valueOf(entry.getKey()), entry.getValue(), path, false, true);
            }
            return;
        }
        if (value instanceof Iterable<?> values && isPluralSummaryField(fieldName)) {
            for (Object item : values) {
                validateReferenceValue(item, path);
            }
            return;
        }
        validateReferenceValue(value, path);
    }

    private static void validateReferenceValue(Object value, String path) {
        if (value instanceof Number || value instanceof Boolean) {
            return;
        }
        if (value instanceof String text
                && !text.isBlank()
                && text.length() <= 256
                && text.matches("[A-Za-z0-9._:/#=+-]+")) {
            return;
        }
        throw new IllegalArgumentException("payload value must be a structured reference or summary value: " + path);
    }

    private static void validateMaskedValue(Object value, String path) {
        if (!(value instanceof String text) || text.isBlank() || !containsMaskMarker(text)) {
            throw new IllegalArgumentException("masked payload value must contain a visible mask marker: " + path);
        }
    }

    private static void validateFullInternal(String action, String resourceType, Map<String, Object> payload) {
        if (action.equals("metadata.publication.requested") || action.equals("metadata.publication.completed")) {
            validatePublicationAudit(action, payload);
            return;
        }
        if (payload.isEmpty()) {
            return;
        }
        Set<String> allowedFields = consolidatedActionFields(action, resourceType);
        if (allowedFields != null) validateConsolidatedValues(payload);
        if (allowedFields == null) allowedFields = FULL_INTERNAL_ACTION_FIELD_CONTRACTS.get(action);
        if (allowedFields == null) {
            throw new IllegalArgumentException("FULL_INTERNAL action has no explicit payload contract: " + action);
        }
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            if (!allowedFields.contains(entry.getKey())) {
                throw new IllegalArgumentException("FULL_INTERNAL payload field is not allowed for action: " + entry.getKey());
            }
        }
        validateFullInternalValues(payload, "payload");
    }

    /** Exact capability actions retain only immutable state/reference snapshots, never native content. */
    private static Set<String> consolidatedActionFields(String action, String resourceType) {
        return switch (resourceType) {
            case "MESSAGE_EVENT_RULE" -> action.equals("STATUS_CHANGED")
                    ? Set.of("previousStatus", "nextStatus", "publishedRevisionId", "versionNo", "ownerScope", "ownerAppId", "ownerTenantId", "sessionId") : null;
            case "METADATA_RELEASE_ATTACHMENT" -> Set.of("ATTACHMENT_RESERVED", "ATTACHMENT_DISCARDED", "ATTACHMENT_FILE_RESERVED",
                    "ATTACHMENT_TRANSFER_CLAIMED", "ATTACHMENT_RECEIVED", "ATTACHMENT_TRANSFER_FAILED").contains(action)
                    ? Set.of("installationId", "afterDigest", "versionNo", "nextState", "previousState", "ownerScope", "ownerAppId", "ownerTenantId", "executionReference", "sessionId") : null;
            case "METADATA_RELEASE_INSTALLATION" -> Set.of("PREFLIGHTED", "READY").contains(action) ? releaseActionFields() : null;
            case "INSTALLED_ARTIFACT" -> action.equals("INSTALLED") ? releaseActionFields() : null;
            case "METADATA_RELEASE" -> Set.of("BOUND_ENVIRONMENT", "ROLLOUT_FULL_RELEASED", "ROLLOUT_WHITELIST_RELEASED", "ROLLOUT_PAUSED",
                    "ROLLOUT_ROLLED_BACK", "ROLLOUT_ROLLBACK_REJECTED", "METADATA_APPLICATION_APPLY", "METADATA_APPLICATION_REVERT",
                    "METADATA_APPLICATION_APPLY_FAILED", "METADATA_APPLICATION_REVERT_FAILED").contains(action) ? releaseActionFields() : null;
            default -> null;
        };
    }

    private static void validateConsolidatedValues(Map<String, Object> payload) {
        for (var entry : payload.entrySet()) {
            String field = entry.getKey();
            Object value = entry.getValue();
            if (field.endsWith("Id") || field.equals("versionNo") || field.equals("revision")) {
                if (!(value instanceof Long || value instanceof Integer) || ((Number) value).longValue() < (field.endsWith("Id") ? 1 : 0))
                    throw new IllegalArgumentException("Invalid consolidated action number: " + field);
            } else if (field.equals("reason")) {
                if (!(value instanceof String text) || text.isBlank() || text.length() > 1000 || text.chars().anyMatch(Character::isISOControl))
                    throw new IllegalArgumentException("Invalid bounded action reason");
            } else if (field.endsWith("Digest")) {
                if (!(value instanceof String text) || !text.matches("(?:sha256:)?[0-9a-f]{64}"))
                    throw new IllegalArgumentException("Invalid action digest: " + field);
            } else if (field.equals("executionReference")) {
                if (!(value instanceof String text) || text.isBlank() || text.length() > 200 || text.chars().anyMatch(Character::isISOControl))
                    throw new IllegalArgumentException("Invalid action execution reference");
            } else {
                Set<String> allowed = switch (field) {
                    case "ownerScope" -> Set.of("APP", "TENANT", "GLOBAL");
                    case "requestedByType" -> Set.of("SYS_USER", "SYSTEM");
                    case "previousStatus", "nextStatus" -> Set.of("ENABLED", "DISABLED");
                    case "previousState", "nextState" -> Set.of("RESERVED", "TRANSFERRING", "AVAILABLE", "FAILED", "DISCARDED");
                    default -> Set.of();
                };
                if (!(value instanceof String text) || !allowed.contains(text))
                    throw new IllegalArgumentException("Invalid consolidated action field: " + field);
            }
        }
    }

    private static Set<String> releaseActionFields() {
        return Set.of("installationId", "executionReference", "beforeDigest", "afterDigest", "reason", "sessionId",
                "requestedByType", "requestedById", "requestSessionId");
    }

    private static void validatePublicationAudit(String action, Map<String, Object> payload) {
        boolean completed = action.equals("metadata.publication.completed");
        for (var field : payload.keySet()) {
            if (!PUBLICATION_REQUEST_FIELDS.contains(field) && !(completed && PUBLICATION_RESULT_FIELDS.contains(field))) {
                throw new IllegalArgumentException("Publication audit field is not allowed: " + field);
            }
        }
        for (String field : Set.of("operationId", "targetScope", "resourceType", "resourceKey", "contentRevision", "publicationAction", "reason")) {
            if (!(payload.get(field) instanceof String text) || text.isBlank()) throw new IllegalArgumentException("Publication audit field required: " + field);
        }
        if (((String) payload.get("reason")).length() > 1000 || ((String) payload.get("contentRevision")).length() > 2048) {
            throw new IllegalArgumentException("Publication audit reason or content revision exceeds limit");
        }
        positivePublicationId(payload, "revisionId");
        String scope = (String) payload.get("targetScope");
        if (!Set.of("GLOBAL", "APP", "TENANT").contains(scope)) throw new IllegalArgumentException("Invalid publication target scope");
        if (!scope.equals("GLOBAL")) positivePublicationId(payload, "targetAppId");
        else if (payload.containsKey("targetAppId")) throw new IllegalArgumentException("Global publication has no owner App");
        if (scope.equals("TENANT")) positivePublicationId(payload, "targetTenantId");
        else if (payload.containsKey("targetTenantId")) throw new IllegalArgumentException("Shared publication has no owner tenant");
        if (completed) {
            if ("SUCCESS".equals(payload.get("callOutcome"))) {
                positivePublicationId(payload, "resultRevisionId");
                if (payload.containsKey("failureCode")) throw new IllegalArgumentException("Successful publication call has no failure code");
            } else if ("FAILURE".equals(payload.get("callOutcome"))) {
                if (!(payload.get("failureCode") instanceof String code) || !code.matches("[A-Za-z0-9_.:-]{1,200}") || payload.containsKey("resultRevisionId")) {
                    throw new IllegalArgumentException("Failed publication call requires only a failure code");
                }
            } else throw new IllegalArgumentException("Publication call outcome required");
        }
        // This field is an opaque version selector produced by the native history provider, never configuration content.
        String revision = (String) payload.get("contentRevision");
        if (!revision.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,2047}")) throw new IllegalArgumentException("Publication revision must be an opaque version reference");
        for (var entry : payload.entrySet()) {
            if (entry.getKey().equals("contentRevision")) continue;
            if (entry.getKey().equals("resourceKey") && entry.getValue() instanceof String key && isCanonicalIdentifier("resourceId", key)) continue;
            rejectGloballyProhibitedPlaintext(entry.getKey(), entry.getValue(), "payload." + entry.getKey());
        }
    }

    private static void positivePublicationId(Map<String, Object> payload, String field) {
        Object value = payload.get(field);
        String text = value == null ? "" : value.toString();
        if (!(value instanceof Number || value instanceof String) || !text.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException("Positive publication ID required: " + field);
        try { Long.parseLong(text); }
        catch (NumberFormatException invalid) { throw new IllegalArgumentException("Publication ID exceeds bigint: " + field, invalid); }
    }

    private static void validateFullInternalValues(Object value, String path) {
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String fieldName = String.valueOf(entry.getKey());
                String fieldPath = path + "." + fieldName;
                rejectGloballyProhibitedPlaintext(fieldName, entry.getValue(), fieldPath);
                validateFullInternalValues(entry.getValue(), fieldPath);
            }
            return;
        }
        if (value instanceof Iterable<?> values) {
            int index = 0;
            for (Object item : values) {
                validateFullInternalValues(item, path + "[" + index + "]");
                index++;
            }
        }
    }

    private static boolean isSummaryField(String fieldName) {
        String normalized = normalize(fieldName);
        if (isSummaryContainer(normalized)) {
            return true;
        }
        return endsWithAny(
                normalized,
                "id", "ids", "code", "codes", "ref", "refs", "reference", "references",
                "hash", "hashes", "digest", "digests", "count", "counts", "status", "statuses",
                "type", "types", "version", "versions", "result", "results", "action", "actions", "outcome", "outcomes", "errorcode", "failurecode"
        );
    }

    private static boolean isSecretReferenceField(String fieldName) {
        String normalized = normalize(fieldName);
        return endsWithAny(
                normalized,
                "id", "ids", "code", "codes", "ref", "refs", "reference", "references",
                "hash", "hashes", "digest", "digests"
        );
    }

    private static boolean isPluralSummaryField(String fieldName) {
        String normalized = normalize(fieldName);
        return endsWithAny(normalized, "ids", "codes", "refs", "references", "hashes", "digests", "counts", "actions", "outcomes");
    }

    private static boolean isSummaryContainer(String fieldName) {
        String normalized = normalize(fieldName);
        return normalized.equals("summary")
                || normalized.equals("summaries")
                || normalized.equals("references")
                || normalized.equals("results");
    }

    private static Map<String, Object> deepCopyAndFreeze(Map<String, Object> payload) {
        Map<String, Object> copied = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), "payload key must not be null");
            copied.put(key, deepCopyAndFreeze(entry.getValue()));
        }
        return Map.copyOf(copied);
    }

    private static Object deepCopyAndFreeze(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copied = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("payload object key must be a string");
                }
                copied.put(key, deepCopyAndFreeze(entry.getValue()));
            }
            return Map.copyOf(copied);
        }
        if (value instanceof Iterable<?> values) {
            List<Object> copied = new ArrayList<>();
            for (Object item : values) {
                copied.add(deepCopyAndFreeze(item));
            }
            return List.copyOf(copied);
        }
        return Objects.requireNonNull(value, "payload value must not be null");
    }

    private static boolean isMaskedField(String fieldName) {
        String normalized = normalize(fieldName);
        return normalized.startsWith("masked")
                || normalized.endsWith("mask")
                || normalized.endsWith("masked")
                || normalized.endsWith("masktext");
    }

    private static boolean containsMaskMarker(String value) {
        return value.indexOf('*') >= 0 || value.indexOf('x') >= 0 || value.indexOf('X') >= 0;
    }

    private static boolean isGloballyProhibited(String fieldName, Object value) {
        String normalized = normalize(fieldName);
        if (isCanonicalDigestPayload(normalized, value)) {
            return false;
        }
        if (containsAny(
                normalized,
                "bank", "account", "card", "identity", "passport", "certificate", "address",
                "token", "password", "secret", "credential", "cookie", "ocr", "content",
                "aiinput", "aioutput", "privatekey", "keymaterial", "fileurl", "permanenturl"
        ) || normalized.startsWith("raw")
                || normalized.startsWith("plain")
                || normalized.startsWith("full")
                || (normalized.startsWith("ai") && (normalized.contains("full") || normalized.contains("text")))
                || (normalized.contains("supplier") && (normalized.contains("raw") || normalized.contains("payload")))) {
            return true;
        }
        if (containsProhibitedPlaintextValue(fieldName, value)) {
            return true;
        }
        if (isPersonalField(normalized)) {
            return !isMaskedField(fieldName) || !(value instanceof String text && containsMaskMarker(text));
        }
        return false;
    }

    private static void rejectGloballyProhibitedPlaintext(String fieldName, Object value, String fieldPath) {
        if (isGloballyProhibited(fieldName, value)) {
            throw new IllegalArgumentException("prohibited audit payload field: " + fieldPath);
        }
    }

    private static boolean containsProhibitedPlaintextValue(String fieldName, Object value) {
        if (value instanceof String text) {
            if (isCanonicalDigestPayload(normalize(fieldName), text)
                    || isCanonicalIdentifier(fieldName, text)) {
                return false;
            }
            String normalized = text.trim().toLowerCase(Locale.ROOT);
            return normalized.startsWith("http://")
                    || normalized.startsWith("https://")
                    || normalized.startsWith("s3://")
                    || normalized.startsWith("oss://")
                    || normalized.startsWith("gs://")
                    || text.matches("\\d{13,}")
                    || text.matches("\\d{17}[0-9Xx]");
        }
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (containsProhibitedPlaintextValue(String.valueOf(entry.getKey()), entry.getValue())) {
                    return true;
                }
            }
            return false;
        }
        if (value instanceof Iterable<?> values) {
            for (Object item : values) {
                if (containsProhibitedPlaintextValue(fieldName, item)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isCanonicalIdentifier(String fieldName, String value) {
        String normalized = normalize(fieldName);
        if (!endsWithAny(normalized, "id", "ids") || !value.matches("[1-9][0-9]{0,18}")) {
            return false;
        }
        try {
            return Long.parseLong(value) > 0;
        } catch (NumberFormatException exception) {
            return false;
        }
    }

    private static boolean isCanonicalDigestPayload(String normalizedFieldName, Object value) {
        if (!isCanonicalDigestField(normalizedFieldName)) {
            return false;
        }
        if (value instanceof String text) {
            return isLowercaseHex64(text);
        }
        if (value instanceof Iterable<?> values) {
            for (Object item : values) {
                if (!(item instanceof String text) || !isLowercaseHex64(text)) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    private static boolean isCanonicalDigestField(String normalizedFieldName) {
        return endsWithAny(normalizedFieldName, "hash", "hashes", "digest", "digests");
    }

    private static boolean isLowercaseHex64(String value) {
        return value.matches("[0-9a-f]{64}");
    }

    private static boolean isPersonalField(String normalized) {
        return normalized.contains("phone")
                || normalized.contains("email")
                || normalized.contains("birthdate")
                || normalized.contains("dateofbirth")
                || normalized.equals("name")
                || normalized.contains("fullname")
                || normalized.contains("firstname")
                || normalized.contains("lastname")
                || normalized.contains("givenname")
                || normalized.contains("familyname")
                || normalized.contains("customername")
                || normalized.contains("username")
                || normalized.contains("actorname")
                || normalized.contains("recipientname")
                || normalized.contains("suppliername")
                || normalized.contains("contactname")
                || normalized.contains("employeename")
                || normalized.contains("personname")
                || (normalized.endsWith("name")
                && !normalized.equals("filename")
                && !normalized.equals("resourcename")
                && !normalized.equals("typename")
                && !normalized.equals("codename"));
    }

    private static boolean containsAny(String value, String... candidates) {
        for (String candidate : candidates) {
            if (value.contains(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static boolean endsWithAny(String value, String... candidates) {
        for (String candidate : candidates) {
            if (value.endsWith(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String value) {
        return value.replaceAll("[^A-Za-z0-9]", "").toLowerCase();
    }
}
