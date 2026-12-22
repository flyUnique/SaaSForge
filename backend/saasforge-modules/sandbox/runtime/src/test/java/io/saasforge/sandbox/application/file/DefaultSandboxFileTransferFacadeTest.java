package io.saasforge.sandbox.application.file;

import io.saasforge.sandbox.application.CreateSandboxCommand;
import io.saasforge.sandbox.application.InspectSandboxCommand;
import io.saasforge.sandbox.application.PauseSandboxCommand;
import io.saasforge.sandbox.application.QuerySandboxOperationResultCommand;
import io.saasforge.sandbox.application.ReconcileSandboxOperationCommand;
import io.saasforge.sandbox.application.RenewSandboxCommand;
import io.saasforge.sandbox.application.RequestSandboxTerminateCommand;
import io.saasforge.sandbox.application.ResumeSandboxCommand;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxInstanceView;
import io.saasforge.sandbox.application.SandboxOperationCommand;
import io.saasforge.sandbox.application.SandboxOperationResultView;
import io.saasforge.sandbox.application.SandboxOperationView;
import io.saasforge.sandbox.application.SandboxProcessView;
import io.saasforge.sandbox.application.StartSandboxProcessCommand;
import io.saasforge.sandbox.config.SandboxRuntimeProperties;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.provider.SandboxProviderRequests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class DefaultSandboxFileTransferFacadeTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);
    private static final SandboxActorRef ACTOR = new SandboxActorRef("SYSTEM", null, "sandbox-system:file-transfer-test");
    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final String DIGEST = "sha256:" + "a".repeat(64);

    private final InMemoryInstanceRepository instances = new InMemoryInstanceRepository();
    private final InMemoryOperationRepository operations = new InMemoryOperationRepository();
    private final RecordingSandboxGateway gateway = new RecordingSandboxGateway(operations);
    private final SandboxFileTransferFacade facade = new DefaultSandboxFileTransferFacade(
            gateway,
            instances,
            operations,
            properties(),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp() {
        instances.insert(instance(SCOPE, 101L));
    }

    @Test
    void writesEmptyFileAsFinalChunk() {
        SandboxFileWriteResult result = facade.writeFile(new WriteSandboxFileCommand(
                SCOPE, ACTOR, 101L, new SandboxWorkspacePath("empty.txt"), new byte[0],
                Duration.ofSeconds(5), "empty"));
        assertThat(result.chunks()).isEqualTo(1);
        assertThat(gateway.fileWrites).singleElement().satisfies(write -> {
            assertThat(write.bytes()).isEmpty();
            assertThat(write.finalChunk()).isTrue();
            assertThat(write.wholeFileDigest()).isEqualTo(digest(new byte[0]));
        });
    }

    @Test
    void writesFileInBoundedChunksAndMarksOnlyFinalChunkWithWholeDigest() {
        byte[] bytes = new byte[DefaultSandboxFileTransferFacade.MAX_CHUNK_BYTES + 5];
        Arrays.fill(bytes, (byte) 'a');
        Arrays.fill(bytes, DefaultSandboxFileTransferFacade.MAX_CHUNK_BYTES, bytes.length, (byte) 'b');

        SandboxFileWriteResult result = facade.writeFile(new WriteSandboxFileCommand(
                SCOPE,
                ACTOR,
                101L,
                new SandboxWorkspacePath("workspace/input.bin"),
                bytes,
                Duration.ofSeconds(5),
                "upload-1"));

        assertThat(result.sizeBytes()).isEqualTo(bytes.length);
        assertThat(result.digest()).isEqualTo(digest(bytes));
        assertThat(result.chunks()).isEqualTo(2);
        assertThat(result.operationIds()).containsExactly(201L, 202L);
        assertThat(gateway.calls).containsExactly("operate:FILE_WRITE", "operate:FILE_WRITE");
        assertThat(gateway.fileWrites).hasSize(2);
        assertThat(gateway.fileWrites.get(0)).satisfies(write -> {
            assertThat(write.path().value()).isEqualTo("workspace/input.bin");
            assertThat(write.offset()).isZero();
            assertThat(write.bytes()).hasSize(DefaultSandboxFileTransferFacade.MAX_CHUNK_BYTES);
            assertThat(write.chunkDigest()).isEqualTo(digest(write.bytes()));
            assertThat(write.finalChunk()).isFalse();
            assertThat(write.wholeFileDigest()).isNull();
        });
        assertThat(gateway.fileWrites.get(1)).satisfies(write -> {
            assertThat(write.offset()).isEqualTo(DefaultSandboxFileTransferFacade.MAX_CHUNK_BYTES);
            assertThat(write.bytes()).hasSize(5);
            assertThat(write.chunkDigest()).isEqualTo(digest(write.bytes()));
            assertThat(write.finalChunk()).isTrue();
            assertThat(write.wholeFileDigest()).isEqualTo(digest(bytes));
        });
    }

    @Test
    void readsFileByStatThenChunkedReadsAndVerifiesProviderDigests() {
        byte[] bytes = new byte[DefaultSandboxFileTransferFacade.MAX_CHUNK_BYTES + 7];
        Arrays.fill(bytes, (byte) 'x');
        Arrays.fill(bytes, DefaultSandboxFileTransferFacade.MAX_CHUNK_BYTES, bytes.length, (byte) 'y');
        gateway.fileBytes = bytes;

        SandboxFileReadResult result = facade.readFile(new ReadSandboxFileCommand(
                SCOPE,
                ACTOR,
                101L,
                new SandboxWorkspacePath("workspace/result.bin"),
                bytes.length,
                Duration.ofSeconds(5),
                "read-1"));

        assertThat(result.sizeBytes()).isEqualTo(bytes.length);
        assertThat(result.digest()).isEqualTo(digest(bytes));
        assertThat(result.bytes()).isEqualTo(bytes);
        assertThat(result.statOperationId()).isEqualTo(201L);
        assertThat(result.readOperationIds()).containsExactly(202L, 203L);
        assertThat(gateway.calls).containsExactly("operate:FILE_STAT", "operate:FILE_READ", "operate:FILE_READ");
    }

    private static SandboxRuntimeProperties properties() {
        SandboxRuntimeProperties properties = new SandboxRuntimeProperties();
        properties.getExecution().setPollInterval(Duration.ofMillis(1));
        return properties;
    }

    private static final class RecordingSandboxGateway implements SandboxGateway {

        private final InMemoryOperationRepository operations;
        private final List<String> calls = new ArrayList<>();
        private final List<SandboxFileWriteRequest> fileWrites = new ArrayList<>();
        private final Map<Long, SandboxOperationCommand> commandsByOperationId = new LinkedHashMap<>();
        private byte[] fileBytes = "result".getBytes(StandardCharsets.UTF_8);
        private long nextOperationId = 200L;

        private RecordingSandboxGateway(InMemoryOperationRepository operations) {
            this.operations = operations;
        }

        @Override
        public SandboxOperationView operate(SandboxOperationCommand command) {
            calls.add("operate:" + command.operationType());
            if (command.request() instanceof SandboxFileWriteRequest write) {
                fileWrites.add(write);
            }
            SandboxOperation operation = operation(
                    ++nextOperationId,
                    command.scope(),
                    command.sandboxId(),
                    command.operationType(),
                    command.idempotencyKey());
            operations.insert(operation, "{}");
            commandsByOperationId.put(operation.id(), command);
            return operationView(operation);
        }

        @Override
        public SandboxOperationResultView operationResult(QuerySandboxOperationResultCommand command) {
            SandboxOperation operation = operations.findById(command.scope(), command.operationId()).orElseThrow();
            SandboxOperationCommand original = commandsByOperationId.get(operation.id());
            if (operation.operationType() == SandboxOperationType.FILE_STAT) {
                return result(operation, "FILE_STAT", Map.of(
                        "path", ((SandboxProviderRequests.SandboxFileStatRequest) original.request()).path().value(),
                        "directory", false,
                        "sizeBytes", fileBytes.length,
                        "digest", digest(fileBytes)));
            }
            if (operation.operationType() == SandboxOperationType.FILE_READ) {
                SandboxFileReadRequest read = (SandboxFileReadRequest) original.request();
                int from = Math.toIntExact(read.offset());
                int to = Math.min(fileBytes.length, from + read.maximumBytes());
                byte[] chunk = Arrays.copyOfRange(fileBytes, from, to);
                return result(operation, "FILE_READ", Map.of(
                        "bytesBase64", Base64.getEncoder().encodeToString(chunk),
                        "offset", read.offset(),
                        "eof", to >= fileBytes.length,
                        "chunkDigest", digest(chunk)));
            }
            return result(operation, operation.operationType().name(), Map.of());
        }

        @Override
        public SandboxInstanceView create(CreateSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView inspect(InspectSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView renew(RenewSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView pause(PauseSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView resume(ResumeSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxProcessView startProcess(StartSandboxProcessCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView requestTerminate(RequestSandboxTerminateCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxOperationView reconcile(ReconcileSandboxOperationCommand command) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class InMemoryInstanceRepository implements SandboxInstanceRepository {
        @Override
        public io.saasforge.sandbox.port.SandboxInstanceRepository.SandboxCreationIdentity reserveCreation(io.saasforge.sandbox.port.SandboxInstanceRepository.SandboxCreationIdentity request) {
            throw new AssertionError("Unused test capability: SandboxInstanceRepository.reserveCreation");
        }
        @Override
        public java.util.Map<io.saasforge.sandbox.core.runtime.SandboxInstanceStatus, Long> countPlatformInstances(String providerCode) {
            throw new AssertionError("Unused test capability: SandboxInstanceRepository.countPlatformInstances");
        }





        private final Map<Long, SandboxInstance> rows = new LinkedHashMap<>();

        @Override
        public Optional<SandboxInstance> findById(SandboxRuntimeScope scope, Long id) {
            return Optional.ofNullable(rows.get(key(scope, id)));
        }

        @Override
        public Optional<SandboxInstance> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
            return findById(scope, id);
        }

        @Override
        public List<SandboxInstance> findExpiredLive(Instant now, int limit) {
            return List.of();
        }

        @Override
        public List<SandboxInstance> findPhysicalSessionsDue(Instant now, Instant renewBefore, int limit) {
            return List.of();
        }

        @Override
        public List<SandboxInstance> findPage(
                SandboxRuntimeScope scope,
                SandboxInstanceStatus status,
                String providerCode,
                String ownerType,
                String ownerRef,
                Instant createdBefore,
                Long idBefore,
                int limit
        ) {
            return rows.values().stream()
                    .filter(row -> row.scope().equals(scope))
                    .sorted(Comparator.comparing(SandboxInstance::createdAt).reversed())
                    .limit(limit)
                    .toList();
        }

        @Override
        public void insert(SandboxInstance aggregate) {
            rows.put(key(aggregate.scope(), aggregate.id()), aggregate);
        }

        @Override
        public boolean updateIfVersionMatches(SandboxInstance next, long expectedVersionNo) {
            return false;
        }

        @Override
        public boolean updateProviderSessionIfMatches(
                SandboxInstance next,
                long expectedVersionNo,
                long expectedFencingToken,
                long expectedProviderSessionVersion,
                String expectedProviderSessionDigest
        ) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class InMemoryOperationRepository implements SandboxOperationRepository {
        @Override
        public java.util.Optional<io.saasforge.sandbox.core.runtime.SandboxOperation> findLatestByType(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type) {
            throw new AssertionError("Unused test capability: SandboxOperationRepository.findLatestByType");
        }
        @Override
        public boolean existsUnresolvedByType(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type) {
            throw new AssertionError("Unused test capability: SandboxOperationRepository.existsUnresolvedByType");
        }
        @Override
        public boolean existsDefinitiveFailureByType(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type) {
            throw new AssertionError("Unused test capability: SandboxOperationRepository.existsDefinitiveFailureByType");
        }
        @Override
        public java.util.List<io.saasforge.sandbox.core.runtime.SandboxOperation> findPageBySandboxId(
            io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId, Long beforeId, int limit) {
            throw new AssertionError("Unused test capability: SandboxOperationRepository.findPageBySandboxId");
        }







        private final Map<Long, SandboxOperation> rows = new LinkedHashMap<>();

        @Override
        public Optional<SandboxOperation> findById(SandboxRuntimeScope scope, Long id) {
            return Optional.ofNullable(rows.get(key(scope, id)));
        }

        @Override
        public Optional<SandboxOperation> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
            return findById(scope, id);
        }

        @Override
        public Optional<String> findTypedRequestJson(SandboxRuntimeScope scope, Long id) {
            return Optional.empty();
        }

        @Override
        public List<SandboxOperation> findUnknown(int limit) {
            return List.of();
        }

        @Override
        public Optional<SandboxOperation> findByIdempotencyKey(
                SandboxRuntimeScope scope,
                Long instanceId,
                String idempotencyKey
        ) {
            return rows.values().stream()
                    .filter(row -> row.scope().equals(scope))
                    .filter(row -> row.sandboxId().equals(instanceId))
                    .filter(row -> row.idempotencyKey().equals(idempotencyKey))
                    .findFirst();
        }

        @Override
        public void insert(SandboxOperation aggregate, String requestJson) {
            rows.put(key(aggregate.scope(), aggregate.id()), aggregate);
        }

        @Override
        public boolean updateIfVersionMatches(SandboxOperation next, long expectedVersionNo) {
            return false;
        }

        @Override
        public boolean advanceProviderEffect(
                SandboxRuntimeScope scope,
                Long operationId,
                long expectedEffectVersion,
                io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase expectedPhase,
                io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase nextPhase,
                String providerReferenceDigest,
                Instant now
        ) {
            SandboxOperation operation = rows.get(key(scope, operationId));
            return operation != null && operation.advanceProviderEffect(
                    expectedEffectVersion,
                    expectedPhase,
                    nextPhase,
                    providerReferenceDigest,
                    now
            );
        }
    }

    private static SandboxInstance instance(SandboxRuntimeScope scope, Long id) {
        return SandboxInstance.reconstitute(
                id,
                scope,
                "FILE_TRANSFER",
                "request-1",
                "file-parse-python",
                2,
                DIGEST,
                "file-parse-small",
                3,
                DIGEST,
                "cloud-function",
                "v1",
                DIGEST,
                "{}",
                "application/json",
                "binding-cipher",
                DIGEST,
                NOW,
                "scope-tag",
                "provider-sandbox",
                DIGEST,
                null,
                null,
                null,
                0L,
                SandboxInstanceStatus.RUNNING,
                1L,
                1L,
                NOW.plusSeconds(3600),
                NOW,
                NOW);
    }

    private static SandboxOperation operation(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            SandboxOperationType type,
            String idempotencyKey
    ) {
        return SandboxOperation.reconstitute(
                id,
                scope,
                sandboxId,
                type,
                DIGEST,
                idempotencyKey,
                SandboxOperationStatus.SUCCEEDED,
                null,
                1L,
                1L,
                NOW,
                NOW);
    }

    private static SandboxOperationView operationView(SandboxOperation operation) {
        return new SandboxOperationView(
                operation.id(),
                operation.sandboxId(),
                operation.operationType(),
                operation.status(),
                operation.idempotencyKey(),
                operation.canonicalRequestDigest(),
                Optional.ofNullable(operation.error()),
                operation.createdAt(),
                operation.updatedAt());
    }

    private static SandboxOperationResultView result(
            SandboxOperation operation,
            String kind,
            Map<String, Object> payload
    ) {
        return new SandboxOperationResultView(
                operation.id(),
                operation.scope(),
                operation.sandboxId(),
                Optional.empty(),
                operation.operationType(),
                kind,
                payload,
                DIGEST,
                NOW);
    }

    private static long key(SandboxRuntimeScope scope, Long id) {
        return scope.tenantId() * 1_000_000_000L + scope.sourceAppId() * 1_000_000L + id;
    }

    private static String digest(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
