package io.saasforge.fileparsing.adapter.managedfunction;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import io.saasforge.fileparsing.core.stage.FileParseResourceProfile;
import io.saasforge.fileparsing.core.stage.FileParseSafeError;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.stage.FileParseOutputUpload;
import io.saasforge.fileparsing.core.stage.StageCompletion;
import io.saasforge.fileparsing.core.stage.StageInputArtifactRef;
import io.saasforge.fileparsing.core.stage.StageInvocation;

import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class FileParseStageEnvelopeCodec {

    public static final String CONTRACT_VERSION = FileParseStageContractVersion.CURRENT;

    private static final Set<String> INVOCATION_FIELDS = Set.of(
            "contractVersion",
            "tenantId",
            "sourceAppId",
            "requestId",
            "asyncJobId",
            "jobAttempt",
            "stageCode",
            "stageOrder",
            "stageAttempt",
            "invocationCode",
            "processorCode",
            "processorVersion",
            "inputDigest",
            "issuedAt",
            "deadlineAt",
            "resourceProfile",
            "safeParameters",
            "inputArtifacts",
            "outputUploads",
            "writeback"
    );
    private static final Set<String> RESOURCE_PROFILE_FIELDS = Set.of(
            "maximumPages",
            "maximumArtifacts",
            "maximumBytes",
            "timeoutSeconds"
    );
    private static final Set<String> INPUT_ARTIFACT_FIELDS = Set.of(
            "fileCode",
            "artifactRole",
            "safeFilename",
            "contentType",
            "sizeBytes",
            "checksumSha256",
            "downloadUrl",
            "downloadHeaders",
            "expiresAt"
    );
    private static final Set<String> OUTPUT_UPLOAD_FIELDS = Set.of(
            "fileCode",
            "artifactRole",
            "uploadUrl",
            "method",
            "uploadHeaders",
            "allowedContentTypes",
            "maximumBytes",
            "required",
            "slotCode",
            "expiresAt"
    );
    private static final Set<String> COMPLETION_FIELDS = Set.of(
            "contractVersion",
            "invocationCode",
            "requestId",
            "stageCode",
            "stageAttempt",
            "status",
            "completedArtifacts",
            "outputDigest",
            "safePayload",
            "safeMetrics",
            "safeError"
    );
    private static final Set<String> COMPLETED_ARTIFACT_FIELDS = Set.of(
            "fileCode",
            "artifactRole",
            "contentType",
            "sizeBytes",
            "checksumSha256"
    );
    private static final Set<String> SAFE_ERROR_FIELDS = Set.of(
            "code",
            "message",
            "retryable"
    );

    private final ObjectMapper objectMapper;

    public FileParseStageEnvelopeCodec(ObjectMapper objectMapper) {
        this.objectMapper = (objectMapper == null ? tools.jackson.databind.json.JsonMapper.builder() : objectMapper.rebuild())
                .disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    }

    public Map<String, Object> encodeInvocation(StageInvocation invocation) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("contractVersion", invocation.protocolVersion());
        values.put("tenantId", invocation.tenantId().toString());
        values.put("sourceAppId", invocation.sourceAppId().toString());
        values.put("requestId", invocation.requestId().toString());
        values.put("asyncJobId", invocation.asyncJobId().toString());
        values.put("jobAttempt", invocation.jobAttempt());
        values.put("stageCode", invocation.stageCode().name());
        values.put("stageOrder", invocation.stageOrder());
        values.put("stageAttempt", invocation.stageAttempt());
        values.put("invocationCode", invocation.invocationCode());
        values.put("processorCode", invocation.processorCode());
        values.put("processorVersion", invocation.processorVersion());
        values.put("inputDigest", invocation.inputDigest());
        values.put("issuedAt", invocation.issuedAt().toString());
        values.put("deadlineAt", invocation.deadlineAt().toString());
        values.put("resourceProfile", resourceProfile(invocation.resourceProfile()));
        values.put("safeParameters", safeCopy(invocation.safeParameters()));
        values.put("inputArtifacts", invocation.inputArtifacts().stream()
                .map(this::inputArtifact)
                .toList());
        values.put("outputUploads", invocation.outputUploads().stream()
                .map(this::outputUpload)
                .toList());
        values.put("writeback", safeCopy(invocation.writeback()));
        return values;
    }

    public Map<String, Object> encodeCompletion(StageCompletion completion) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("contractVersion", CONTRACT_VERSION);
        values.put("invocationCode", completion.invocationCode());
        values.put("requestId", completion.requestId().toString());
        values.put("stageCode", completion.stageCode().name());
        values.put("stageAttempt", completion.stageAttempt());
        values.put("status", completion.status().name());
        values.put("completedArtifacts", completion.completedArtifacts().stream()
                .map(this::completedArtifact)
                .toList());
        if (completion.outputDigest() != null) {
            values.put("outputDigest", completion.outputDigest());
        }
        values.put("safePayload", safeCopy(completion.safePayload()));
        values.put("safeMetrics", safeCopy(completion.safeMetrics()));
        if (completion.safeError() != null) {
            values.put("safeError", safeError(completion.safeError()));
        }
        rejectCompletionUrls(values, "completion");
        return values;
    }

    public StageCompletion decodeCompletion(Map<String, Object> payload) {
        Map<String, Object> completion = objectMap(payload, "completion");
        rejectUnknownFields(completion, COMPLETION_FIELDS, "unknown completion field");
        requireContractVersion(completion);
        String invocationCode = text(completion, "invocationCode");
        Long requestId = longValue(completion, "requestId");
        FileParseStageCode stageCode = enumValue(FileParseStageCode.class, text(completion, "stageCode"), "stageCode");
        int stageAttempt = intValue(completion, "stageAttempt");
        FileParseStageOutcome status = enumValue(FileParseStageOutcome.class, text(completion, "status"), "status");
        List<CompletedArtifactRef> completedArtifacts = completedArtifacts(completion.get("completedArtifacts"));
        String outputDigest = optionalText(completion.get("outputDigest"), "outputDigest");
        Map<String, Object> safePayload = safeObjectMap(completion.get("safePayload"), "safePayload");
        Map<String, Object> safeMetrics = safeObjectMap(completion.get("safeMetrics"), "safeMetrics");
        FileParseSafeError safeError = safeError(completion.get("safeError"));
        StageCompletion decoded = new StageCompletion(
                invocationCode,
                requestId,
                stageCode,
                stageAttempt,
                status,
                completedArtifacts,
                outputDigest,
                safePayload,
                safeMetrics,
                safeError
        );
        rejectCompletionUrls(encodeCompletion(decoded), "completion");
        return decoded;
    }

    public StageInvocation decodeInvocation(Map<String, Object> payload) {
        Map<String, Object> invocation = objectMap(payload, "invocation");
        rejectUnknownFields(invocation, INVOCATION_FIELDS, "unknown invocation field");
        requireContractVersion(invocation);
        Instant issuedAt = Instant.parse(text(invocation, "issuedAt"));
        return new StageInvocation(
                CONTRACT_VERSION,
                longValue(invocation, "tenantId"),
                longValue(invocation, "sourceAppId"),
                longValue(invocation, "requestId"),
                longValue(invocation, "asyncJobId"),
                intValue(invocation, "jobAttempt"),
                enumValue(FileParseStageCode.class, text(invocation, "stageCode"), "stageCode"),
                intValue(invocation, "stageOrder"),
                intValue(invocation, "stageAttempt"),
                text(invocation, "invocationCode"),
                text(invocation, "processorCode"),
                text(invocation, "processorVersion"),
                text(invocation, "inputDigest"),
                issuedAt,
                Instant.parse(text(invocation, "deadlineAt")),
                resourceProfile(invocation.get("resourceProfile")),
                safeObjectMap(invocation.get("safeParameters"), "safeParameters"),
                inputArtifacts(invocation.get("inputArtifacts")),
                outputUploads(invocation.get("outputUploads")),
                safeObjectMap(invocation.get("writeback"), "writeback")
        );
    }

    public boolean isValidInvocationFor(Map<String, Object> payload, FileParseStageCode expectedStageCode) {
        try {
            StageInvocation invocation = decodeInvocation(payload);
            return invocation.stageCode() == expectedStageCode;
        } catch (RuntimeException exception) {
            return false;
        }
    }

    public boolean isValidCompletionFor(Map<String, Object> payload, FileParseStageCode expectedStageCode) {
        try {
            StageCompletion completion = decodeCompletion(payload);
            return completion.stageCode() == expectedStageCode;
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private Map<String, Object> resourceProfile(FileParseResourceProfile profile) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("maximumPages", profile.maximumPages());
        values.put("maximumArtifacts", profile.maximumArtifacts());
        values.put("maximumBytes", profile.maximumBytes());
        values.put("timeoutSeconds", profile.timeoutSeconds());
        return values;
    }

    private FileParseResourceProfile resourceProfile(Object value) {
        Map<String, Object> profile = objectMap(value, "resourceProfile");
        rejectUnknownFields(profile, RESOURCE_PROFILE_FIELDS, "unknown resource profile field");
        return new FileParseResourceProfile(
                intValue(profile, "maximumPages"),
                intValue(profile, "maximumArtifacts"),
                longValue(profile, "maximumBytes"),
                longValue(profile, "timeoutSeconds")
        );
    }

    private Map<String, Object> inputArtifact(StageInputArtifactRef artifact) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("fileCode", artifact.fileCode());
        values.put("artifactRole", artifact.artifactRole());
        values.put("safeFilename", artifact.safeFilename());
        values.put("contentType", artifact.contentType());
        values.put("sizeBytes", artifact.sizeBytes());
        values.put("checksumSha256", artifact.checksumSha256());
        values.put("downloadUrl", artifact.downloadUrl().toString());
        values.put("downloadHeaders", safeCopy(artifact.downloadHeaders()));
        values.put("expiresAt", artifact.expiresAt().toString());
        return values;
    }

    private Map<String, Object> outputUpload(FileParseOutputUpload upload) {
        Map<String, Object> values = new LinkedHashMap<>();

        values.put("fileCode", upload.fileCode());
        values.put("artifactRole", upload.artifactRole());
        values.put("uploadUrl", upload.uploadUrl().toString());
        values.put("method", upload.method());
        values.put("uploadHeaders", safeCopy(upload.uploadHeaders()));
        values.put("allowedContentTypes", upload.allowedContentTypes());
        values.put("maximumBytes", upload.maximumBytes());
        values.put("required", upload.required());
        values.put("slotCode", upload.slotCode());
        values.put("expiresAt", upload.expiresAt().toString());
        return values;
    }

    private Map<String, Object> completedArtifact(CompletedArtifactRef artifact) {
        Map<String, Object> values = new LinkedHashMap<>();

        values.put("fileCode", artifact.fileCode());
        values.put("artifactRole", artifact.artifactRole());
        values.put("contentType", artifact.contentType());
        values.put("sizeBytes", artifact.sizeBytes());
        values.put("checksumSha256", artifact.checksumSha256());
        return values;
    }

    private List<StageInputArtifactRef> inputArtifacts(Object value) {
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException("inputArtifacts must be a non-empty array");
        }
        return list.stream()
                .map(item -> {
                    Map<String, Object> artifact = objectMap(item, "inputArtifact");
                    rejectUnknownFields(artifact, INPUT_ARTIFACT_FIELDS, "unknown input artifact field");
                    return new StageInputArtifactRef(
                            text(artifact, "fileCode"),
                            text(artifact, "artifactRole"),
                            text(artifact, "safeFilename"),
                            text(artifact, "contentType").toLowerCase(Locale.ROOT),
                            longValue(artifact, "sizeBytes"),
                            text(artifact, "checksumSha256").toLowerCase(Locale.ROOT),
                            uriValue(artifact, "downloadUrl"),
                            stringMap(artifact.get("downloadHeaders"), "downloadHeaders"),
                            Instant.parse(text(artifact, "expiresAt"))
                    );
                })
                .toList();
    }

    private List<FileParseOutputUpload> outputUploads(Object value) {
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException("outputUploads must be an array");
        }
        return list.stream()
                .map(item -> {
                    Map<String, Object> upload = objectMap(item, "outputUpload");
                    rejectUnknownFields(upload, OUTPUT_UPLOAD_FIELDS, "unknown output upload field");
                    return new FileParseOutputUpload(
                            text(upload, "fileCode"),
                            text(upload, "artifactRole"),
                            uriValue(upload, "uploadUrl"),
                            text(upload, "method"),
                            stringMap(upload.get("uploadHeaders"), "uploadHeaders"),
                            stringList(upload.get("allowedContentTypes"), "allowedContentTypes"),
                            longValue(upload, "maximumBytes"),
                            booleanValue(upload, "required"),
                            text(upload, "slotCode"),
                            Instant.parse(text(upload, "expiresAt"))
                    );
                })
                .toList();
    }

    private Map<String, Object> safeError(FileParseSafeError safeError) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("code", safeError.code());
        values.put("message", safeError.message());
        values.put("retryable", safeError.retryable());
        return values;
    }

    private List<CompletedArtifactRef> completedArtifacts(Object value) {
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException("completedArtifacts must be an array");
        }
        return list.stream()
                .map(item -> {
                    Map<String, Object> artifact = objectMap(item, "completedArtifact");
                    rejectUnknownFields(
                            artifact,
                            COMPLETED_ARTIFACT_FIELDS,
                            "unknown completed artifact field"
                    );
                    return new CompletedArtifactRef(
                            text(artifact, "fileCode"),
                            text(artifact, "artifactRole"),
                            text(artifact, "contentType").toLowerCase(Locale.ROOT),
                            longValue(artifact, "sizeBytes"),
                            text(artifact, "checksumSha256")
                    );
                })
                .toList();
    }

    private FileParseSafeError safeError(Object value) {
        if (value == null) {
            return null;
        }
        Map<String, Object> error = objectMap(value, "safeError");
        rejectUnknownFields(error, SAFE_ERROR_FIELDS, "unknown safe error field");
        return new FileParseSafeError(
                text(error, "code"),
                text(error, "message"),
                booleanValue(error, "retryable")
        );
    }

    private void requireContractVersion(Map<String, Object> map) {
        Object value = map.get("contractVersion");
        if (!CONTRACT_VERSION.equals(value)) {
            throw new IllegalArgumentException("unsupported contractVersion");
        }
    }

    private static void rejectUnknownFields(
            Map<String, Object> map,
            Set<String> allowedFields,
            String message
    ) {
        for (String field : map.keySet()) {
            if (!allowedFields.contains(field)) {
                throw new IllegalArgumentException(message + ": " + field);
            }
        }
    }

    private Map<String, Object> safeCopy(Map<String, ?> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        return objectMapper.convertValue(source, new TypeReference<>() {
        });
    }

    private Map<String, Object> safeObjectMap(Object value, String fieldName) {
        if (value == null) {
            return Map.of();
        }
        Map<String, Object> map = objectMap(value, fieldName);
        rejectCompletionUrls(map, fieldName);
        return Map.copyOf(map);
    }

    private static Map<String, Object> objectMap(Object value, String fieldName) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key) || key.isBlank()) {
                    throw new IllegalArgumentException(fieldName + " contains a non-string field");
                }
                copy.put(key, entry.getValue());
            }
            return copy;
        }
        if (value == null) {
            throw new IllegalArgumentException(fieldName + " must not be null");
        }
        throw new IllegalArgumentException(fieldName + " must be an object");
    }

    private static String text(Map<String, Object> map, String fieldName) {
        Object value = map.get(fieldName);
        String text = optionalText(value, fieldName);
        if (text == null || text.isBlank() || !text.equals(text.trim())) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return text;
    }

    private static String optionalText(Object value, String fieldName) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(fieldName + " must be a string");
        }
        return text;
    }

    private static Long longValue(Map<String, Object> map, String fieldName) {
        Object value = map.get(fieldName);
        long parsed;
        if (value instanceof Number number) {
            parsed = number.longValue();
        } else if (value instanceof String text && !text.isBlank()) {
            parsed = Long.parseLong(text);
        } else {
            throw new IllegalArgumentException(fieldName + " must be a number string");
        }
        if (parsed < 1L) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return parsed;
    }

    private static int intValue(Map<String, Object> map, String fieldName) {
        long parsed = longValue(map, fieldName);
        if (parsed > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(fieldName + " is too large");
        }
        return (int) parsed;
    }

    private static boolean booleanValue(Map<String, Object> map, String fieldName) {
        Object value = map.get(fieldName);
        if (!(value instanceof Boolean bool)) {
            throw new IllegalArgumentException(fieldName + " must be boolean");
        }
        return bool;
    }

    private static URI uriValue(Map<String, Object> map, String fieldName) {
        return URI.create(text(map, fieldName));
    }

    private static Map<String, String> stringMap(Object value, String fieldName) {
        if (value == null) {
            return Map.of();
        }
        Map<String, Object> map = objectMap(value, fieldName);
        Map<String, String> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (!(entry.getValue() instanceof String text) || text.isBlank()) {
                throw new IllegalArgumentException(fieldName + " value must be a non-blank string");
            }
            copy.put(entry.getKey(), text);
        }
        return Map.copyOf(copy);
    }

    private static List<String> stringList(Object value, String fieldName) {
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException(fieldName + " must be a non-empty array");
        }
        return list.stream()
                .map(item -> {
                    if (!(item instanceof String text) || text.isBlank()) {
                        throw new IllegalArgumentException(fieldName + " item must be a non-blank string");
                    }
                    return text.toLowerCase(Locale.ROOT);
                })
                .toList();
    }

    private static <E extends Enum<E>> E enumValue(Class<E> enumType, String value, String fieldName) {
        try {
            return Enum.valueOf(enumType, value);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(fieldName + " is invalid: " + value, exception);
        }
    }

    private static void rejectCompletionUrls(Object value, String path) {
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                String normalizedKey = key.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
                if (normalizedKey.equals("callbacktoken")
                        || normalizedKey.equals("downloadurl")
                        || normalizedKey.equals("uploadurl")
                        || normalizedKey.equals("permanenturl")
                        || normalizedKey.equals("endpoint")
                        || normalizedKey.equals("candidateplaintext")
                        || normalizedKey.equals("prompt")
                        || normalizedKey.equals("ocrtext")) {
                    throw new IllegalArgumentException("forbidden completion field: " + path + "." + key);
                }
                rejectCompletionUrls(entry.getValue(), path + "." + key);
            }
            return;
        }
        if (value instanceof Iterable<?> iterable) {
            int index = 0;
            for (Object item : iterable) {
                rejectCompletionUrls(item, path + "[" + index + "]");
                index++;
            }
            return;
        }
        if (value instanceof String text) {
            String normalized = text.trim().toLowerCase(Locale.ROOT);
            if (normalized.startsWith("http://") || normalized.startsWith("https://")) {
                throw new IllegalArgumentException("forbidden URL in completion: " + path);
            }
        }
    }

    private static final class FileParseStageContractVersion {
        private static final String CURRENT = "file-parse-stage/v3";

        private FileParseStageContractVersion() {
        }
    }
}
