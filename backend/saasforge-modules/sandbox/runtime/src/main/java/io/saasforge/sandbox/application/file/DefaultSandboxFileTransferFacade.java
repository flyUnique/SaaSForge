package io.saasforge.sandbox.application.file;

import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.application.QuerySandboxOperationResultCommand;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxOperationCommand;
import io.saasforge.sandbox.application.SandboxOperationResultView;
import io.saasforge.sandbox.config.SandboxRuntimeProperties;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxException;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxInlineInputWrite;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.provider.SandboxProviderRequests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileStatRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.io.ByteArrayOutputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class DefaultSandboxFileTransferFacade implements SandboxFileTransferFacade {

    // Leave room for base64 expansion and the signed protocol envelope under the 1 MiB transport budget.
    public static final int MAX_CHUNK_BYTES = SandboxInlineInputWrite.CHUNK_BYTES;

    private final SandboxGateway gateway;
    private final SandboxInstanceRepository instances;
    private final SandboxOperationRepository operations;
    private final SandboxRuntimeProperties properties;
    private final Clock clock;

    public DefaultSandboxFileTransferFacade(
            SandboxGateway gateway,
            SandboxInstanceRepository instances,
            SandboxOperationRepository operations,
            SandboxRuntimeProperties properties,
            Clock clock
    ) {
        this.gateway = Objects.requireNonNull(gateway, "gateway must not be null");
        this.instances = Objects.requireNonNull(instances, "instances must not be null");
        this.operations = Objects.requireNonNull(operations, "operations must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public SandboxFileStatResult statFile(StatSandboxFileCommand command) {
        StatSandboxFileCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        Instant deadline = clock.instant().plus(requiredCommand.waitTimeout());
        SandboxProviderInstanceReference providerInstance = providerInstance(
                requiredCommand.scope(),
                requiredCommand.sandboxId());
        return statFile(
                requiredCommand.scope(),
                requiredCommand.actor(),
                requiredCommand.sandboxId(),
                providerInstance,
                requiredCommand.path(),
                requiredCommand.idempotencyKey(),
                deadline, false);
    }

    @Override
    public SandboxFileReadResult readFile(ReadSandboxFileCommand command) {
        return readFile(command, false);
    }

    @Override
    public SandboxFileReadResult readAcceptedFile(ReadSandboxFileCommand command) {
        return readFile(command, true);
    }

    private SandboxFileReadResult readFile(ReadSandboxFileCommand command, boolean acceptedOnly) {
        ReadSandboxFileCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        Instant deadline = clock.instant().plus(requiredCommand.waitTimeout());
        SandboxProviderInstanceReference providerInstance = providerInstance(
                requiredCommand.scope(),
                requiredCommand.sandboxId());
        SandboxFileStatResult stat = statFile(
                requiredCommand.scope(),
                requiredCommand.actor(),
                requiredCommand.sandboxId(),
                providerInstance,
                requiredCommand.path(),
                childKey(requiredCommand.idempotencyKey(), "file-stat:" + requiredCommand.path().value()),
                deadline, acceptedOnly);
        if (stat.directory()) {
            throw new SandboxException(new SandboxError(
                    "SANDBOX_FILE_IS_DIRECTORY",
                    SandboxErrorCategory.PERMANENT,
                    "Sandbox path is a directory",
                    false));
        }
        if (stat.sizeBytes() > requiredCommand.maximumBytes()) {
            throw new SandboxException(new SandboxError(
                    "SANDBOX_FILE_TOO_LARGE",
                    SandboxErrorCategory.RESOURCE_EXHAUSTED,
                    "Sandbox file exceeds maximumBytes",
                    false));
        }
        if (stat.sizeBytes() == 0) {
            if (!stat.digest().equals(SandboxContentDigests.sha256(new byte[0]))) {
                throw new IllegalArgumentException("empty sandbox file digest mismatch");
            }
            return new SandboxFileReadResult(
                    requiredCommand.sandboxId(),
                    stat.operationId(),
                    List.of(),
                    requiredCommand.path(),
                    new byte[0],
                    0L,
                    stat.digest());
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream(Math.toIntExact(stat.sizeBytes()));
        List<Long> readOperationIds = new ArrayList<>();
        long offset = 0L;
        int chunkIndex = 0;
        while (offset < stat.sizeBytes()) {
            int maximumBytes = Math.toIntExact(Math.min(MAX_CHUNK_BYTES, stat.sizeBytes() - offset));
            String readKey = childKey(
                    requiredCommand.idempotencyKey(),
                    "file-read:" + requiredCommand.path().value() + ":" + chunkIndex);
            SandboxOperation operation = readOperation(
                    requiredCommand.scope(),
                    requiredCommand.actor(),
                    requiredCommand.sandboxId(),
                    SandboxOperationType.FILE_READ,
                    new SandboxFileReadRequest(providerInstance, requiredCommand.path(), offset, maximumBytes),
                    readKey,
                    deadline, acceptedOnly);
            SandboxOperationResultView result = gateway.operationResult(new QuerySandboxOperationResultCommand(
                    requiredCommand.scope(),
                    requiredCommand.actor(),
                    operation.id()));
            byte[] chunk = bytes(result.payload());
            if (chunk.length > maximumBytes) {
                throw new IllegalArgumentException("sandbox file read exceeds requested chunk size");
            }
            requireOffset(result.payload(), offset);
            requireChunkDigest(result.payload(), chunk);
            if (chunk.length == 0) {
                throw new SandboxException(new SandboxError(
                        "SANDBOX_FILE_READ_EMPTY_CHUNK",
                        SandboxErrorCategory.PERMANENT,
                        "Sandbox file read returned an empty chunk before EOF",
                        false));
            }
            output.writeBytes(chunk);
            readOperationIds.add(operation.id());
            offset += chunk.length;
            if (eof(result.payload()) && offset < stat.sizeBytes()) {
                throw new SandboxException(new SandboxError(
                        "SANDBOX_FILE_READ_EARLY_EOF",
                        SandboxErrorCategory.PERMANENT,
                        "Sandbox file read reached EOF before stat size",
                        false));
            }
            chunkIndex++;
        }
        byte[] bytes = output.toByteArray();
        if (bytes.length != stat.sizeBytes()) {
            throw new SandboxException(new SandboxError(
                    "SANDBOX_FILE_SIZE_MISMATCH",
                    SandboxErrorCategory.PERMANENT,
                    "Sandbox file size does not match file metadata",
                    false));
        }
        if (!stat.digest().equals(SandboxContentDigests.sha256(bytes))) {
            throw new SandboxException(new SandboxError(
                    "SANDBOX_FILE_DIGEST_MISMATCH",
                    SandboxErrorCategory.PERMANENT,
                    "Sandbox file digest does not match file metadata",
                    false));
        }
        return new SandboxFileReadResult(
                requiredCommand.sandboxId(),
                stat.operationId(),
                readOperationIds,
                requiredCommand.path(),
                bytes,
                bytes.length,
                stat.digest());
    }

    @Override
    public SandboxFileWriteResult writeFile(WriteSandboxFileCommand command) {
        WriteSandboxFileCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        byte[] bytes = requiredCommand.bytes();
        return writeChunks(requiredCommand.scope(), requiredCommand.actor(), requiredCommand.sandboxId(),
                requiredCommand.path(), bytes, SandboxContentDigests.sha256(bytes), requiredCommand.idempotencyKey(),
                requiredCommand.waitTimeout(), null);
    }

    @Override
    public SandboxFileWriteResult writeInlineInput(SandboxInlineInputWrite input, Duration waitTimeout) {
        var create = input.witness().creation();
        return writeChunks(create.scope(), create.actor(), input.artifact().sandboxId(), input.input().path(), input.bytes(),
                input.input().digest(), input.writeKey(), waitTimeout, input);
    }

    private SandboxFileWriteResult writeChunks(SandboxRuntimeScope scope, SandboxActorRef actor, Long sandboxId,
            SandboxWorkspacePath path, byte[] bytes, String wholeDigest, String idempotencyKey, Duration waitTimeout,
            SandboxInlineInputWrite input) {
        Instant deadline = clock.instant().plus(waitTimeout);
        SandboxProviderInstanceReference providerInstance = providerInstance(scope, sandboxId);
        List<Long> operationIds = new ArrayList<>();
        long offset = 0L;
        int chunkIndex = 0;
        do {
            int from = Math.toIntExact(offset);
            int to = Math.min(bytes.length, from + MAX_CHUNK_BYTES);
            byte[] chunk = Arrays.copyOfRange(bytes, from, to);
            boolean finalChunk = to == bytes.length;
            String writeKey = childKey(idempotencyKey, "file-write:" + path.value() + ":" + chunkIndex);
            var request = new SandboxFileWriteRequest(providerInstance, path, chunk, offset, SandboxContentDigests.sha256(chunk),
                    finalChunk, finalChunk ? wholeDigest : null);
            var command = new SandboxOperationCommand(scope, actor, sandboxId, SandboxOperationType.FILE_WRITE, request, writeKey);
            if (input == null) {
                gateway.operate(command);
            } else {
                gateway.writeInlineInput(command, input);
            }
            operationIds.add(requireSucceeded(scope, sandboxId, writeKey, deadline).id());
            offset += chunk.length;
            chunkIndex++;
        } while (offset < bytes.length);
        return new SandboxFileWriteResult(sandboxId, operationIds, path, bytes.length, wholeDigest, chunkIndex);
    }

    private SandboxFileStatResult statFile(
            SandboxRuntimeScope scope,
            SandboxActorRef actor,
            Long sandboxId,
            SandboxProviderInstanceReference providerInstance,
            SandboxWorkspacePath path,
            String idempotencyKey,
            Instant deadline,
            boolean acceptedOnly
    ) {
        SandboxOperation operation = readOperation(
                scope,
                actor,
                sandboxId,
                SandboxOperationType.FILE_STAT,
                new SandboxFileStatRequest(providerInstance, path),
                idempotencyKey,
                deadline, acceptedOnly);
        SandboxOperationResultView result = gateway.operationResult(new QuerySandboxOperationResultCommand(
                scope,
                actor,
                operation.id()));
        return new SandboxFileStatResult(
                sandboxId,
                operation.id(),
                path,
                directory(result.payload()),
                longValue(result.payload(), "sizeBytes"),
                stringValue(result.payload(), "digest"));
    }

    private SandboxOperation readOperation(SandboxRuntimeScope scope, SandboxActorRef actor, Long sandboxId,
            SandboxOperationType type, SandboxProviderRequests.SandboxProviderRequest request, String key,
            Instant deadline, boolean acceptedOnly) {
        if (!acceptedOnly) return submitAndWait(scope, actor, sandboxId, type, request, key, deadline);
        var operation = operations.findByIdempotencyKey(scope, sandboxId, key).orElse(null);
        if (operation == null || operation.status() != SandboxOperationStatus.SUCCEEDED || operation.operationType() != type
                || operation.origin() == null || !actor.actorType().equals(operation.origin().actorType())
                || !Objects.equals(actor.actorId(), operation.origin().actorId()) || !deadline.isAfter(clock.instant())) {
            throw new IllegalStateException("original accepted sandbox read is unavailable");
        }
        return operation;
    }

    private SandboxOperation submitAndWait(
            SandboxRuntimeScope scope,
            SandboxActorRef actor,
            Long sandboxId,
            SandboxOperationType operationType,
            SandboxProviderRequests.SandboxProviderRequest request,
            String idempotencyKey,
            Instant deadline
    ) {
        gateway.operate(new SandboxOperationCommand(
                scope,
                actor,
                sandboxId,
                operationType,
                request,
                idempotencyKey));
        return requireSucceeded(scope, sandboxId, idempotencyKey, deadline);
    }

    private SandboxOperation requireSucceeded(SandboxRuntimeScope scope, Long sandboxId, String idempotencyKey, Instant deadline) {
        WaitOutcome outcome = waitForOperation(scope, sandboxId, idempotencyKey, deadline);
        if (!outcome.succeeded()) {
            throw new SandboxException(outcome.errorOrDefault());
        }
        return outcome.operation();
    }

    private WaitOutcome waitForOperation(
            SandboxRuntimeScope scope,
            Long sandboxId,
            String idempotencyKey,
            Instant deadline
    ) {
        while (true) {
            SandboxOperation operation = operations.findByIdempotencyKey(scope, sandboxId, idempotencyKey)
                    .orElseThrow(() -> new SandboxException(new SandboxError(
                            "SANDBOX_OPERATION_NOT_FOUND",
                            SandboxErrorCategory.PERMANENT,
                            "Sandbox operation was not found",
                            false)));
            if (isTerminal(operation.status())) {
                return new WaitOutcome(operation, false);
            }
            if (!clock.instant().isBefore(deadline)) {
                return new WaitOutcome(operation, true);
            }
            sleep(remaining(deadline));
        }
    }

    private SandboxProviderInstanceReference providerInstance(SandboxRuntimeScope scope, Long sandboxId) {
        SandboxInstance instance = instances.findById(scope, sandboxId)
                .orElseThrow(() -> new SandboxException(new SandboxError(
                        "SANDBOX_INSTANCE_NOT_FOUND",
                        SandboxErrorCategory.PERMANENT,
                        "Sandbox instance was not found",
                        false)));
        return instance.providerInstanceReference()
                .orElseThrow(() -> new SandboxException(new SandboxError(
                        "SANDBOX_PROVIDER_INSTANCE_NOT_READY",
                        SandboxErrorCategory.RETRYABLE_BEFORE_ACCEPT,
                        "Sandbox provider instance reference is not ready",
                        true)));
    }

    private Duration remaining(Instant deadline) {
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (remaining.isZero() || remaining.isNegative()) {
            return Duration.ofMillis(1);
        }
        return remaining;
    }

    private void sleep(Duration remaining) {
        Duration pollInterval = properties.getExecution().getPollInterval();
        if (pollInterval == null || pollInterval.isZero() || pollInterval.isNegative()) {
            pollInterval = Duration.ofMillis(200);
        }
        Duration sleep = remaining.compareTo(pollInterval) < 0 ? remaining : pollInterval;
        try {
            Thread.sleep(sleep.toMillis());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new SandboxException(new SandboxError(
                    "SANDBOX_WAIT_INTERRUPTED",
                    SandboxErrorCategory.RETRYABLE_BEFORE_ACCEPT,
                    "Sandbox operation wait was interrupted",
                    true));
        }
    }

    private static boolean isTerminal(SandboxOperationStatus status) {
        return status == SandboxOperationStatus.SUCCEEDED
                || status == SandboxOperationStatus.FAILED
                || status == SandboxOperationStatus.CANCELLED
                || status == SandboxOperationStatus.UNKNOWN;
    }

    private static long longValue(Map<String, Object> payload, String primaryKey) {
        Object value = payload.get(primaryKey);
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String string) {
            return Long.parseLong(string);
        }
        throw new SandboxException(new SandboxError(
                "SANDBOX_RESULT_FIELD_MISSING",
                SandboxErrorCategory.PERMANENT,
                "Sandbox result field is missing: " + primaryKey,
                false));
    }

    private static String stringValue(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        if (value instanceof String string && !string.isBlank()) {
            return string;
        }
        throw new SandboxException(new SandboxError(
                "SANDBOX_RESULT_FIELD_MISSING",
                SandboxErrorCategory.PERMANENT,
                "Sandbox result field is missing: " + key,
                false));
    }

    private static boolean directory(Map<String, Object> payload) {
        Object value = payload.get("directory");
        if (value instanceof Boolean directory) {
            return directory;
        }
        Object type = payload.get("type");
        return type instanceof String string && string.equalsIgnoreCase("directory");
    }

    private static byte[] bytes(Map<String, Object> payload) {
        Object encoded = payload.get("bytesBase64");
        if (!(encoded instanceof String string) || string.isBlank()) {
            encoded = payload.get("contentBase64");
        }
        if (encoded instanceof String string && !string.isBlank()) {
            return Base64.getDecoder().decode(string);
        }
        throw new SandboxException(new SandboxError(
                "SANDBOX_FILE_BYTES_MISSING",
                SandboxErrorCategory.PERMANENT,
                "Sandbox file read result does not include bytes",
                false));
    }

    private static void requireOffset(Map<String, Object> payload, long expectedOffset) {
        Object value = payload.get("offset");
        long actual;
        if (value instanceof Number number) {
            actual = number.longValue();
        } else if (value instanceof String string) {
            actual = Long.parseLong(string);
        } else {
            throw new SandboxException(new SandboxError(
                    "SANDBOX_FILE_OFFSET_MISSING",
                    SandboxErrorCategory.PERMANENT,
                    "Sandbox file read result does not include offset",
                    false));
        }
        if (actual != expectedOffset) {
            throw new SandboxException(new SandboxError(
                    "SANDBOX_FILE_OFFSET_MISMATCH",
                    SandboxErrorCategory.PERMANENT,
                    "Sandbox file read offset does not match request offset",
                    false));
        }
    }

    private static void requireChunkDigest(Map<String, Object> payload, byte[] chunk) {
        String actualDigest = stringValue(payload, "chunkDigest");
        if (!actualDigest.equals(SandboxContentDigests.sha256(chunk))) {
            throw new SandboxException(new SandboxError(
                    "SANDBOX_FILE_CHUNK_DIGEST_MISMATCH",
                    SandboxErrorCategory.PERMANENT,
                    "Sandbox file read chunk digest does not match content",
                    false));
        }
    }

    private static boolean eof(Map<String, Object> payload) {
        Object value = payload.get("eof");
        if (value instanceof Boolean eof) {
            return eof;
        }
        throw new SandboxException(new SandboxError(
                "SANDBOX_FILE_EOF_MISSING",
                SandboxErrorCategory.PERMANENT,
                "Sandbox file read result does not include EOF",
                false));
    }

    private static String childKey(String idempotencyKey, String suffix) {
        return idempotencyKey + ":" + suffix;
    }

    private record WaitOutcome(
            SandboxOperation operation,
            boolean timedOut
    ) {

        private boolean succeeded() {
            return !timedOut && operation.status() == SandboxOperationStatus.SUCCEEDED;
        }

        private SandboxError errorOrDefault() {
            if (timedOut) {
                return new SandboxError(
                        "SANDBOX_OPERATION_TIMED_OUT",
                        SandboxErrorCategory.RETRYABLE_BEFORE_ACCEPT,
                        "Sandbox operation did not finish before the deadline",
                        true);
            }
            if (operation.error() != null) {
                return operation.error();
            }
            return new SandboxError(
                    "SANDBOX_OPERATION_NOT_SUCCEEDED",
                    SandboxErrorCategory.PERMANENT,
                    "Sandbox operation ended without success",
                    false);
        }
    }
}
