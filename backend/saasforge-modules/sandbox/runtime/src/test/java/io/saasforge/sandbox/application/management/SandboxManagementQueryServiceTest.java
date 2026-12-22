package io.saasforge.sandbox.application.management;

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
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxException;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.runtime.SandboxProcessStatus;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxEventRepository;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxManagementQueryServiceTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);
    private static final SandboxRuntimeScope OTHER_APP = new SandboxRuntimeScope(10L, 3L);
    private static final SandboxRuntimeScope OTHER_TENANT = new SandboxRuntimeScope(11L, 2L);
    private static final SandboxActorRef ACTOR = SandboxActorRef.sysUser(99L);
    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final String DIGEST = "sha256:" + "a".repeat(64);

    private final InMemoryInstanceRepository instances = new InMemoryInstanceRepository();
    private final InMemoryProcessRepository processes = new InMemoryProcessRepository();
    private final InMemoryEventRepository events = new InMemoryEventRepository();
    private final InMemoryOperationRepository operations = new InMemoryOperationRepository();
    private final CapturingGateway gateway = new CapturingGateway();
    private final SandboxManagementQueryService service =
            new SandboxManagementQueryService(instances, processes, events, operations, gateway);

    @Test
    void pagesOperationsWithTheirOwnVersionsAndNeverOtherAppOrTenantRows() {
        instances.insert(instance(SCOPE, 101L, SandboxInstanceStatus.RUNNING, "e2b", "SYS_USER", "99", NOW, 1L));
        operations.insert(operation(SCOPE, 301L, 101L, SandboxOperationType.PROCESS_WAIT, 7L), "{}");
        operations.insert(operation(SCOPE, 302L, 101L, SandboxOperationType.FILE_READ, 11L), "{}");
        operations.insert(operation(OTHER_APP, 303L, 101L, SandboxOperationType.FILE_READ, 12L), "{}");
        operations.insert(operation(OTHER_TENANT, 304L, 101L, SandboxOperationType.FILE_READ, 13L), "{}");
        var first = service.operations(SCOPE, 101L, null, 1);
        assertThat(first.items()).extracting(SandboxOperationView::operationId).containsExactly(302L);
        assertThat(first.items().getFirst().versionNo()).isEqualTo(11L);
        assertThat(first.nextCursor()).isEqualTo("302");
        var second = service.operations(SCOPE, 101L, first.nextCursor(), 1);
        assertThat(second.items()).extracting(SandboxOperationView::operationId).containsExactly(301L);
        assertThat(second.nextCursor()).isNull();
        assertThatThrownBy(() -> service.operations(SCOPE, 101L, "oops", 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void listsInstancesWithScopePredicatesAndStableCursor() {
        instances.insert(instance(SCOPE, 101L, SandboxInstanceStatus.RUNNING, "e2b", "SYS_USER", "99",
                NOW.minusSeconds(30), 1L));
        instances.insert(instance(SCOPE, 102L, SandboxInstanceStatus.RUNNING, "e2b", "SYS_USER", "99",
                NOW.minusSeconds(10), 1L));
        instances.insert(instance(SCOPE, 103L, SandboxInstanceStatus.RUNNING, "cloud-function", "SYS_USER", "99",
                NOW.minusSeconds(5), 1L));
        instances.insert(instance(SCOPE, 104L, SandboxInstanceStatus.TERMINATED, "e2b", "SYS_USER", "99",
                NOW.minusSeconds(1), 1L));
        instances.insert(instance(OTHER_APP, 102L, SandboxInstanceStatus.RUNNING, "e2b", "SYS_USER", "99",
                NOW.minusSeconds(1), 1L));
        instances.insert(instance(OTHER_TENANT, 105L, SandboxInstanceStatus.RUNNING, "e2b", "SYS_USER", "99",
                NOW.minusSeconds(1), 1L));

        SandboxManagementQuery query = new SandboxManagementQuery(
                SCOPE,
                SandboxInstanceStatus.RUNNING,
                "e2b",
                "SYS_USER",
                "99",
                null,
                null,
                1);
        SandboxManagementPage<SandboxManagementView> firstPage = service.list(query);

        assertThat(firstPage.items()).extracting(SandboxManagementView::sandboxId).containsExactly(102L);
        assertThat(firstPage.items().getFirst().providerCode()).isEqualTo("e2b");
        assertThat(firstPage.items().getFirst().templateCode()).isEqualTo("node-java");
        assertThat(firstPage.nextCursor()).isEqualTo("2026-08-25T09:59:50Z:102");

        SandboxManagementPage<SandboxManagementView> secondPage =
                service.list(query.withCursor(firstPage.nextCursor()));

        assertThat(secondPage.items()).extracting(SandboxManagementView::sandboxId).containsExactly(101L);
        assertThat(secondPage.nextCursor()).isNull();
    }

    @Test
    void readsDetailProcessesAndEventsOnlyInsideRuntimeScope() {
        SandboxInstance instance = instance(
                SCOPE, 101L, SandboxInstanceStatus.RUNNING, "e2b", "SYS_USER", "99", NOW, 1L);
        instance.recordProviderSessionExpiresAt(NOW.plusSeconds(1800), instance.fencingToken(), NOW);
        instances.insert(instance);
        instances.insert(instance(OTHER_APP, 101L, SandboxInstanceStatus.RUNNING, "e2b", "SYS_USER", "99", NOW, 1L));
        processes.insert(process(SCOPE, 201L, 101L, 301L, SandboxProcessStatus.RUNNING));
        processes.insert(process(OTHER_APP, 202L, 101L, 302L, SandboxProcessStatus.RUNNING));
        events.insert(event(SCOPE, 101L, 301L, 1L, SandboxOperationType.SANDBOX_INSPECT,
                "{\"status\":\"RUNNING\"}"));
        events.insert(event(SCOPE, 101L, 302L, 2L, SandboxOperationType.PROCESS_START,
                "{\"processId\":\"201\"}"));
        events.insert(event(OTHER_APP, 101L, 303L, 1L, SandboxOperationType.SANDBOX_INSPECT,
                "{\"status\":\"RUNNING\"}"));

        SandboxManagementView detail = service.get(SCOPE, 101L);
        SandboxManagementPage<SandboxManagementView.Process> processPage = service.processes(SCOPE, 101L, 10);
        SandboxManagementPage<SandboxManagementView.Event> eventPage = service.events(SCOPE, 101L, 1L, 10);

        assertThat(detail.sandboxId()).isEqualTo(101L);
        assertThat(detail.providerSessionExpiresAt()).isEqualTo(NOW.plusSeconds(1800));
        assertThat(processPage.items()).extracting(SandboxManagementView.Process::processId).containsExactly(201L);
        assertThat(eventPage.items()).extracting(SandboxManagementView.Event::sequence).containsExactly(2L);
        assertThat(eventPage.items().getFirst().payloadJson()).isEqualTo("{\"processId\":\"201\"}");
        assertThat(service.events(SCOPE, 101L, 0L, 1).nextCursor()).isEqualTo("1");

        assertThatThrownBy(() -> service.get(OTHER_TENANT, 101L))
                .isInstanceOf(SandboxException.class)
                .hasMessageContaining("Sandbox instance was not found");
    }

    @Test
    void terminateAndReconcileCompareExpectedVersionsBeforeCallingGateway() {
        SandboxInstance instance = instance(SCOPE, 101L, SandboxInstanceStatus.RUNNING, "e2b", "SYS_USER", "99", NOW, 3L);
        SandboxOperation operation = operation(SCOPE, 301L, 101L, SandboxOperationType.PROCESS_WAIT, 7L);
        instances.insert(instance);
        operations.insert(operation, "{}");
        gateway.terminateView = new SandboxInstanceView(
                101L,
                SCOPE,
                SandboxInstanceStatus.TERMINATING,
                "SYS_USER",
                "99",
                "node-java",
                1,
                "default-runtime",
                1,
                "e2b",
                "v1",
                Optional.empty(),
                Optional.of(NOW.plusSeconds(3600)),
                NOW,
                NOW.plusSeconds(1));
        gateway.reconcileView = view(operation);
        gateway.onTerminate = () -> {
            instance.transitionTo(SandboxInstanceStatus.TERMINATING, NOW.plusSeconds(1), instance.fencingToken());
            instance.assignVersionNo(4L);
        };

        SandboxManagementView terminating = service.terminate(SCOPE, ACTOR, 101L, 3L, "EXPIRED", "terminate-101");
        SandboxOperationView reconciled = service.reconcile(SCOPE, ACTOR, 101L, 301L, 7L);

        assertThat(terminating.status()).isEqualTo(SandboxInstanceStatus.TERMINATING);
        assertThat(terminating.versionNo()).isEqualTo(4L);
        assertThat(gateway.terminateScope).isEqualTo(SCOPE);
        assertThat(gateway.terminateReason).isEqualTo("EXPIRED");
        assertThat(gateway.terminateIdempotencyKey).isEqualTo("terminate-101");
        assertThat(reconciled.operationId()).isEqualTo(301L);
        assertThat(gateway.reconcileScope).isEqualTo(SCOPE);

        assertThatThrownBy(() -> service.terminate(SCOPE, ACTOR, 101L, 99L, "EXPIRED", "terminate-stale"))
                .isInstanceOf(SandboxException.class)
                .hasMessageContaining("Sandbox instance version changed");
        assertThat(gateway.terminateCalls).isEqualTo(1);

        assertThatThrownBy(() -> service.reconcile(SCOPE, ACTOR, 101L, 301L, 99L))
                .isInstanceOf(SandboxException.class)
                .hasMessageContaining("Sandbox operation version changed");
        assertThat(gateway.reconcileCalls).isEqualTo(1);
    }

    private static SandboxInstance instance(
            SandboxRuntimeScope scope,
            Long id,
            SandboxInstanceStatus status,
            String providerCode,
            String ownerType,
            String ownerRef,
            Instant createdAt,
            long versionNo) {
        return SandboxInstance.reconstitute(
                id,
                scope,
                ownerType,
                ownerRef,
                "node-java",
                1,
                DIGEST,
                "default-runtime",
                1,
                DIGEST,
                providerCode,
                "v1",
                DIGEST,
                "{\"safe\":\"route\"}",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                0L,
                status,
                1L,
                versionNo,
                createdAt.plusSeconds(3600),
                createdAt,
                createdAt);
    }

    private static SandboxProcess process(
            SandboxRuntimeScope scope,
            Long id,
            Long sandboxId,
            Long operationId,
            SandboxProcessStatus status) {
        return SandboxProcess.reconstitute(
                id,
                scope,
                sandboxId,
                operationId,
                DIGEST,
                null,
                status,
                null,
                NOW,
                NOW,
                1L);
    }

    private static SandboxOperation operation(
            SandboxRuntimeScope scope,
            Long id,
            Long sandboxId,
            SandboxOperationType type,
            long versionNo) {
        return SandboxOperation.reconstitute(
                id,
                scope,
                sandboxId,
                type,
                DIGEST,
                "idem-" + id,
                SandboxOperationStatus.ACCEPTED,
                null,
                1L,
                versionNo,
                NOW,
                NOW);
    }

    private static SandboxEventRepository.SandboxEventRecord event(
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            long sequence,
            SandboxOperationType type,
            String payloadJson) {
        return new SandboxEventRepository.SandboxEventRecord(
                4000L + sequence,
                scope,
                sandboxId,
                sequence,
                "provider-event-" + sequence,
                DIGEST,
                operationId,
                type,
                DIGEST,
                DIGEST,
                1L,
                payloadJson,
                NOW.plusSeconds(sequence));
    }

    private static SandboxOperationView view(SandboxOperation operation) {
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
                int limit) {
            return rows.values().stream()
                    .filter(row -> row.scope().equals(scope))
                    .filter(row -> status == null || row.status() == status)
                    .filter(row -> providerCode == null || row.providerCode().equals(providerCode))
                    .filter(row -> ownerType == null || row.ownerType().equals(ownerType))
                    .filter(row -> ownerRef == null || row.ownerRef().equals(ownerRef))
                    .filter(row -> beforeCursor(row, createdBefore, idBefore))
                    .sorted(Comparator.comparing(SandboxInstance::createdAt).reversed()
                            .thenComparing(Comparator.comparing(SandboxInstance::id).reversed()))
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

    private static final class InMemoryProcessRepository implements SandboxProcessRepository {
        @Override
        public java.util.List<io.saasforge.sandbox.core.runtime.SandboxProcess> findPageBySandboxId(
            io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId, Long beforeId, int limit) {
            throw new AssertionError("Unused test capability: SandboxProcessRepository.findPageBySandboxId");
        }



        private final Map<Long, SandboxProcess> rows = new LinkedHashMap<>();

        @Override
        public Optional<SandboxProcess> findById(SandboxRuntimeScope scope, Long id) {
            return Optional.ofNullable(rows.get(key(scope, id)));
        }

        @Override
        public Optional<SandboxProcess> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
            return findById(scope, id);
        }

        @Override
        public List<SandboxProcess> findBySandboxId(SandboxRuntimeScope scope, Long sandboxId, int limit) {
            return rows.values().stream()
                    .filter(row -> row.scope().equals(scope))
                    .filter(row -> row.sandboxId().equals(sandboxId))
                    .sorted(Comparator.comparing(SandboxProcess::createdAt).thenComparing(SandboxProcess::id))
                    .limit(limit)
                    .toList();
        }

        @Override
        public void insert(SandboxProcess aggregate) {
            rows.put(key(aggregate.scope(), aggregate.id()), aggregate);
        }

        @Override
        public boolean updateIfVersionMatches(SandboxProcess next, long expectedVersionNo) {
            return false;
        }
    }

    private static final class InMemoryEventRepository implements SandboxEventRepository {
        private final List<SandboxEventRecord> rows = new ArrayList<>();

        @Override
        public void insert(SandboxEventRecord event) {
            rows.add(event);
        }

        @Override
        public Optional<SandboxEventRecord> findBySequence(SandboxRuntimeScope scope, Long sandboxId, long sequence) {
            return rows.stream()
                    .filter(row -> row.scope().equals(scope))
                    .filter(row -> row.sandboxId().equals(sandboxId))
                    .filter(row -> row.sequence() == sequence)
                    .findFirst();
        }

        @Override
        public List<SandboxEventRecord> findBySandboxIdAfterSequence(
                SandboxRuntimeScope scope,
                Long sandboxId,
                long afterSequence,
                int limit) {
            return rows.stream()
                    .filter(row -> row.scope().equals(scope))
                    .filter(row -> row.sandboxId().equals(sandboxId))
                    .filter(row -> row.sequence() > afterSequence)
                    .sorted(Comparator.comparing(SandboxEventRecord::sequence))
                    .limit(limit)
                    .toList();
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





        private final Map<Long, SandboxOperation> rows = new LinkedHashMap<>();

        @Override
        public List<SandboxOperation> findPageBySandboxId(SandboxRuntimeScope scope, Long sandboxId, Long beforeId, int limit) {
            return rows.values().stream().filter(row -> row.scope().equals(scope) && row.sandboxId().equals(sandboxId))
                    .filter(row -> beforeId == null || row.id() < beforeId)
                    .sorted(java.util.Comparator.comparing(SandboxOperation::id).reversed()).limit(limit).toList();
        }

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
        public Optional<SandboxOperation> findByIdempotencyKey(SandboxRuntimeScope scope, Long instanceId, String key) {
            return Optional.empty();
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

    private static final class CapturingGateway implements SandboxGateway {
        private Runnable onTerminate = () -> { };
        private SandboxInstanceView terminateView;
        private SandboxOperationView reconcileView;
        private SandboxRuntimeScope terminateScope;
        private SandboxRuntimeScope reconcileScope;
        private String terminateReason;
        private String terminateIdempotencyKey;
        private int terminateCalls;
        private int reconcileCalls;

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
        public SandboxOperationView operate(SandboxOperationCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxOperationResultView operationResult(QuerySandboxOperationResultCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView requestTerminate(RequestSandboxTerminateCommand command) {
            onTerminate.run();
            terminateCalls++;
            terminateScope = command.scope();
            terminateReason = command.reason();
            terminateIdempotencyKey = command.idempotencyKey();
            return terminateView;
        }

        @Override
        public SandboxOperationView reconcile(ReconcileSandboxOperationCommand command) {
            reconcileCalls++;
            reconcileScope = command.scope();
            return reconcileView;
        }
    }

    private static boolean beforeCursor(SandboxInstance row, Instant createdBefore, Long idBefore) {
        if (createdBefore == null || idBefore == null) {
            return true;
        }
        return row.createdAt().isBefore(createdBefore)
                || (row.createdAt().equals(createdBefore) && row.id() < idBefore);
    }

    private static long key(SandboxRuntimeScope scope, Long id) {
        return scope.tenantId() * 1_000_000_000L + scope.sourceAppId() * 1_000_000L + id;
    }

    @SuppressWarnings("unused")
    private static SandboxError permanentError() {
        return new SandboxError("SANDBOX_TEST", SandboxErrorCategory.PERMANENT, "test", false);
    }
}
