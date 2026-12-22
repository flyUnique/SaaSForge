package io.saasforge.sandbox.application;

import io.saasforge.sandbox.provider.SandboxContentDigests;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.port.SandboxOperationResultRecord;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.sandbox.provider.SandboxProviderUsage;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileEntry;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileWatch;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProcessAttachment;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderSnapshotView;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

public final class SandboxOperationResultCodec {

    private static final TypeReference<Map<String, Object>> PAYLOAD_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    public SandboxOperationResultCodec(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public SandboxOperationResultRecord record(
            SandboxOperation operation,
            SandboxProviderResultPayload payload,
            Instant createdAt
    ) {
        SandboxOperation requiredOperation = Objects.requireNonNull(operation, "operation must not be null");
        EncodedPayload encoded = encode(Objects.requireNonNull(payload, "payload must not be null"));
        String payloadJson = writeJson(encoded.payload());
        return new SandboxOperationResultRecord(
                requiredOperation.scope(),
                requiredOperation.sandboxId(),
                requiredOperation.id(),
                processId(payload),
                requiredOperation.operationType(),
                encoded.kind(),
                sha256(payloadJson),
                payloadJson,
                Objects.requireNonNull(createdAt, "createdAt must not be null")
        );
    }


    public SandboxOperationResultView view(SandboxOperationResultRecord record) {
        SandboxOperationResultRecord requiredRecord = Objects.requireNonNull(record, "record must not be null");
        return new SandboxOperationResultView(
                requiredRecord.operationId(),
                requiredRecord.scope(),
                requiredRecord.sandboxId(),
                Optional.ofNullable(requiredRecord.processId()),
                requiredRecord.operationType(),
                requiredRecord.payloadKind(),
                readJson(requiredRecord.payloadJson()),
                requiredRecord.payloadDigest(),
                requiredRecord.createdAt()
        );
    }

    private EncodedPayload encode(SandboxProviderResultPayload payload) {
        if (payload instanceof SandboxProviderResultPayload.Empty) {
            return new EncodedPayload("EMPTY", ordered());
        }
        if (payload instanceof SandboxProviderResultPayload.ListResult list) {
            return listPayload(list);
        }
        if (payload instanceof SandboxProviderInstanceView view) {
            Map<String, Object> result = ordered();
            result.put("logicalSandboxId", view.logicalSandboxId().toString());
            result.put("providerInstanceRef", view.reference().value());
            result.put("providerScopeTag", view.providerScopeTag());
            result.put("status", view.status().name());
            view.expiresAt().ifPresent(expiresAt -> result.put("expiresAt", expiresAt.toString()));
            view.physicalExpiresAt().ifPresent(
                    expiresAt -> result.put("physicalExpiresAt", expiresAt.toString()));
            view.resourceAttempt().ifPresent(attempt -> {
                result.put("resourceAttemptKind", attempt.kind().name());
                result.put("resourceAttemptOperationId", attempt.operationId().toString());
                result.put("resourceAttemptOperationType", attempt.operationType().name());
                result.put("resourceAttemptRequestDigest", attempt.canonicalRequestDigest());
            });
            return new EncodedPayload("SANDBOX_INSTANCE", result);
        }
        if (payload instanceof SandboxProviderProcessView view) {
            Map<String, Object> result = ordered();
            result.put("logicalProcessId", view.processId().toString());
            result.put("providerProcessId", view.providerProcessId());
            result.put("status", view.status());
            if (view.exitCode() != null) {
                result.put("exitCode", view.exitCode());
            }
            return new EncodedPayload("PROCESS", result);
        }
        if (payload instanceof SandboxProcessAttachment attachment) {
            Map<String, Object> result = ordered();
            result.put("logicalProcessId", attachment.processId().toString());
            result.put("attached", attachment.attached());
            result.put("stdoutBase64", Base64.getEncoder().encodeToString(attachment.stdout()));
            result.put("stderrBase64", Base64.getEncoder().encodeToString(attachment.stderr()));
            result.put("nextCursor", attachment.nextCursor());
            result.put("eof", attachment.eof());
            result.put("truncated", attachment.truncated());
            result.put("gap", attachment.gap());
            return new EncodedPayload("PROCESS_ATTACHMENT", result);
        }
        if (payload instanceof SandboxFileStat stat) {
            Map<String, Object> result = ordered();
            result.put("path", stat.path().value());
            result.put("directory", stat.directory());
            result.put("sizeBytes", stat.sizeBytes());
            result.put("digest", stat.digest());
            return new EncodedPayload("FILE_STAT", result);
        }
        if (payload instanceof SandboxFileReadResult read) {
            Map<String, Object> result = ordered();
            result.put("bytesBase64", Base64.getEncoder().encodeToString(read.bytes()));
            result.put("offset", read.offset());
            result.put("eof", read.eof());
            result.put("chunkDigest", read.chunkDigest());
            return new EncodedPayload("FILE_READ", result);
        }
        if (payload instanceof SandboxFileEntry entry) {
            Map<String, Object> result = ordered();
            result.put("path", entry.path().value());
            result.put("directory", entry.directory());
            result.put("sizeBytes", entry.sizeBytes());
            return new EncodedPayload("FILE_ENTRY", result);
        }
        if (payload instanceof SandboxFileWatch watch) {
            Map<String, Object> result = ordered();
            result.put("path", watch.path().value());
            result.put("watchId", watch.watchId());
            result.put("sequence", watch.sequence());
            result.put("attached", watch.attached());
            result.put("gap", watch.gap());
            result.put("events", watch.events().stream().map(event -> {
                Map<String, Object> encoded = ordered();
                encoded.put("sequence", event.sequence());
                encoded.put("path", event.path().value());
                encoded.put("eventType", event.eventType());
                encoded.put("digest", event.digest());
                encoded.put("gap", event.gap());
                encoded.put("occurredAt", event.occurredAt().toString());
                return encoded;
            }).toList());
            return new EncodedPayload("FILE_WATCH", result);
        }
        if (payload instanceof SandboxPortLeaseView lease) {
            Map<String, Object> result = ordered();
            result.put("leaseId", lease.leaseId());
            result.put("port", lease.port());
            result.put("expiresAt", lease.expiresAt().toString());
            return new EncodedPayload("PORT_LEASE", result);
        }
        if (payload instanceof io.saasforge.sandbox.provider.SandboxPortHttpResponse http) {
            Map<String, Object> result = ordered();
            result.put("statusCode", http.statusCode());
            result.put("headers", http.headers());
            result.put("bodyBase64", Base64.getEncoder().encodeToString(http.body()));
            return new EncodedPayload("PORT_HTTP", result);
        }
        if (payload instanceof SandboxProviderSnapshotView snapshot) {
            Map<String, Object> result = ordered();
            result.put("snapshotId", snapshot.snapshotId().toString());
            result.put("providerSnapshotId", snapshot.providerSnapshotId());
            result.put("digest", snapshot.digest());
            return new EncodedPayload("SNAPSHOT", result);
        }
        if (payload instanceof SandboxProviderUsage usage) {
            Map<String, Object> result = ordered();
            result.put("counters", new TreeMap<>(usage.counters()));
            result.put("dimensions", new TreeMap<>(usage.dimensions()));
            return new EncodedPayload("USAGE", result);
        }
        throw new IllegalArgumentException("unsupported sandbox provider result payload: " + payload.getClass().getName());
    }

    private EncodedPayload listPayload(SandboxProviderResultPayload.ListResult list) {
        Map<String, Object> result = ordered();
        List<Map<String, Object>> items = new ArrayList<>();
        for (SandboxProviderResultPayload item : list.items()) {
            items.add(encode(item).payload());
        }
        result.put("itemKind", list.itemKind());
        result.put("items", items);
        return new EncodedPayload("LIST", result);
    }

    private String writeJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("sandbox operation result payload is not serializable", exception);
        }
    }

    private Map<String, Object> readJson(String payloadJson) {
        try {
            return objectMapper.readValue(payloadJson, PAYLOAD_TYPE);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("sandbox operation result payload is not valid JSON", exception);
        }
    }

    private static Long processId(SandboxProviderResultPayload payload) {
        if (payload instanceof SandboxProviderProcessView process) {
            return process.processId();
        }
        if (payload instanceof SandboxProcessAttachment attachment) {
            return attachment.processId();
        }
        return null;
    }

    private static Map<String, Object> ordered() {
        return new LinkedHashMap<>();
    }

    private static String sha256(String value) {
        return SandboxContentDigests.sha256(value.getBytes(StandardCharsets.UTF_8));
    }

    private record EncodedPayload(String kind, Map<String, Object> payload) {
    }
}
