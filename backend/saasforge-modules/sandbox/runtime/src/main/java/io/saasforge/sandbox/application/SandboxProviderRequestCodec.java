package io.saasforge.sandbox.application;

import io.saasforge.sandbox.provider.SandboxExecutionPolicy;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.provider.SandboxProviderRequests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortLeaseReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderSnapshotReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

public final class SandboxProviderRequestCodec {

    private final ObjectMapper objectMapper;

    public SandboxProviderRequestCodec(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public String encode(SandboxOperationType operationType, SandboxProviderRequest request) {
        Objects.requireNonNull(operationType, "operationType must not be null");
        Objects.requireNonNull(request, "request must not be null");
        Class<? extends SandboxProviderRequest> expectedType = requestClass(operationType);
        if (!expectedType.isInstance(request)) {
            throw new IllegalArgumentException("operation type does not match provider request type");
        }
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("operationType", operationType.name());
        envelope.put("requestType", expectedType.getName());
        envelope.put("request", requestPayload(operationType, request));
        envelope.put("safeRequest", request.toString());
        try {
            return objectMapper.writeValueAsString(envelope);
        } catch (JacksonException exception) {
            throw new IllegalStateException("failed to serialize sandbox provider request", exception);
        }
    }

    public SandboxProviderRequest decode(SandboxOperationType expectedOperationType, String json) {
        Objects.requireNonNull(expectedOperationType, "expectedOperationType must not be null");
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("typed sandbox provider request must not be blank");
        }
        try {
            JsonNode envelope = objectMapper.readTree(json);
            String operationType = text(envelope, "operationType");
            if (!expectedOperationType.name().equals(operationType)) {
                throw new IllegalArgumentException("typed sandbox provider request operation type mismatch");
            }
            Class<? extends SandboxProviderRequest> requestClass = requestClass(expectedOperationType);
            String requestType = text(envelope, "requestType");
            if (!requestClass.getName().equals(requestType)) {
                throw new IllegalArgumentException("typed sandbox provider request class mismatch");
            }
            return request(expectedOperationType, object(envelope, "request"));
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("failed to decode typed sandbox provider request", exception);
        }
    }

    private static Map<String, Object> requestPayload(SandboxOperationType operationType, SandboxProviderRequest request) {
        return switch (operationType) {
            case SANDBOX_CREATE -> sandboxCreatePayload(typed(request, SandboxCreateProviderRequest.class));
            case SANDBOX_INSPECT -> instancePayload(
                    typed(request, SandboxProviderRequests.SandboxInspectProviderRequest.class).instance());
            case SANDBOX_CONNECT -> instancePayload(
                    typed(request, SandboxProviderRequests.SandboxConnectProviderRequest.class).instance());
            case SANDBOX_RENEW -> sandboxRenewPayload(
                    typed(request, SandboxProviderRequests.SandboxRenewProviderRequest.class));
            case SANDBOX_PAUSE -> instancePayload(
                    typed(request, SandboxProviderRequests.SandboxPauseProviderRequest.class).instance());
            case SANDBOX_RESUME -> sandboxResumePayload(
                    typed(request, SandboxProviderRequests.SandboxResumeProviderRequest.class));
            case SANDBOX_KILL -> instancePayload(
                    typed(request, SandboxProviderRequests.SandboxKillProviderRequest.class).instance());
            case SANDBOX_LIST -> sandboxListPayload(
                    typed(request, SandboxProviderRequests.SandboxProviderListRequest.class));
            case PROCESS_START -> processStartPayload(
                    typed(request, SandboxProviderRequests.SandboxProcessStartRequest.class));
            case PROCESS_LIST -> processListPayload(
                    typed(request, SandboxProviderRequests.SandboxProcessListRequest.class));
            case PROCESS_INSPECT -> {
                SandboxProviderRequests.SandboxProcessInspectRequest typed =
                        typed(request, SandboxProviderRequests.SandboxProcessInspectRequest.class);
                yield processReferencePayload(typed.instance(), typed.logicalProcessId(), typed.process());
            }
            case PROCESS_ATTACH -> {
                SandboxProviderRequests.SandboxProcessAttachRequest typed =
                        typed(request, SandboxProviderRequests.SandboxProcessAttachRequest.class);
                Map<String, Object> payload = processReferencePayload(typed.instance(), typed.logicalProcessId(), typed.process());
                payload.put("cursor", typed.cursor());
                payload.put("maxBytes", typed.maxBytes());
                yield payload;
            }
            case PROCESS_INPUT -> processInputPayload(
                    typed(request, SandboxProviderRequests.SandboxProcessInputRequest.class));
            case PROCESS_CLOSE_INPUT -> {
                SandboxProviderRequests.SandboxProcessCloseInputRequest typed =
                        typed(request, SandboxProviderRequests.SandboxProcessCloseInputRequest.class);
                yield processReferencePayload(typed.instance(), typed.logicalProcessId(), typed.process());
            }
            case PROCESS_SIGNAL -> processSignalPayload(
                    typed(request, SandboxProviderRequests.SandboxProcessSignalRequest.class));
            case PROCESS_RESIZE -> processResizePayload(
                    typed(request, SandboxProviderRequests.SandboxProcessResizeRequest.class));
            case PROCESS_WAIT -> processWaitPayload(
                    typed(request, SandboxProviderRequests.SandboxProcessWaitRequest.class));
            case PROCESS_KILL -> {
                SandboxProviderRequests.SandboxProcessKillRequest typed =
                        typed(request, SandboxProviderRequests.SandboxProcessKillRequest.class);
                yield processReferencePayload(typed.instance(), typed.logicalProcessId(), typed.process());
            }
            case FILE_STAT -> {
                SandboxProviderRequests.SandboxFileStatRequest typed =
                        typed(request, SandboxProviderRequests.SandboxFileStatRequest.class);
                yield filePathPayload(typed.instance(), typed.path());
            }
            case FILE_READ -> fileReadPayload(
                    typed(request, SandboxProviderRequests.SandboxFileReadRequest.class));
            case FILE_WRITE -> fileWritePayload(
                    typed(request, SandboxProviderRequests.SandboxFileWriteRequest.class));
            case FILE_LIST -> fileListPayload(
                    typed(request, SandboxProviderRequests.SandboxFileListRequest.class));
            case FILE_MKDIR -> fileMkdirPayload(
                    typed(request, SandboxProviderRequests.SandboxFileMkdirRequest.class));
            case FILE_MOVE -> fileMovePayload(
                    typed(request, SandboxProviderRequests.SandboxFileMoveRequest.class));
            case FILE_REMOVE -> fileRemovePayload(
                    typed(request, SandboxProviderRequests.SandboxFileRemoveRequest.class));
            case FILE_WATCH -> fileWatchPayload(
                    typed(request, SandboxProviderRequests.SandboxFileWatchRequest.class));
            case PORT_EXPOSE -> portExposePayload(
                    typed(request, SandboxProviderRequests.SandboxPortExposeRequest.class));
            case PORT_RESOLVE -> portLeasePayload(
                    typed(request, SandboxProviderRequests.SandboxPortResolveRequest.class).lease());
            case PORT_REQUEST -> {
                var http = typed(request, io.saasforge.sandbox.provider.SandboxPortHttpRequest.class);
                Map<String, Object> payload = portLeasePayload(http.lease());
                payload.put("method", http.method());
                payload.put("pathWithQuery", http.pathWithQuery());
                payload.put("headers", http.headers());
                payload.put("bodyBase64", Base64.getEncoder().encodeToString(http.body()));
                payload.put("maxResponseBytes", http.maxResponseBytes());
                yield payload;
            }
            case PORT_REVOKE -> portLeasePayload(
                    typed(request, SandboxProviderRequests.SandboxPortRevokeRequest.class).lease());
            case SNAPSHOT_CREATE -> snapshotCreatePayload(
                    typed(request, SandboxProviderRequests.SandboxSnapshotCreateRequest.class));
            case SNAPSHOT_RESTORE -> snapshotRestorePayload(
                    typed(request, SandboxProviderRequests.SandboxSnapshotRestoreRequest.class));
            case USAGE_READ -> instancePayload(
                    typed(request, SandboxProviderRequests.SandboxUsageReadRequest.class).instance());
        };
    }

    private static SandboxProviderRequest request(SandboxOperationType operationType, JsonNode node) {
        return switch (operationType) {
            case SANDBOX_CREATE -> new SandboxCreateProviderRequest(
                    longValue(node, "sandboxId"),
                    text(node, "templateDigest"),
                    text(node, "profileDigest"),
                    duration(node, "ttl"),
                    SandboxExecutionPolicy.fromSnapshot(node.toString()));
            case SANDBOX_INSPECT -> new SandboxProviderRequests.SandboxInspectProviderRequest(instance(node));
            case SANDBOX_CONNECT -> new SandboxProviderRequests.SandboxConnectProviderRequest(instance(node));
            case SANDBOX_RENEW -> new SandboxProviderRequests.SandboxRenewProviderRequest(
                    instance(node),
                    instant(node, "expiresAt"));
            case SANDBOX_PAUSE -> new SandboxProviderRequests.SandboxPauseProviderRequest(instance(node));
            case SANDBOX_RESUME -> new SandboxProviderRequests.SandboxResumeProviderRequest(
                    instance(node),
                    optionalSnapshot(node, "snapshot"));
            case SANDBOX_KILL -> new SandboxProviderRequests.SandboxKillProviderRequest(instance(node));
            case SANDBOX_LIST -> new SandboxProviderRequests.SandboxProviderListRequest(
                    selectors(array(node, "selectors")),
                    intValue(node, "limit"));
            case PROCESS_START -> new SandboxProviderRequests.SandboxProcessStartRequest(
                    instance(node),
                    longValue(node, "logicalProcessId"),
                    text(node, "executable"),
                    stringList(array(node, "args")),
                    path(node, "cwd"),
                    stringMap(rejectRemovedEnvironmentSecrets(node)),
                    processLimits(object(node, "limits")),
                    booleanValue(node, "pty"));
            case PROCESS_LIST -> new SandboxProviderRequests.SandboxProcessListRequest(
                    instance(node),
                    intValue(node, "limit"));
            case PROCESS_INSPECT -> new SandboxProviderRequests.SandboxProcessInspectRequest(
                    instance(node),
                    longValue(node, "logicalProcessId"),
                    process(node));
            case PROCESS_ATTACH -> new SandboxProviderRequests.SandboxProcessAttachRequest(
                    instance(node),
                    longValue(node, "logicalProcessId"),
                    process(node),
                    text(node, "cursor"),
                    intValue(node, "maxBytes"));
            case PROCESS_INPUT -> new SandboxProviderRequests.SandboxProcessInputRequest(
                    instance(node),
                    longValue(node, "logicalProcessId"),
                    process(node),
                    bytes(node, "bytesBase64"),
                    longValue(node, "offset"),
                    text(node, "chunkDigest"),
                    booleanValue(node, "finalChunk"),
                    booleanValue(node, "pty"));
            case PROCESS_CLOSE_INPUT -> new SandboxProviderRequests.SandboxProcessCloseInputRequest(
                    instance(node),
                    longValue(node, "logicalProcessId"),
                    process(node));
            case PROCESS_SIGNAL -> new SandboxProviderRequests.SandboxProcessSignalRequest(
                    instance(node),
                    longValue(node, "logicalProcessId"),
                    process(node),
                    text(node, "signal"));
            case PROCESS_RESIZE -> new SandboxProviderRequests.SandboxProcessResizeRequest(
                    instance(node),
                    longValue(node, "logicalProcessId"),
                    process(node),
                    intValue(node, "columns"),
                    intValue(node, "rows"));
            case PROCESS_WAIT -> new SandboxProviderRequests.SandboxProcessWaitRequest(
                    instance(node),
                    longValue(node, "logicalProcessId"),
                    process(node),
                    duration(node, "timeout"));
            case PROCESS_KILL -> new SandboxProviderRequests.SandboxProcessKillRequest(
                    instance(node),
                    longValue(node, "logicalProcessId"),
                    process(node));
            case FILE_STAT -> new SandboxProviderRequests.SandboxFileStatRequest(instance(node), path(node, "path"));
            case FILE_READ -> new SandboxProviderRequests.SandboxFileReadRequest(
                    instance(node),
                    path(node, "path"),
                    longValue(node, "offset"),
                    intValue(node, "maximumBytes"));
            case FILE_WRITE -> new SandboxProviderRequests.SandboxFileWriteRequest(
                    instance(node),
                    path(node, "path"),
                    bytes(node, "bytesBase64"),
                    longValue(node, "offset"),
                    text(node, "chunkDigest"),
                    booleanValue(node, "finalChunk"),
                    nullableText(node, "wholeFileDigest"));
            case FILE_LIST -> new SandboxProviderRequests.SandboxFileListRequest(
                    instance(node),
                    path(node, "path"),
                    intValue(node, "limit"));
            case FILE_MKDIR -> new SandboxProviderRequests.SandboxFileMkdirRequest(
                    instance(node),
                    path(node, "path"),
                    booleanValue(node, "createParents"));
            case FILE_MOVE -> new SandboxProviderRequests.SandboxFileMoveRequest(
                    instance(node),
                    path(node, "source"),
                    path(node, "target"),
                    booleanValue(node, "replaceExisting"));
            case FILE_REMOVE -> new SandboxProviderRequests.SandboxFileRemoveRequest(
                    instance(node),
                    path(node, "path"),
                    booleanValue(node, "recursive"));
            case FILE_WATCH -> new SandboxProviderRequests.SandboxFileWatchRequest(
                    instance(node),
                    path(node, "path"),
                    booleanValue(node, "recursive"),
                    SandboxProviderRequests.SandboxFileWatchAction.valueOf(text(node, "action")),
                    Optional.ofNullable(nullableText(node, "watchId")),
                    longValue(node, "afterSequence"),
                    duration(node, "waitTimeout"));
            case PORT_EXPOSE -> new SandboxProviderRequests.SandboxPortExposeRequest(
                    portTarget(object(node, "target")),
                    portPolicy(object(node, "policy")));
            case PORT_RESOLVE -> new SandboxProviderRequests.SandboxPortResolveRequest(lease(node));
            case PORT_REQUEST -> new io.saasforge.sandbox.provider.SandboxPortHttpRequest(lease(node),
                    text(node, "method"), text(node, "pathWithQuery"), stringMap(object(node, "headers")),
                    bytes(node, "bodyBase64"), intValue(node, "maxResponseBytes"));
            case PORT_REVOKE -> new SandboxProviderRequests.SandboxPortRevokeRequest(lease(node));
            case SNAPSHOT_CREATE -> new SandboxProviderRequests.SandboxSnapshotCreateRequest(
                    instance(node),
                    snapshotRequest(object(node, "snapshot")));
            case SNAPSHOT_RESTORE -> new SandboxProviderRequests.SandboxSnapshotRestoreRequest(
                    instance(node),
                    snapshot(node, "snapshot"),
                    booleanValue(node, "replaceInstance"));
            case USAGE_READ -> new SandboxProviderRequests.SandboxUsageReadRequest(instance(node));
        };
    }

    private static Map<String, Object> sandboxCreatePayload(SandboxCreateProviderRequest request) {
        Map<String, Object> payload = map();
        payload.put("sandboxId", request.sandboxId());
        payload.put("templateDigest", request.templateDigest());
        payload.put("profileDigest", request.profileDigest());
        payload.put("ttl", request.ttl().toString());
        payload.put("executionPolicy", Map.of("networkAllowed", request.executionPolicy().networkAllowed(),
                "backgroundProcessAllowed", request.executionPolicy().backgroundProcessAllowed()));
        return payload;
    }

    private static Map<String, Object> sandboxRenewPayload(SandboxProviderRequests.SandboxRenewProviderRequest request) {
        Map<String, Object> payload = instancePayload(request.instance());
        payload.put("expiresAt", request.expiresAt().toString());
        return payload;
    }

    private static Map<String, Object> sandboxResumePayload(SandboxProviderRequests.SandboxResumeProviderRequest request) {
        Map<String, Object> payload = instancePayload(request.instance());
        payload.put("snapshot", request.snapshot().map(SandboxProviderSnapshotReference::value).orElse(null));
        return payload;
    }

    private static Map<String, Object> sandboxListPayload(SandboxProviderRequests.SandboxProviderListRequest request) {
        Map<String, Object> payload = map();
        payload.put("selectors", request.selectors().stream()
                .map(SandboxProviderRequestCodec::selectorPayload)
                .toList());
        payload.put("limit", request.limit());
        return payload;
    }

    private static Map<String, Object> selectorPayload(SandboxProviderRequests.SandboxProviderInstanceSelector selector) {
        Map<String, Object> payload = map();
        payload.put("logicalSandboxId", selector.logicalSandboxId());
        payload.put("expectedReference", selector.expectedReference()
                .map(SandboxProviderInstanceReference::value)
                .orElse(null));
        payload.put("providerScopeTag", selector.providerScopeTag());
        payload.put("resourceAttempt", selector.resourceAttempt()
                .map(SandboxProviderRequestCodec::resourceAttemptPayload)
                .orElse(null));
        return payload;
    }

    private static Map<String, Object> resourceAttemptPayload(SandboxProviderResourceAttempt attempt) {
        Map<String, Object> payload = map();
        payload.put("kind", attempt.kind().name());
        payload.put("operationId", attempt.operationId());
        payload.put("operationType", attempt.operationType().name());
        payload.put("canonicalRequestDigest", attempt.canonicalRequestDigest());
        return payload;
    }

    private static Map<String, Object> processStartPayload(SandboxProviderRequests.SandboxProcessStartRequest request) {
        Map<String, Object> payload = instancePayload(request.instance());
        payload.put("logicalProcessId", request.logicalProcessId());
        payload.put("executable", request.executable());
        payload.put("args", request.args());
        payload.put("cwd", request.cwd().value());
        payload.put("environmentLiterals", sortedMap(request.environmentLiterals()));
        payload.put("limits", processLimitsPayload(request.limits()));
        payload.put("pty", request.pty());
        return payload;
    }

    private static Map<String, Object> processLimitsPayload(SandboxProviderRequests.SandboxProcessLimits limits) {
        Map<String, Object> payload = map();
        payload.put("cpuCount", limits.cpuCount());
        payload.put("memoryBytes", limits.memoryBytes());
        payload.put("outputBytes", limits.outputBytes());
        payload.put("wallClockTimeout", limits.wallClockTimeout().toString());
        return payload;
    }

    private static Map<String, String> sortedMap(Map<String, String> values) {
        return new TreeMap<>(values);
    }

    private static Map<String, Object> processReferencePayload(
            SandboxProviderInstanceReference instance,
            Long logicalProcessId,
            SandboxProviderProcessReference process
    ) {
        Map<String, Object> payload = instancePayload(instance);
        payload.put("logicalProcessId", logicalProcessId);
        payload.put("process", process.value());
        return payload;
    }

    private static Map<String, Object> processInputPayload(SandboxProviderRequests.SandboxProcessInputRequest request) {
        Map<String, Object> payload = processReferencePayload(
                request.instance(),
                request.logicalProcessId(),
                request.process()
        );
        payload.put("bytesBase64", Base64.getEncoder().encodeToString(request.bytes()));
        payload.put("offset", request.offset());
        payload.put("chunkDigest", request.chunkDigest());
        payload.put("finalChunk", request.finalChunk());
        payload.put("pty", request.pty());
        return payload;
    }

    private static Map<String, Object> processSignalPayload(SandboxProviderRequests.SandboxProcessSignalRequest request) {
        Map<String, Object> payload = processReferencePayload(
                request.instance(),
                request.logicalProcessId(),
                request.process()
        );
        payload.put("signal", request.signal());
        return payload;
    }

    private static Map<String, Object> processResizePayload(SandboxProviderRequests.SandboxProcessResizeRequest request) {
        Map<String, Object> payload = processReferencePayload(
                request.instance(),
                request.logicalProcessId(),
                request.process()
        );
        payload.put("columns", request.columns());
        payload.put("rows", request.rows());
        return payload;
    }

    private static Map<String, Object> processWaitPayload(SandboxProviderRequests.SandboxProcessWaitRequest request) {
        Map<String, Object> payload = processReferencePayload(
                request.instance(),
                request.logicalProcessId(),
                request.process()
        );
        payload.put("timeout", request.timeout().toString());
        return payload;
    }

    private static Map<String, Object> processListPayload(SandboxProviderRequests.SandboxProcessListRequest request) {
        Map<String, Object> payload = instancePayload(request.instance());
        payload.put("limit", request.limit());
        return payload;
    }

    private static Map<String, Object> filePathPayload(
            SandboxProviderInstanceReference instance,
            SandboxWorkspacePath path
    ) {
        Map<String, Object> payload = instancePayload(instance);
        payload.put("path", path.value());
        return payload;
    }

    private static Map<String, Object> fileReadPayload(SandboxProviderRequests.SandboxFileReadRequest request) {
        Map<String, Object> payload = filePathPayload(request.instance(), request.path());
        payload.put("offset", request.offset());
        payload.put("maximumBytes", request.maximumBytes());
        return payload;
    }

    private static Map<String, Object> fileWritePayload(SandboxProviderRequests.SandboxFileWriteRequest request) {
        Map<String, Object> payload = filePathPayload(request.instance(), request.path());
        payload.put("bytesBase64", Base64.getEncoder().encodeToString(request.bytes()));
        payload.put("offset", request.offset());
        payload.put("chunkDigest", request.chunkDigest());
        payload.put("finalChunk", request.finalChunk());
        payload.put("wholeFileDigest", request.wholeFileDigest());
        return payload;
    }

    private static Map<String, Object> fileListPayload(SandboxProviderRequests.SandboxFileListRequest request) {
        Map<String, Object> payload = filePathPayload(request.instance(), request.path());
        payload.put("limit", request.limit());
        return payload;
    }

    private static Map<String, Object> fileMkdirPayload(SandboxProviderRequests.SandboxFileMkdirRequest request) {
        Map<String, Object> payload = filePathPayload(request.instance(), request.path());
        payload.put("createParents", request.createParents());
        return payload;
    }

    private static Map<String, Object> fileMovePayload(SandboxProviderRequests.SandboxFileMoveRequest request) {
        Map<String, Object> payload = instancePayload(request.instance());
        payload.put("source", request.source().value());
        payload.put("target", request.target().value());
        payload.put("replaceExisting", request.replaceExisting());
        return payload;
    }

    private static Map<String, Object> fileRemovePayload(SandboxProviderRequests.SandboxFileRemoveRequest request) {
        Map<String, Object> payload = filePathPayload(request.instance(), request.path());
        payload.put("recursive", request.recursive());
        return payload;
    }

    private static Map<String, Object> fileWatchPayload(SandboxProviderRequests.SandboxFileWatchRequest request) {
        Map<String, Object> payload = filePathPayload(request.instance(), request.path());
        payload.put("recursive", request.recursive());
        payload.put("action", request.action().name());
        payload.put("watchId", request.watchId().orElse(null));
        payload.put("afterSequence", request.afterSequence());
        payload.put("waitTimeout", request.waitTimeout().toString());
        return payload;
    }

    private static Map<String, Object> portExposePayload(SandboxProviderRequests.SandboxPortExposeRequest request) {
        Map<String, Object> payload = map();
        Map<String, Object> target = map();
        target.put("instance", request.target().instance().value());
        target.put("port", request.target().port());
        target.put("protocol", request.target().protocol());
        payload.put("target", target);
        Map<String, Object> policy = map();
        policy.put("publicAccess", request.policy().publicAccess());
        policy.put("capabilityTtl", request.policy().capabilityTtl().toString());
        policy.put("allowedCidrs", request.policy().allowedCidrs());
        payload.put("policy", policy);
        return payload;
    }

    private static Map<String, Object> portLeasePayload(SandboxPortLeaseReference lease) {
        Map<String, Object> payload = map();
        payload.put("lease", lease.value());
        return payload;
    }

    private static Map<String, Object> snapshotCreatePayload(SandboxProviderRequests.SandboxSnapshotCreateRequest request) {
        Map<String, Object> payload = instancePayload(request.instance());
        Map<String, Object> snapshot = map();
        snapshot.put("includeMemory", request.snapshot().includeMemory());
        snapshot.put("label", request.snapshot().label());
        payload.put("snapshot", snapshot);
        return payload;
    }

    private static Map<String, Object> snapshotRestorePayload(SandboxProviderRequests.SandboxSnapshotRestoreRequest request) {
        Map<String, Object> payload = instancePayload(request.instance());
        payload.put("snapshot", request.snapshot().value());
        payload.put("replaceInstance", request.replaceInstance());
        return payload;
    }

    private static Map<String, Object> instancePayload(SandboxProviderInstanceReference instance) {
        Map<String, Object> payload = map();
        payload.put("instance", instance.value());
        return payload;
    }

    private static SandboxProviderInstanceReference instance(JsonNode node) {
        return new SandboxProviderInstanceReference(text(node, "instance"));
    }

    private static SandboxProviderProcessReference process(JsonNode node) {
        return new SandboxProviderProcessReference(text(node, "process"));
    }

    private static SandboxProviderSnapshotReference snapshot(JsonNode node, String field) {
        return new SandboxProviderSnapshotReference(text(node, field));
    }

    private static Optional<SandboxProviderSnapshotReference> optionalSnapshot(JsonNode node, String field) {
        String value = nullableText(node, field);
        return value == null ? Optional.empty() : Optional.of(new SandboxProviderSnapshotReference(value));
    }

    private static SandboxWorkspacePath path(JsonNode node, String field) {
        return new SandboxWorkspacePath(text(node, field));
    }

    private static SandboxPortLeaseReference lease(JsonNode node) {
        return new SandboxPortLeaseReference(text(node, "lease"));
    }

    private static List<SandboxProviderRequests.SandboxProviderInstanceSelector> selectors(JsonNode node) {
        List<SandboxProviderRequests.SandboxProviderInstanceSelector> result = new ArrayList<>();
        for (JsonNode item : node) {
            result.add(new SandboxProviderRequests.SandboxProviderInstanceSelector(
                    longValue(item, "logicalSandboxId"),
                    optionalInstance(item, "expectedReference"),
                    text(item, "providerScopeTag"),
                    optionalResourceAttempt(item, "resourceAttempt")
            ));
        }
        return result;
    }

    private static Optional<SandboxProviderInstanceReference> optionalInstance(JsonNode node, String field) {
        String value = nullableText(node, field);
        return value == null ? Optional.empty() : Optional.of(new SandboxProviderInstanceReference(value));
    }

    private static Optional<SandboxProviderResourceAttempt> optionalResourceAttempt(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return Optional.empty();
        }
        if (!value.isObject()) {
            throw new IllegalArgumentException(field + " must be an object");
        }
        return Optional.of(new SandboxProviderResourceAttempt(
                SandboxProviderResourceAttemptKind.valueOf(text(value, "kind")),
                longValue(value, "operationId"),
                SandboxOperationType.valueOf(text(value, "operationType")),
                text(value, "canonicalRequestDigest")
        ));
    }

    private static List<String> strings(JsonNode node) {
        List<String> result = new ArrayList<>();
        for (JsonNode item : node) {
            if (!item.isTextual() || item.asText().isBlank()) {
                throw new IllegalArgumentException("array item must be a nonblank string");
            }
            result.add(item.asText());
        }
        return result;
    }

    private static List<String> stringList(JsonNode node) {
        List<String> result = new ArrayList<>();
        for (JsonNode item : node) {
            if (!item.isTextual()) {
                throw new IllegalArgumentException("array item must be a string");
            }
            result.add(item.asText());
        }
        return result;
    }

    private static JsonNode rejectRemovedEnvironmentSecrets(JsonNode node) {
        if (node.has("environmentSecrets")) {
            throw new IllegalArgumentException("environmentSecrets is no longer supported");
        }
        return object(node, "environmentLiterals");
    }

    private static Map<String, String> stringMap(JsonNode node) {
        Map<String, String> result = new LinkedHashMap<>();
        node.properties().iterator().forEachRemaining(entry -> {
            if (!entry.getValue().isTextual() || entry.getValue().asText().isBlank()) {
                throw new IllegalArgumentException("map value must be a nonblank string");
            }
            result.put(entry.getKey(), entry.getValue().asText());
        });
        return result;
    }

    private static SandboxProviderRequests.SandboxProcessLimits processLimits(JsonNode node) {
        return new SandboxProviderRequests.SandboxProcessLimits(
                intValue(node, "cpuCount"),
                longValue(node, "memoryBytes"),
                longValue(node, "outputBytes"),
                duration(node, "wallClockTimeout")
        );
    }

    private static SandboxProviderRequests.SandboxProviderPortTarget portTarget(JsonNode node) {
        return new SandboxProviderRequests.SandboxProviderPortTarget(
                instance(node),
                intValue(node, "port"),
                text(node, "protocol")
        );
    }

    private static SandboxProviderRequests.SandboxPortPolicy portPolicy(JsonNode node) {
        return new SandboxProviderRequests.SandboxPortPolicy(
                booleanValue(node, "publicAccess"),
                duration(node, "capabilityTtl"),
                strings(array(node, "allowedCidrs"))
        );
    }

    private static SandboxProviderRequests.SandboxSnapshotRequest snapshotRequest(JsonNode node) {
        return new SandboxProviderRequests.SandboxSnapshotRequest(
                booleanValue(node, "includeMemory"),
                text(node, "label")
        );
    }

    private static Duration duration(JsonNode node, String field) {
        return Duration.parse(text(node, field));
    }

    private static Instant instant(JsonNode node, String field) {
        return Instant.parse(text(node, field));
    }

    private static byte[] bytes(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()) {
            throw new IllegalArgumentException(field + " must be a base64 string");
        }
        return Base64.getDecoder().decode(value.asText());
    }

    private static JsonNode object(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isObject()) {
            throw new IllegalArgumentException(field + " must be an object");
        }
        return value;
    }

    private static JsonNode array(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isArray()) {
            throw new IllegalArgumentException(field + " must be an array");
        }
        return value;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException(field + " must be a nonblank string");
        }
        return value.asText();
    }

    private static String nullableText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException(field + " must be a nonblank string or null");
        }
        return value.asText();
    }

    private static Long longValue(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.canConvertToLong()) {
            throw new IllegalArgumentException(field + " must be a long");
        }
        return value.longValue();
    }

    private static int intValue(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.canConvertToInt()) {
            throw new IllegalArgumentException(field + " must be an int");
        }
        return value.intValue();
    }

    private static boolean booleanValue(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isBoolean()) {
            throw new IllegalArgumentException(field + " must be a boolean");
        }
        return value.booleanValue();
    }

    private static <T extends SandboxProviderRequest> T typed(SandboxProviderRequest request, Class<T> type) {
        return type.cast(request);
    }

    private static Map<String, Object> map() {
        return new LinkedHashMap<>();
    }

    private static Class<? extends SandboxProviderRequest> requestClass(SandboxOperationType operationType) {
        return switch (operationType) {
            case SANDBOX_CREATE -> SandboxProviderRequests.SandboxCreateProviderRequest.class;
            case SANDBOX_INSPECT -> SandboxProviderRequests.SandboxInspectProviderRequest.class;
            case SANDBOX_CONNECT -> SandboxProviderRequests.SandboxConnectProviderRequest.class;
            case SANDBOX_RENEW -> SandboxProviderRequests.SandboxRenewProviderRequest.class;
            case SANDBOX_PAUSE -> SandboxProviderRequests.SandboxPauseProviderRequest.class;
            case SANDBOX_RESUME -> SandboxProviderRequests.SandboxResumeProviderRequest.class;
            case SANDBOX_KILL -> SandboxProviderRequests.SandboxKillProviderRequest.class;
            case SANDBOX_LIST -> SandboxProviderRequests.SandboxProviderListRequest.class;
            case PROCESS_START -> SandboxProviderRequests.SandboxProcessStartRequest.class;
            case PROCESS_LIST -> SandboxProviderRequests.SandboxProcessListRequest.class;
            case PROCESS_INSPECT -> SandboxProviderRequests.SandboxProcessInspectRequest.class;
            case PROCESS_ATTACH -> SandboxProviderRequests.SandboxProcessAttachRequest.class;
            case PROCESS_INPUT -> SandboxProviderRequests.SandboxProcessInputRequest.class;
            case PROCESS_CLOSE_INPUT -> SandboxProviderRequests.SandboxProcessCloseInputRequest.class;
            case PROCESS_SIGNAL -> SandboxProviderRequests.SandboxProcessSignalRequest.class;
            case PROCESS_RESIZE -> SandboxProviderRequests.SandboxProcessResizeRequest.class;
            case PROCESS_WAIT -> SandboxProviderRequests.SandboxProcessWaitRequest.class;
            case PROCESS_KILL -> SandboxProviderRequests.SandboxProcessKillRequest.class;
            case FILE_STAT -> SandboxProviderRequests.SandboxFileStatRequest.class;
            case FILE_READ -> SandboxProviderRequests.SandboxFileReadRequest.class;
            case FILE_WRITE -> SandboxProviderRequests.SandboxFileWriteRequest.class;
            case FILE_LIST -> SandboxProviderRequests.SandboxFileListRequest.class;
            case FILE_MKDIR -> SandboxProviderRequests.SandboxFileMkdirRequest.class;
            case FILE_MOVE -> SandboxProviderRequests.SandboxFileMoveRequest.class;
            case FILE_REMOVE -> SandboxProviderRequests.SandboxFileRemoveRequest.class;
            case FILE_WATCH -> SandboxProviderRequests.SandboxFileWatchRequest.class;
            case PORT_EXPOSE -> SandboxProviderRequests.SandboxPortExposeRequest.class;
            case PORT_RESOLVE -> SandboxProviderRequests.SandboxPortResolveRequest.class;
            case PORT_REQUEST -> io.saasforge.sandbox.provider.SandboxPortHttpRequest.class;
            case PORT_REVOKE -> SandboxProviderRequests.SandboxPortRevokeRequest.class;
            case SNAPSHOT_CREATE -> SandboxProviderRequests.SandboxSnapshotCreateRequest.class;
            case SNAPSHOT_RESTORE -> SandboxProviderRequests.SandboxSnapshotRestoreRequest.class;
            case USAGE_READ -> SandboxProviderRequests.SandboxUsageReadRequest.class;
        };
    }
}
