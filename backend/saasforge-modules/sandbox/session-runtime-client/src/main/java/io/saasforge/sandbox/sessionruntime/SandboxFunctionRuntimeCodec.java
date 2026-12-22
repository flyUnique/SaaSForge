package io.saasforge.sandbox.sessionruntime;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderHealth;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderUsage;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileEntry;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileWatch;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileWatchEvent;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProcessAttachment;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderSnapshotView;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class SandboxFunctionRuntimeCodec {

    public static final String SCHEMA_VERSION = "sandbox-function-v1";

    private static final Set<String> RESULT_FIELDS = Set.of(
            "schemaVersion",
            "operationId",
            "requestId",
            "status",
            "receipt",
            "result",
            "error",
            "sessionUpdate",
            "sessionUpdateDigest"
    );

    private final ObjectMapper objectMapper;

    public SandboxFunctionRuntimeCodec(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null")
                .rebuild().build()
                .rebuild().findAndAddModules()
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
    }

    public SandboxFunctionRuntimeCall encode(
            SandboxProviderRequestContext context,
            SandboxProviderRequest request
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(request, "request must not be null");
        SandboxOperationType operationType = operationType(request);
        if (context.operationIdentity().operationType() != operationType) {
            throw new SandboxProtocolException("sandbox runtime operation type does not match provider request");
        }
        ObjectNode envelope = objectMapper.createObjectNode();
        envelope.put("schemaVersion", SCHEMA_VERSION);
        envelope.put("operation", operationType.name());
        envelope.put("operationId", context.operationIdentity().operationId().toString());
        envelope.put("requestId", requestId(context, request));
        envelope.put("idempotencyKey", idempotencyKey(context, request));
        envelope.put("canonicalRequestDigest", context.operationIdentity().canonicalRequestDigest());
        envelope.put("sandboxId", context.operationIdentity().sandboxId().toString());
        processId(request).ifPresent(value -> envelope.put("processId", value.toString()));
        envelope.put("tenantId", context.scope().tenantId().toString());
        envelope.put("sourceAppId", context.scope().sourceAppId().toString());
        envelope.put("profileDigest", context.profileDigest());
        envelope.put("templateDigest", context.templateDigest());
        envelope.put("routeBindingDigest", context.preparedBinding().digest());
        envelope.put("providerScopeTag", context.preparedBinding().providerScopeTag());
        resourceAttemptTag(context, request, operationType)
                .ifPresent(value -> envelope.put("providerResourceAttemptTag", value));
        envelope.put("leaseId", context.leaseId());
        if (context.fencingToken() <= 0) {
            throw new SandboxProtocolException("sandbox runtime fencing token must be positive");
        }
        envelope.put("fencingToken", context.fencingToken().toString());
        envelope.put("issuedAt", context.issuedAt().toString());
        envelope.put("deadline", context.deadline().toString());
        envelope.set("payload", payload(request));
        envelope.set("callbackCapability", callbackCapability(context, operationType));
        return new SandboxFunctionRuntimeCall(
                operationType,
                write(envelope),
                context.deadline(),
                context.operationIdentity().canonicalRequestDigest(),
                context.traceParent().map(value -> value.value()).orElse(null));
    }

    public SandboxProviderOperationResult decode(
            SandboxProviderRequestContext context,
            SandboxProviderRequest request,
            SandboxFunctionRuntimeExchange exchange
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(exchange, "exchange must not be null");
        if (exchange.statusCode() < 200 || exchange.statusCode() >= 300) {
            return httpFailure(exchange.statusCode());
        }
        ObjectNode document = object(read(exchange.body()), "sandbox runtime result");
        rejectUnknownFields(document, RESULT_FIELDS, "sandbox runtime result");
        requireText(document, "schemaVersion", SCHEMA_VERSION);
        String expectedRequestId = requestId(context, request);
        if (!context.operationIdentity().operationId().toString().equals(text(document, "operationId"))
                || !expectedRequestId.equals(text(document, "requestId"))) {
            throw new SandboxProtocolException("sandbox runtime result operation identity does not match request");
        }
        String status = text(document, "status");
        return switch (status) {
            case "SUCCEEDED" -> new SandboxProviderOperationResult.Completed(
                    decodePayload(operationType(request), request, document.get("result")),
                    receipt(document, context),
                    sessionUpdate(document));
            case "ACCEPTED" -> new SandboxProviderOperationResult.Accepted(
                    receipt(document, context),
                    sessionUpdate(document));
            case "FAILED" -> new SandboxProviderOperationResult.Rejected(error(document));
            case "UNKNOWN" -> new SandboxProviderOperationResult.AcceptanceUnknown(error(document));
            default -> throw new SandboxProtocolException("sandbox runtime result status is unsupported");
        };
    }

    public SandboxFunctionRuntimeCall encodeHealth(
            SandboxRuntimeScope scope,
            SandboxPreparedProviderBinding binding,
            Instant deadline
    ) {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(binding, "binding must not be null");
        ObjectNode body = objectMapper.createObjectNode();
        body.put("schemaVersion", SCHEMA_VERSION);
        body.put("operation", "HEALTH");
        body.put("tenantId", scope.tenantId().toString());
        body.put("sourceAppId", scope.sourceAppId().toString());
        body.put("routeBindingDigest", binding.digest());
        body.put("providerScopeTag", binding.providerScopeTag());
        return new SandboxFunctionRuntimeCall("HEALTH", write(body), deadline, binding.digest(), null);
    }

    public SandboxProviderHealth decodeHealth(
            SandboxPreparedProviderBinding binding,
            SandboxFunctionRuntimeExchange exchange
    ) {
        Objects.requireNonNull(binding, "binding must not be null");
        if (exchange.statusCode() < 200 || exchange.statusCode() >= 300) {
            return new SandboxProviderHealth(false, "sandbox session runtime health endpoint rejected the request");
        }
        ObjectNode document = object(read(exchange.body()), "sandbox runtime health result");
        boolean healthy = document.path("ok").isBoolean()
                && document.path("ok").asBoolean()
                && SCHEMA_VERSION.equals(document.path("protocolVersion").asText());
        return new SandboxProviderHealth(
                healthy,
                healthy ? "sandbox session runtime is healthy" : "sandbox session runtime protocol is unavailable");
    }

    private ObjectNode payload(SandboxProviderRequest request) {
        JsonNode tree = objectMapper.valueToTree(request);
        ObjectNode payload = object(normalize(tree), "sandbox runtime request payload");
        rename(payload, "ttl", "ttlSeconds");
        rename(payload, "timeout", "timeoutSeconds");
        rename(payload, "bytes", "bytesBase64");
        rename(payload, "body", "bodyBase64");
        JsonNode limits = payload.get("limits");
        if (limits instanceof ObjectNode values) {
            rename(values, "wallClockTimeout", "timeoutSeconds");
            rename(values, "outputBytes", "maxOutputBytes");
        }
        JsonNode policy = payload.get("policy");
        if (policy instanceof ObjectNode values) {
            rename(values, "capabilityTtl", "ttlSeconds");
        }
        if (request instanceof SandboxProviderRequests.SandboxFileWatchRequest watch) {
            payload.put("action", watch.action().name());
            watch.watchId().ifPresentOrElse(
                    value -> payload.put("watchId", value),
                    () -> payload.remove("watchId"));
            payload.put("afterSequence", watch.afterSequence());
            payload.put("waitTimeout", watch.waitTimeout().toString());
        }
        return payload;
    }

    private JsonNode normalize(JsonNode node) {
        if (node instanceof ObjectNode object) {
            if (object.size() == 1 && object.has("value") && object.get("value").isTextual()) {
                return object.get("value");
            }
            ObjectNode normalized = objectMapper.createObjectNode();
            object.properties().iterator().forEachRemaining(entry -> {
                JsonNode value = normalize(entry.getValue());
                if (!value.isNull()) {
                    normalized.set(entry.getKey(), value);
                }
            });
            return normalized;
        }
        if (node instanceof ArrayNode array) {
            ArrayNode normalized = objectMapper.createArrayNode();
            array.forEach(value -> normalized.add(normalize(value)));
            return normalized;
        }
        return node;
    }

    private SandboxProviderResultPayload decodePayload(
            SandboxOperationType operationType,
            SandboxProviderRequest request,
            JsonNode raw
    ) {
        PayloadKind kind = payloadKind(operationType);
        if (kind == PayloadKind.EMPTY) {
            if (raw != null && !raw.isNull() && !raw.isObject()) {
                throw new SandboxProtocolException("sandbox runtime empty result must be an object");
            }
            return new SandboxProviderResultPayload.Empty();
        }
        if (kind == PayloadKind.LIST) {
            return listPayload(operationType, request, raw);
        }
        ObjectNode payload = object(raw, "sandbox runtime result payload");
        return item(kind, payload, request, null);
    }

    private SandboxProviderResultPayload listPayload(
            SandboxOperationType operationType,
            SandboxProviderRequest request,
            JsonNode payload
    ) {
        String expectedKind = switch (operationType) {
            case SANDBOX_LIST -> "INSTANCE";
            case PROCESS_LIST -> "PROCESS";
            case FILE_LIST -> "FILE_ENTRY";
            default -> throw new SandboxProtocolException("sandbox runtime list result is unexpected");
        };
        // The function runtime sends list operations as arrays; the Java typed boundary may use a wrapper.
        JsonNode rawItems = payload;
        if (payload instanceof ObjectNode typedPayload) {
            requireText(typedPayload, "itemKind", expectedKind);
            rawItems = typedPayload.get("items");
        }
        if (rawItems == null || !rawItems.isArray()) {
            throw new SandboxProtocolException("sandbox runtime list result items must be an array");
        }
        PayloadKind itemKind = PayloadKind.valueOf(expectedKind);
        List<SandboxProviderResultPayload> items = new ArrayList<>();
        rawItems.forEach(value -> items.add(item(itemKind, object(value, "sandbox runtime list item"), request, null)));
        List<? extends SandboxProviderResultPayload> validated = switch (request) {
            case SandboxProviderRequests.SandboxProviderListRequest value -> value.validateResult(
                    items.stream().map(SandboxProviderInstanceView.class::cast).toList());
            case SandboxProviderRequests.SandboxProcessListRequest value -> value.validateResult(
                    items.stream().map(SandboxProviderProcessView.class::cast).toList());
            case SandboxProviderRequests.SandboxFileListRequest value -> value.validateResult(
                    items.stream().map(SandboxFileEntry.class::cast).toList());
            default -> throw new SandboxProtocolException("sandbox runtime list request type is invalid");
        };
        return new SandboxProviderResultPayload.ListResult(expectedKind, List.copyOf(validated));
    }

    private SandboxProviderResultPayload item(
            PayloadKind kind,
            ObjectNode payload,
            SandboxProviderRequest request,
            Long ignored
    ) {
        return switch (kind) {
            case INSTANCE -> new SandboxProviderInstanceView(
                    positiveLong(payload, "logicalSandboxId"),
                    new SandboxProviderRequests.SandboxProviderInstanceReference(text(payload, "reference")),
                    text(payload, "providerScopeTag"),
                    instanceStatus(text(payload, "status")),
                    optionalInstant(payload, "expiresAt"),
                    optionalResourceAttempt(payload.get("resourceAttempt")));
            case PROCESS -> new SandboxProviderProcessView(
                    processId(payload, request),
                    firstText(payload, "providerProcessId", "reference"),
                    text(payload, "status"),
                    optionalInteger(payload, "exitCode").orElse(null));
            case ATTACHMENT -> new SandboxProcessAttachment(
                    processId(payload, request),
                    booleanValue(payload, "attached"),
                    decodeBase64(payload, "stdoutBase64"),
                    decodeBase64(payload, "stderrBase64"),
                    text(payload, "nextCursor"),
                    booleanValue(payload, "eof"),
                    booleanValue(payload, "truncated"),
                    booleanValue(payload, "gap"));
            case FILE_STAT -> new SandboxFileStat(
                    new SandboxProviderRequests.SandboxWorkspacePath(text(payload, "path")),
                    booleanValue(payload, "directory"),
                    nonNegativeLong(payload, "sizeBytes"),
                    text(payload, "digest"));
            case FILE_READ -> new SandboxFileReadResult(
                    decodeBase64(payload, "bytesBase64"),
                    nonNegativeLong(payload, "offset"),
                    booleanValue(payload, "eof"),
                    text(payload, "chunkDigest"));
            case FILE_ENTRY -> new SandboxFileEntry(
                    new SandboxProviderRequests.SandboxWorkspacePath(text(payload, "path")),
                    booleanValue(payload, "directory"),
                    nonNegativeLong(payload, "sizeBytes"));
            case FILE_WATCH -> new SandboxFileWatch(
                    new SandboxProviderRequests.SandboxWorkspacePath(text(payload, "path")),
                    text(payload, "watchId"),
                    nonNegativeLong(payload, "sequence"),
                    booleanValue(payload, "attached"),
                    booleanValue(payload, "gap"),
                    watchEvents(payload));
            case PORT_LEASE -> new SandboxPortLeaseView(
                    firstText(payload, "leaseId", "opaqueLeaseId"),
                    Math.toIntExact(positiveLong(payload, "port")),
                    instant(payload, "expiresAt"));
            case PORT_HTTP -> new io.saasforge.sandbox.provider.SandboxPortHttpResponse(
                    Math.toIntExact(nonNegativeLong(payload, "statusCode")), stringMap(payload.get("headers")),
                    decodeBase64(payload, "bodyBase64"))
                    .validateFor((io.saasforge.sandbox.provider.SandboxPortHttpRequest) request);
            case SNAPSHOT -> new SandboxProviderSnapshotView(
                    positiveLong(payload, "snapshotId"),
                    firstText(payload, "providerSnapshotId", "snapshot"),
                    text(payload, "digest"));
            case USAGE -> new SandboxProviderUsage(
                    longMap(payload.get("counters")),
                    stringMap(payload.get("dimensions")));
            case EMPTY, LIST -> throw new SandboxProtocolException("sandbox runtime result payload kind is invalid");
        };
    }

    private SandboxProviderReceipt receipt(ObjectNode document, SandboxProviderRequestContext context) {
        ObjectNode receipt = object(document.get("receipt"), "sandbox runtime receipt");
        String requestId = optionalText(receipt, "providerRequestId")
                .orElse("runtime-" + context.operationIdentity().operationId());
        Instant acceptedAt = optionalInstant(receipt, "acceptedAt").orElse(context.issuedAt());
        return new SandboxProviderReceipt(requestId, acceptedAt);
    }

    private SandboxProviderSessionUpdate sessionUpdate(ObjectNode document) {
        JsonNode raw = document.get("sessionUpdate");
        if (raw == null || raw.isNull()) {
            if (document.has("sessionUpdateDigest")) {
                throw new SandboxProtocolException("sandbox runtime session update digest has no session update");
            }
            return new SandboxProviderSessionUpdate.Unchanged();
        }
        ObjectNode update = object(raw, "sandbox runtime session update");
        String action = text(update, "action");
        if ("UNCHANGED".equals(action)) {
            return new SandboxProviderSessionUpdate.Unchanged();
        }
        if ("CLEAR".equals(action)) {
            return new SandboxProviderSessionUpdate.Clear();
        }
        if (!"REPLACE".equals(action)) {
            throw new SandboxProtocolException("sandbox runtime session update action is unsupported");
        }
        String digest = text(update, "digest");
        if (document.has("sessionUpdateDigest")
                && !digest.equals(text(document, "sessionUpdateDigest"))) {
            throw new SandboxProtocolException("sandbox runtime session update digest does not match envelope");
        }
        return new SandboxProviderSessionUpdate.Replace(new SandboxProviderSessionMaterial(
                text(update, "format"),
                decodeBase64(update, "canonicalPayloadBase64"),
                digest, java.util.Set.of()));
    }

    private SandboxError error(ObjectNode document) {
        ObjectNode error = object(document.get("error"), "sandbox runtime error");
        return new SandboxError(
                text(error, "code"),
                enumValue(SandboxErrorCategory.class, text(error, "category"), "error category"),
                text(error, "safeMessage"),
                booleanValue(error, "retryableBeforeAccept"));
    }

    private SandboxProviderOperationResult httpFailure(int statusCode) {
        SandboxError error = new SandboxError(
                "SANDBOX_RUNTIME_HTTP_ERROR",
                statusCode >= 500 || statusCode == 408 || statusCode == 429
                        ? SandboxErrorCategory.ACCEPTANCE_UNKNOWN
                        : SandboxErrorCategory.PERMANENT,
                "sandbox runtime rejected the HTTP request",
                false);
        if (error.category() == SandboxErrorCategory.ACCEPTANCE_UNKNOWN) {
            return new SandboxProviderOperationResult.AcceptanceUnknown(error);
        }
        return new SandboxProviderOperationResult.Rejected(error);
    }

    private ObjectNode callbackCapability(
            SandboxProviderRequestContext context,
            SandboxOperationType operationType
    ) {
        ObjectNode capability = objectMapper.createObjectNode();
        capability.put("capabilityId", "callback-" + context.operationIdentity().operationId());
        capability.put("capabilityNonceDigest", context.operationIdentity().canonicalRequestDigest());
        capability.put("expiresAt", context.deadline().toString());
        capability.put("maxSequence", 100);
        ArrayNode eventTypes = capability.putArray("eventTypes");
        eventTypes.add("OPERATION_COMPLETED");
        if (operationType == SandboxOperationType.PROCESS_START) {
            eventTypes.add("PROCESS_EXITED");
        }
        return capability;
    }

    private static Optional<String> resourceAttemptTag(
            SandboxProviderRequestContext context,
            SandboxProviderRequest request,
            SandboxOperationType operationType
    ) {
        if (operationType == SandboxOperationType.SANDBOX_RENEW
                && request instanceof SandboxFunctionRuntimeSessionReplacementRequest) {
            return Optional.of(SandboxProviderResourceAttemptKind.SESSION_REPLACEMENT.name()
                    .toLowerCase(Locale.ROOT) + "-"
                    + context.operationIdentity().operationId() + "-"
                    + context.operationIdentity().canonicalRequestDigest().substring(7, 23));
        }
        SandboxProviderResourceAttemptKind kind = switch (operationType) {
            case SANDBOX_CREATE -> SandboxProviderResourceAttemptKind.INITIAL_CREATE;
            case SNAPSHOT_RESTORE -> SandboxProviderResourceAttemptKind.SNAPSHOT_REPLACEMENT;
            default -> null;
        };
        if (kind == null) {
            return Optional.empty();
        }
        return Optional.of(kind.name().toLowerCase(Locale.ROOT) + "-"
                + context.operationIdentity().operationId() + "-"
                + context.operationIdentity().canonicalRequestDigest().substring(7, 23));
    }

    private static SandboxOperationType operationType(SandboxProviderRequest request) {
        return switch (request) {
            case SandboxProviderRequests.SandboxCreateProviderRequest ignored -> SandboxOperationType.SANDBOX_CREATE;
            case SandboxProviderRequests.SandboxInspectProviderRequest ignored -> SandboxOperationType.SANDBOX_INSPECT;
            case SandboxProviderRequests.SandboxConnectProviderRequest ignored -> SandboxOperationType.SANDBOX_CONNECT;
            case SandboxProviderRequests.SandboxRenewProviderRequest ignored -> SandboxOperationType.SANDBOX_RENEW;
            case SandboxFunctionRuntimeSessionReplacementRequest ignored -> SandboxOperationType.SANDBOX_RENEW;
            case SandboxProviderRequests.SandboxPauseProviderRequest ignored -> SandboxOperationType.SANDBOX_PAUSE;
            case SandboxProviderRequests.SandboxResumeProviderRequest ignored -> SandboxOperationType.SANDBOX_RESUME;
            case SandboxProviderRequests.SandboxKillProviderRequest ignored -> SandboxOperationType.SANDBOX_KILL;
            case SandboxProviderRequests.SandboxProviderListRequest ignored -> SandboxOperationType.SANDBOX_LIST;
            case SandboxProviderRequests.SandboxProcessStartRequest ignored -> SandboxOperationType.PROCESS_START;
            case SandboxProviderRequests.SandboxProcessInspectRequest ignored -> SandboxOperationType.PROCESS_INSPECT;
            case SandboxProviderRequests.SandboxProcessAttachRequest ignored -> SandboxOperationType.PROCESS_ATTACH;
            case SandboxProviderRequests.SandboxProcessInputRequest ignored -> SandboxOperationType.PROCESS_INPUT;
            case SandboxProviderRequests.SandboxProcessCloseInputRequest ignored -> SandboxOperationType.PROCESS_CLOSE_INPUT;
            case SandboxProviderRequests.SandboxProcessSignalRequest ignored -> SandboxOperationType.PROCESS_SIGNAL;
            case SandboxProviderRequests.SandboxProcessResizeRequest ignored -> SandboxOperationType.PROCESS_RESIZE;
            case SandboxProviderRequests.SandboxProcessWaitRequest ignored -> SandboxOperationType.PROCESS_WAIT;
            case SandboxProviderRequests.SandboxProcessListRequest ignored -> SandboxOperationType.PROCESS_LIST;
            case SandboxProviderRequests.SandboxProcessKillRequest ignored -> SandboxOperationType.PROCESS_KILL;
            case SandboxProviderRequests.SandboxFileStatRequest ignored -> SandboxOperationType.FILE_STAT;
            case SandboxProviderRequests.SandboxFileReadRequest ignored -> SandboxOperationType.FILE_READ;
            case SandboxProviderRequests.SandboxFileWriteRequest ignored -> SandboxOperationType.FILE_WRITE;
            case SandboxProviderRequests.SandboxFileListRequest ignored -> SandboxOperationType.FILE_LIST;
            case SandboxProviderRequests.SandboxFileMkdirRequest ignored -> SandboxOperationType.FILE_MKDIR;
            case SandboxProviderRequests.SandboxFileMoveRequest ignored -> SandboxOperationType.FILE_MOVE;
            case SandboxProviderRequests.SandboxFileRemoveRequest ignored -> SandboxOperationType.FILE_REMOVE;
            case SandboxProviderRequests.SandboxFileWatchRequest ignored -> SandboxOperationType.FILE_WATCH;
            case SandboxProviderRequests.SandboxPortExposeRequest ignored -> SandboxOperationType.PORT_EXPOSE;
            case SandboxProviderRequests.SandboxPortResolveRequest ignored -> SandboxOperationType.PORT_RESOLVE;
            case SandboxProviderRequests.SandboxPortRevokeRequest ignored -> SandboxOperationType.PORT_REVOKE;
            case io.saasforge.sandbox.provider.SandboxPortHttpRequest ignored -> SandboxOperationType.PORT_REQUEST;
            case SandboxProviderRequests.SandboxSnapshotCreateRequest ignored -> SandboxOperationType.SNAPSHOT_CREATE;
            case SandboxProviderRequests.SandboxSnapshotRestoreRequest ignored -> SandboxOperationType.SNAPSHOT_RESTORE;
            case SandboxProviderRequests.SandboxUsageReadRequest ignored -> SandboxOperationType.USAGE_READ;
            default -> throw new SandboxProtocolException("sandbox runtime request type is unsupported");
        };
    }

    private static PayloadKind payloadKind(SandboxOperationType operationType) {
        return switch (operationType) {
            case SANDBOX_CREATE, SANDBOX_INSPECT, SANDBOX_CONNECT, SANDBOX_RENEW,
                    SANDBOX_PAUSE, SANDBOX_RESUME, SANDBOX_KILL, SNAPSHOT_RESTORE -> PayloadKind.INSTANCE;
            case SANDBOX_LIST, PROCESS_LIST, FILE_LIST -> PayloadKind.LIST;
            case PROCESS_START, PROCESS_INSPECT, PROCESS_WAIT, PROCESS_KILL -> PayloadKind.PROCESS;
            case PROCESS_ATTACH -> PayloadKind.ATTACHMENT;
            case FILE_STAT -> PayloadKind.FILE_STAT;
            case FILE_READ -> PayloadKind.FILE_READ;
            case FILE_WATCH -> PayloadKind.FILE_WATCH;
            case PORT_EXPOSE, PORT_RESOLVE -> PayloadKind.PORT_LEASE;
            case PORT_REQUEST -> PayloadKind.PORT_HTTP;
            case SNAPSHOT_CREATE -> PayloadKind.SNAPSHOT;
            case USAGE_READ -> PayloadKind.USAGE;
            case PROCESS_INPUT, PROCESS_CLOSE_INPUT, PROCESS_SIGNAL, PROCESS_RESIZE,
                    FILE_WRITE, FILE_MKDIR, FILE_MOVE, FILE_REMOVE, PORT_REVOKE -> PayloadKind.EMPTY;
        };
    }

    private static Optional<Long> processId(SandboxProviderRequest request) {
        return switch (request) {
            case SandboxProviderRequests.SandboxProcessStartRequest value -> Optional.of(value.processId());
            case SandboxProviderRequests.SandboxProcessInspectRequest value -> Optional.of(value.processId());
            case SandboxProviderRequests.SandboxProcessAttachRequest value -> Optional.of(value.processId());
            case SandboxProviderRequests.SandboxProcessInputRequest value -> Optional.of(value.processId());
            case SandboxProviderRequests.SandboxProcessCloseInputRequest value -> Optional.of(value.processId());
            case SandboxProviderRequests.SandboxProcessSignalRequest value -> Optional.of(value.processId());
            case SandboxProviderRequests.SandboxProcessResizeRequest value -> Optional.of(value.processId());
            case SandboxProviderRequests.SandboxProcessWaitRequest value -> Optional.of(value.processId());
            case SandboxProviderRequests.SandboxProcessKillRequest value -> Optional.of(value.processId());
            default -> Optional.empty();
        };
    }

    private static Long processId(ObjectNode payload, SandboxProviderRequest request) {
        Optional<Long> result = optionalLong(payload, "logicalProcessId")
                .or(() -> optionalLong(payload, "processId"))
                .or(() -> processId(request));
        return result.orElseThrow(() -> new SandboxProtocolException(
                "sandbox runtime process result is missing logicalProcessId"));
    }

    private static Optional<SandboxProviderResourceAttempt> optionalResourceAttempt(JsonNode raw) {
        if (raw == null || raw.isNull()) {
            return Optional.empty();
        }
        ObjectNode value = object(raw, "resourceAttempt");
        return Optional.of(new SandboxProviderResourceAttempt(
                enumValue(SandboxProviderResourceAttemptKind.class, text(value, "kind"), "resource attempt kind"),
                positiveLong(value, "operationId"),
                enumValue(SandboxOperationType.class, text(value, "operationType"), "resource attempt operation"),
                text(value, "canonicalRequestDigest")));
    }

    private static List<SandboxFileWatchEvent> watchEvents(ObjectNode payload) {
        JsonNode raw = payload.get("events");
        if (!(raw instanceof ArrayNode events)) {
            throw new SandboxProtocolException("watch events must be an array");
        }
        List<SandboxFileWatchEvent> decoded = new ArrayList<>();
        for (JsonNode value : events) {
            ObjectNode event = object(value, "watch event");
            decoded.add(new SandboxFileWatchEvent(
                    positiveLong(event, "sequence"),
                    new SandboxProviderRequests.SandboxWorkspacePath(text(event, "path")),
                    text(event, "eventType"),
                    text(event, "digest"),
                    booleanValue(event, "gap"),
                    instant(event, "occurredAt")));
        }
        return List.copyOf(decoded);
    }

    private static SandboxInstanceStatus instanceStatus(String value) {
        if ("KILLED".equals(value)) {
            return SandboxInstanceStatus.TERMINATED;
        }
        return enumValue(SandboxInstanceStatus.class, value, "instance status");
    }

    private static Map<String, Long> longMap(JsonNode raw) {
        if (raw == null || raw.isNull()) {
            return Map.of();
        }
        ObjectNode object = object(raw, "usage counters");
        Map<String, Long> result = new LinkedHashMap<>();
        object.properties().iterator().forEachRemaining(entry -> result.put(entry.getKey(), nonNegativeLong(object, entry.getKey())));
        return Map.copyOf(result);
    }

    private static Map<String, String> stringMap(JsonNode raw) {
        if (raw == null || raw.isNull()) {
            return Map.of();
        }
        ObjectNode object = object(raw, "usage dimensions");
        Map<String, String> result = new LinkedHashMap<>();
        object.properties().iterator().forEachRemaining(entry -> result.put(entry.getKey(), text(object, entry.getKey())));
        return Map.copyOf(result);
    }

    private byte[] write(JsonNode value) {
        try {
            return objectMapper.writeValueAsBytes(value);
        } catch (JacksonException exception) {
            throw new IllegalStateException("failed to encode sandbox runtime request", exception);
        }
    }

    private JsonNode read(byte[] bytes) {
        if (bytes.length == 0) {
            throw new SandboxProtocolException("sandbox runtime response body is empty");
        }
        try {
            return objectMapper.readTree(bytes);
        } catch (JacksonException exception) {
            throw new SandboxProtocolException("sandbox runtime response body is invalid JSON");
        }
    }

    private static ObjectNode object(JsonNode value, String name) {
        if (!(value instanceof ObjectNode object)) {
            throw new SandboxProtocolException(name + " must be an object");
        }
        return object;
    }

    private static void rejectUnknownFields(ObjectNode object, Set<String> allowed, String name) {
        Iterator<String> names = object.propertyNames().iterator();
        while (names.hasNext()) {
            String field = names.next();
            if (!allowed.contains(field)) {
                throw new SandboxProtocolException(name + " contains unsupported field " + field);
            }
        }
    }

    private static String text(ObjectNode object, String field) {
        JsonNode value = object.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new SandboxProtocolException(field + " must be a nonblank string");
        }
        return value.asText();
    }

    private static void requireText(ObjectNode object, String field, String expected) {
        if (!expected.equals(text(object, field))) {
            throw new SandboxProtocolException(field + " contains an unsupported value");
        }
    }

    private static Optional<String> optionalText(ObjectNode object, String field) {
        JsonNode value = object.get(field);
        if (value == null || value.isNull()) {
            return Optional.empty();
        }
        return Optional.of(text(object, field));
    }

    private static String firstText(ObjectNode object, String first, String second) {
        return optionalText(object, first)
                .or(() -> optionalText(object, second))
                .orElseThrow(() -> new SandboxProtocolException(first + " must be present"));
    }

    private static long nonNegativeLong(ObjectNode object, String field) {
        long value = longValue(object, field);
        if (value < 0) {
            throw new SandboxProtocolException(field + " must be non-negative");
        }
        return value;
    }

    private static Long positiveLong(ObjectNode object, String field) {
        long value = longValue(object, field);
        if (value <= 0) {
            throw new SandboxProtocolException(field + " must be positive");
        }
        return value;
    }

    private static long longValue(ObjectNode object, String field) {
        JsonNode value = object.get(field);
        if (value != null && value.isIntegralNumber()) {
            return value.longValue();
        }
        if (value != null && value.isTextual() && value.asText().matches("^-?[0-9]+$")) {
            try {
                return Long.parseLong(value.asText());
            } catch (NumberFormatException exception) {
                throw new SandboxProtocolException(field + " is outside the integer range");
            }
        }
        throw new SandboxProtocolException(field + " must be an integer");
    }

    private static Optional<Long> optionalLong(ObjectNode object, String field) {
        JsonNode value = object.get(field);
        return value == null || value.isNull() ? Optional.empty() : Optional.of(longValue(object, field));
    }

    private static Optional<Integer> optionalInteger(ObjectNode object, String field) {
        return optionalLong(object, field).map(Math::toIntExact);
    }

    private static boolean booleanValue(ObjectNode object, String field) {
        JsonNode value = object.get(field);
        if (value == null || !value.isBoolean()) {
            throw new SandboxProtocolException(field + " must be boolean");
        }
        return value.asBoolean();
    }

    private static Optional<Boolean> optionalBoolean(ObjectNode object, String field) {
        JsonNode value = object.get(field);
        return value == null || value.isNull() ? Optional.empty() : Optional.of(booleanValue(object, field));
    }

    private static Instant instant(ObjectNode object, String field) {
        try {
            return Instant.parse(text(object, field));
        } catch (RuntimeException exception) {
            if (exception instanceof SandboxProtocolException protocolException) {
                throw protocolException;
            }
            throw new SandboxProtocolException(field + " must be an RFC 3339 instant");
        }
    }

    private static Optional<Instant> optionalInstant(ObjectNode object, String field) {
        return optionalText(object, field).map(ignored -> instant(object, field));
    }

    private static byte[] decodeBase64(ObjectNode object, String field) {
        JsonNode value = object.get(field);
        if (value == null || !value.isTextual()) {
            throw new SandboxProtocolException(field + " must be a base64 string");
        }
        try {
            return Base64.getDecoder().decode(value.textValue());
        } catch (IllegalArgumentException exception) {
            throw new SandboxProtocolException(field + " must be canonical base64");
        }
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String value, String name) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException exception) {
            throw new SandboxProtocolException(name + " contains an unsupported value");
        }
    }

    private static void rename(ObjectNode object, String source, String target) {
        JsonNode value = object.remove(source);
        if (value == null) {
            return;
        }
        if (value.isNumber()) {
            object.put(target, durationSeconds(value));
        } else if (source.toLowerCase(Locale.ROOT).contains("ttl")
                || source.toLowerCase(Locale.ROOT).contains("timeout")) {
            object.put(target, durationSeconds(value));
        } else {
            object.set(target, value);
        }
    }

    private static long durationSeconds(JsonNode value) {
        if (value.isNumber()) {
            return value.longValue();
        }
        if (value.isTextual()) {
            return Duration.parse(value.asText()).toSeconds();
        }
        throw new SandboxProtocolException("sandbox runtime duration is invalid");
    }

    private static String requestId(
            SandboxProviderRequestContext context,
            SandboxProviderRequest request
    ) {
        return "sandbox-request-" + context.operationIdentity().operationId() + replacementSuffix(request);
    }

    private static String idempotencyKey(
            SandboxProviderRequestContext context,
            SandboxProviderRequest request
    ) {
        return context.operationIdentity().idempotencyKey()
                + (request instanceof SandboxFunctionRuntimeSessionReplacementRequest replacement
                ? ":runtime-replacement-" + replacement.sessionReplacementStage().name().toLowerCase(Locale.ROOT)
                : "");
    }

    private static String replacementSuffix(SandboxProviderRequest request) {
        if (!(request instanceof SandboxFunctionRuntimeSessionReplacementRequest replacement)) {
            return "";
        }
        return "-replacement-" + replacement.sessionReplacementStage().name().toLowerCase(Locale.ROOT);
    }

    private enum PayloadKind {
        EMPTY,
        LIST,
        INSTANCE,
        PROCESS,
        ATTACHMENT,
        FILE_STAT,
        FILE_READ,
        FILE_ENTRY,
        FILE_WATCH,
        PORT_LEASE,
        PORT_HTTP,
        SNAPSHOT,
        USAGE
    }
}
