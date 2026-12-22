package io.saasforge.sandbox.adapter.asynctask;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.sandbox.application.SandboxOperationAcceptanceService;
import io.saasforge.sandbox.application.SandboxProviderOperationCompletion;
import io.saasforge.sandbox.application.SandboxProviderBindingPreparationService;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxInlineInputAdmission;
import io.saasforge.sandbox.port.SandboxInlineInputOrigin;
import io.saasforge.sandbox.port.SandboxNativeDispatchGuard;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxProtectedProviderBinding;
import io.saasforge.sandbox.port.SandboxProtectedProviderSession;
import io.saasforge.sandbox.port.SandboxProviderBindingProtector;
import io.saasforge.sandbox.port.SandboxProviderSessionProtector;
import io.saasforge.sandbox.provider.SandboxLifecycleProvider;
import io.saasforge.sandbox.provider.SandboxFilesystemProvider;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderConformanceDeclaration;
import io.saasforge.sandbox.provider.SandboxProviderEffectRecorder;
import io.saasforge.sandbox.provider.SandboxProviderOperationIdentity;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxInspectProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxKillProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SandboxOperationAsyncJobHandlerTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);
    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");

    @Test
    void workerRestoresRealStoredBindingUsingItsRouteDigest() {
        Fixture fixture = new Fixture();
        var realStorage = io.saasforge.sandbox.adapter.crypto.TestSandboxProtectorFactory.bindings();
        byte[] payload = "{\"endpoint\":\"https://sandbox.example\"}".getBytes(StandardCharsets.UTF_8);
        String bindingDigest = io.saasforge.sandbox.provider.SandboxContentDigests.sha256(payload);
        var prepared = new SandboxPreparedProviderBinding("fake-sandbox", "v1", "application/json",
                payload, bindingDigest, "scope-tag-1", java.util.Set.of());
        var stored = realStorage.protect(SCOPE, 7001L, digest('c'), prepared);
        var persisted = SandboxInstance.reconstitute(
                7001L, SCOPE, "ORDER", "order-1001", "node-java", 1, digest('a'),
                "default-runtime", 1, digest('b'), "fake-sandbox", "v1", digest('c'),
                "{\"safe\":\"route\"}", "application/json", stored.payload(), bindingDigest, NOW,
                "scope-tag-1", "provider-sandbox-1", digest('e'), null, null, null, 0L,
                SandboxInstanceStatus.RUNNING, 1L, NOW.plusSeconds(3600), NOW, NOW);
        when(fixture.instances.findById(SCOPE, 7001L)).thenReturn(Optional.of(persisted));
        when(fixture.instances.findByIdForUpdate(SCOPE, 7001L)).thenReturn(Optional.of(persisted));
        doAnswer(invocation -> {
            realStorage.use(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2),
                    invocation.getArgument(3), invocation.getArgument(4));
            return null;
        }).when(fixture.bindingProtector).use(any(), any(), any(), any(SandboxProtectedProviderBinding.class), any());

        assertThat(fixture.handler.handle(job(Map.of("operationId", "9001"))).succeeded()).isTrue();
        verify(fixture.lifecycle).inspect(any(), any(SandboxInspectProviderRequest.class));
    }

    @Test
    void deliveryFailurePersistsUnknownWithoutLosingTheRecordedProviderEffect() {
        Fixture fixture = new Fixture();
        SandboxOperation operation = operation();
        when(fixture.operations.findByIdForUpdate(SCOPE, 9001L)).thenReturn(Optional.of(operation));
        doAnswer(invocation -> {
            operation.advanceProviderEffect(0,
                    io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.NOT_STARTED,
                    io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.DATA_PLANE_PENDING, digest('d'), NOW);
            operation.advanceProviderEffect(1,
                    io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.DATA_PLANE_PENDING,
                    io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED, digest('e'), NOW);
            throw new IllegalStateException("local acceptance unavailable");
        }).when(fixture.acceptance).accept(any(SandboxProviderOperationCompletion.class));

        assertThat(fixture.handler.handle(job(Map.of("operationId", "9001"))).succeeded()).isFalse();
        assertThat(operation.status()).isEqualTo(SandboxOperationStatus.UNKNOWN);
        assertThat(operation.providerEffect().phase()).isEqualTo(
                io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED);
        assertThat(operation.providerEffect().providerReferenceDigest()).isEqualTo(digest('e'));
        assertThat(operation.idempotencyKey()).isEqualTo("inspect-9001");
    }

    @Test
    void failedUnknownPersistenceStillFailsTheJob() {
        Fixture fixture = new Fixture();
        when(fixture.acceptance.accept(any(SandboxProviderOperationCompletion.class)))
                .thenThrow(new IllegalStateException("acceptance unavailable"));
        when(fixture.operations.updateIfVersionMatches(any(), anyLong())).thenReturn(true, false);

        assertThat(fixture.handler.handle(job(Map.of("operationId", "9001"))).succeeded()).isFalse();
        verify(fixture.operations, org.mockito.Mockito.times(2)).updateIfVersionMatches(any(), anyLong());
    }

    @Test
    void deliveryFailureCannotOverwriteAnAlreadyCommittedCompletionOrNewerFence() {
        for (boolean completed : new boolean[]{true, false}) {
            Fixture fixture = new Fixture();
            SandboxOperation operation = operation();
            when(fixture.operations.findByIdForUpdate(SCOPE, 9001L)).thenReturn(Optional.of(operation));
            doAnswer(invocation -> {
                if (completed) {
                    operation.complete(NOW, operation.fencingToken());
                } else {
                    when(fixture.instances.findByIdForUpdate(SCOPE, 7001L))
                            .thenReturn(Optional.of(instanceWithProviderSession(1, 3)));
                }
                throw new io.saasforge.sandbox.core.runtime.SandboxLeaseLostException("stale completion");
            }).when(fixture.acceptance).accept(any(SandboxProviderOperationCompletion.class));

            assertThat(fixture.handler.handle(job(Map.of("operationId", "9001"))).succeeded()).isFalse();
            assertThat(operation.status()).isEqualTo(completed
                    ? SandboxOperationStatus.SUCCEEDED : SandboxOperationStatus.IN_FLIGHT);
        }
    }

    @Test
    void restoreReconciliationRemainsUnknownUnlessExactCompletionEvidenceExists() {
        for (int evidence = 0; evidence < 4; evidence++) {
            Fixture fixture = new Fixture();
            var operation = SandboxOperation.pending(9001L, SCOPE, 7001L, SandboxOperationType.SNAPSHOT_RESTORE,
                    digest('f'), "restore", NOW);
            when(fixture.operations.findByIdForUpdate(SCOPE, 9001L)).thenReturn(Optional.of(operation));
            var request = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRestoreRequest(
                    new SandboxProviderInstanceReference("provider-sandbox-1"),
                    new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderSnapshotReference("snapshot-1"), false);
            when(fixture.operations.findTypedRequestJson(SCOPE, 9001L)).thenReturn(Optional.of(
                    fixture.requestCodec.encode(SandboxOperationType.SNAPSHOT_RESTORE, request)));
            var attempt = new io.saasforge.sandbox.provider.SandboxProviderResourceAttempt(
                    io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind.SNAPSHOT_REPLACEMENT,
                    9001L, SandboxOperationType.SNAPSHOT_RESTORE, digest('f'));
            when(fixture.lifecycle.list(any(), any())).thenReturn(evidence == 0 ? java.util.List.of() : java.util.List.of(
                    new SandboxProviderInstanceView(7001L, new SandboxProviderInstanceReference("provider-sandbox-1"),
                            "scope-tag-1", SandboxInstanceStatus.RUNNING, evidence == 2 ? Optional.of(attempt) : Optional.empty())));
            if (evidence == 3) {
                when(fixture.lifecycle.reconcileControl(any(), eq(request), eq(NOW))).thenReturn(Optional.of(
                        new SandboxProviderOperationResult.Completed(new SandboxProviderInstanceView(7001L,
                                request.instance(), "scope-tag-1", SandboxInstanceStatus.RUNNING),
                                new SandboxProviderReceipt("original-runtime-restore-receipt", NOW.minusSeconds(5)),
                                new SandboxProviderSessionUpdate.Unchanged())));
            }
            assertThat(fixture.handler.handle(job(Map.of("operationId", "9001", "reconcile", true))).succeeded()).isTrue();
            var completion = ArgumentCaptor.forClass(io.saasforge.sandbox.application.SandboxProviderOperationCompletion.class);
            verify(fixture.acceptance).accept(completion.capture());
            assertThat(completion.getValue().result()).isInstanceOf(evidence >= 2
                    ? SandboxProviderOperationResult.Completed.class : SandboxProviderOperationResult.AcceptanceUnknown.class);
            if (evidence == 3) {
                assertThat(((SandboxProviderOperationResult.Completed) completion.getValue().result()).receipt().receiptId())
                        .isEqualTo("original-runtime-restore-receipt");
                verify(fixture.lifecycle, org.mockito.Mockito.never()).list(any(), any());
            }
        }
    }

    @Test
    void queuedReconciliationLooksUpExistingCreationInsteadOfRepeatingCreate() {
        Fixture fixture = new Fixture();
        SandboxOperation operation = SandboxOperation.pending(9001L, SCOPE, 7001L,
                SandboxOperationType.SANDBOX_CREATE, digest('f'), "create-9001", NOW);
        when(fixture.operations.findByIdForUpdate(SCOPE, 9001L)).thenReturn(Optional.of(operation));
        var request = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest(
                7001L, digest('a'), digest('b'), Duration.ofMinutes(10));
        when(fixture.operations.findTypedRequestJson(SCOPE, 9001L)).thenReturn(Optional.of(
                fixture.requestCodec.encode(SandboxOperationType.SANDBOX_CREATE, request)));
        when(fixture.lifecycle.reconcileCreate(any(), any())).thenReturn(new SandboxProviderOperationResult.Completed(
                new SandboxProviderInstanceView(7001L, new SandboxProviderInstanceReference("provider-sandbox-1"),
                        "scope-tag-1", SandboxInstanceStatus.RUNNING),
                new SandboxProviderReceipt("original-create-receipt", NOW),
                new SandboxProviderSessionUpdate.Replace(new SandboxProviderSessionMaterial(
                        "application/json", "{}".getBytes(StandardCharsets.UTF_8), digest('e'), java.util.Set.of()))));

        assertThat(fixture.handler.handle(job(Map.of("operationId", "9001", "reconcile", true))).succeeded()).isTrue();
        var completion = ArgumentCaptor.forClass(io.saasforge.sandbox.application.SandboxProviderOperationCompletion.class);
        verify(fixture.acceptance).accept(completion.capture());
        assertThat(completion.getValue().result()).isInstanceOfSatisfying(
                SandboxProviderOperationResult.Completed.class,
                result -> assertThat(result.sessionUpdate()).isInstanceOf(SandboxProviderSessionUpdate.Replace.class));
        var recoveryContext = ArgumentCaptor.forClass(SandboxProviderRequestContext.class);
        verify(fixture.lifecycle).reconcileCreate(recoveryContext.capture(), eq(request));
        assertThat(recoveryContext.getValue().operationIdentity().operationType()).isEqualTo(SandboxOperationType.SANDBOX_CREATE);
        assertThat(recoveryContext.getValue().operationIdentity().idempotencyKey()).isEqualTo("create-9001");
        assertThat(recoveryContext.getValue().operationIdentity().canonicalRequestDigest()).isEqualTo(digest('f'));
        verify(fixture.lifecycle, org.mockito.Mockito.never()).list(any(), any());
        verify(fixture.lifecycle, org.mockito.Mockito.never()).create(any(), any());
        assertThat(operation.status()).isEqualTo(SandboxOperationStatus.IN_FLIGHT);
    }

    @Test
    void originalFailedJobDoesNotRedeliverUnknownProviderEffects() {
        Fixture fixture = new Fixture();
        SandboxOperation operation = operation();
        operation.markInFlight(NOW, operation.fencingToken());
        operation.markUnknown(NOW, operation.fencingToken(), new io.saasforge.sandbox.core.runtime.SandboxError(
                "SANDBOX_UNKNOWN", io.saasforge.sandbox.core.runtime.SandboxErrorCategory.ACCEPTANCE_UNKNOWN, "unknown", false));
        when(fixture.operations.findByIdForUpdate(SCOPE, 9001L)).thenReturn(Optional.of(operation));

        assertThat(fixture.handler.handle(job(Map.of("operationId", "9001"))).succeeded()).isTrue();
        verifyNoInteractions(fixture.lifecycle, fixture.acceptance);
        assertThat(operation.status()).isEqualTo(SandboxOperationStatus.UNKNOWN);
    }

    @Test
    void createRecoveryCannotCompleteWithoutUsableSessionMaterial() {
        Fixture fixture = new Fixture();
        var operation = SandboxOperation.pending(9001L, SCOPE, 7001L,
                SandboxOperationType.SANDBOX_CREATE, digest('f'), "create-9001", NOW);
        when(fixture.operations.findByIdForUpdate(SCOPE, 9001L)).thenReturn(Optional.of(operation));
        var request = new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest(
                7001L, digest('a'), digest('b'), Duration.ofMinutes(10));
        when(fixture.operations.findTypedRequestJson(SCOPE, 9001L)).thenReturn(Optional.of(
                fixture.requestCodec.encode(SandboxOperationType.SANDBOX_CREATE, request)));
        when(fixture.lifecycle.reconcileCreate(any(), any())).thenReturn(new SandboxProviderOperationResult.Completed(
                new SandboxProviderInstanceView(7001L, new SandboxProviderInstanceReference("provider-sandbox-1"),
                        "scope-tag-1", SandboxInstanceStatus.RUNNING),
                new SandboxProviderReceipt("receipt", NOW), new SandboxProviderSessionUpdate.Unchanged()));

        assertThat(fixture.handler.handle(job(Map.of("operationId", "9001", "reconcile", true))).succeeded()).isTrue();
        var completion = ArgumentCaptor.forClass(SandboxProviderOperationCompletion.class);
        verify(fixture.acceptance).accept(completion.capture());
        assertThat(completion.getValue().result()).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
    }

    @Test
    void defaultCreateRecoveryCannotFallBackToCreateOrList() {
        SandboxLifecycleProvider provider = mock(SandboxLifecycleProvider.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        assertThat(provider.reconcileCreate(null, null)).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        verify(provider, org.mockito.Mockito.never()).create(any(), any());
        verify(provider, org.mockito.Mockito.never()).list(any(), any());
    }

    @Test
    void handlerReloadsScopeFromJobAndRejectsPayloadScopeOverride() {
        Fixture fixture = new Fixture();
        AsyncJob job = job(Map.of("operationId", "9001"));

        AsyncJobResult result = fixture.handler.handle(job);

        assertThat(result.succeeded()).isTrue();
        verify(fixture.operations).findByIdForUpdate(SCOPE, 9001L);
        verify(fixture.lifecycle).inspect(any(), any(SandboxInspectProviderRequest.class));
    }

    @Test
    void handlerRejectsMismatchedBusinessReferenceBeforeRepositoryOrProviderAccess() {
        for (var reference : java.util.List.of(java.util.Map.entry("other", "9001"), java.util.Map.entry("sandbox_operation", "9002"))) {
            Fixture fixture = new Fixture();
            var result = fixture.handler.handle(job(Map.of("operationId", "9001"), reference.getKey(), reference.getValue()));
            assertThat(result.succeeded()).isFalse();
            assertThat(result.retryable()).isFalse();
            assertThat(result.errorMessage()).isEqualTo("SANDBOX_JOB_BIZ_SCOPE_MISMATCH");
            verifyNoInteractions(fixture.operations, fixture.lifecycle);
        }
    }

    @Test
    void handlerRejectsUnexpectedPayloadKeysBeforeRepositoryAccess() {
        Fixture fixture = new Fixture();

        var response = new java.util.concurrent.atomic.AtomicReference<AsyncJobResult>();
        org.assertj.core.api.Assertions.assertThatCode(() -> response.set(fixture.handler.handle(
                job(Map.of("operationId", "9001", "sourceAppId", "999"))))).doesNotThrowAnyException();
        var rejected = response.get();
        assertThat(rejected.succeeded()).isFalse();
        assertThat(rejected.retryable()).isFalse();
        assertThat(rejected.errorMessage()).isEqualTo("SANDBOX_JOB_PAYLOAD_INVALID");

        verifyNoInteractions(fixture.operations);
    }

    @Test
    void renewDeliveryCanExecuteTheRotationItOwns() {
        Fixture fixture = new Fixture();
        SandboxInstance instance = instance();
        instance.beginSessionRotation(NOW.plusSeconds(1), instance.fencingToken());
        SandboxOperation operation = SandboxOperation.pending(
                9001L,
                SCOPE,
                7001L,
                SandboxOperationType.SANDBOX_RENEW,
                digest('f'),
                "renew-9001",
                NOW);
        SandboxRenewProviderRequest request = new SandboxRenewProviderRequest(
                new SandboxProviderInstanceReference("provider-sandbox-1"),
                NOW.plusSeconds(3600));
        when(fixture.operations.findByIdForUpdate(SCOPE, 9001L)).thenReturn(Optional.of(operation));
        when(fixture.operations.findTypedRequestJson(SCOPE, 9001L)).thenReturn(Optional.of(
                fixture.requestCodec.encode(SandboxOperationType.SANDBOX_RENEW, request)));
        when(fixture.instances.findById(SCOPE, 7001L)).thenReturn(Optional.of(instance));
        when(fixture.lifecycle.renew(any(), any())).thenReturn(new SandboxProviderOperationResult.Accepted(
                new SandboxProviderReceipt("renew-receipt", NOW),
                new SandboxProviderSessionUpdate.Unchanged()));

        assertThat(fixture.handler.handle(job(Map.of("operationId", "9001"))).succeeded()).isTrue();

        verify(fixture.lifecycle).renew(any(), eq(request));
    }

    @Test
    void providerDispatchIsNotWrappedByHandlerTransaction() throws Exception {
        assertThat(SandboxOperationAsyncJobHandler.class.getMethod(
                "handle",
                AsyncJob.class
        ).getAnnotation(Transactional.class))
                .isNull();
        assertThat(SandboxOperationDeliveryCoordinator.class.getMethod(
                "begin",
                SandboxRuntimeScope.class,
                Long.class
        ).getAnnotation(Transactional.class))
                .isNotNull();
    }

    @Test
    void decryptsProviderSessionWithPersistedSessionFenceWhileSendingCurrentFenceToProvider() {
        Fixture fixture = new Fixture();
        SandboxInstance instance = instanceWithProviderSession(1L, 3L);
        SandboxOperation operation = killOperation();
        SandboxKillProviderRequest request = new SandboxKillProviderRequest(
                new SandboxProviderInstanceReference("provider-sandbox-1"));
        when(fixture.operations.findByIdForUpdate(SCOPE, 9001L)).thenReturn(Optional.of(operation));
        when(fixture.operations.findTypedRequestJson(SCOPE, 9001L))
                .thenReturn(Optional.of(fixture.requestCodec.encode(SandboxOperationType.SANDBOX_KILL, request)));
        when(fixture.instances.findById(SCOPE, 7001L)).thenReturn(Optional.of(instance));
        doAnswer(invocation -> {
            long expectedFence = invocation.getArgument(3);
            SandboxProtectedProviderSession protectedSession = invocation.getArgument(4);
            Consumer<SandboxProviderSessionMaterial> action = invocation.getArgument(5);
            assertThat(expectedFence).isEqualTo(1L);
            assertThat(protectedSession.fencingToken()).isEqualTo(1L);
            action.accept(new SandboxProviderSessionMaterial(
                    "application/json",
                    "{}".getBytes(StandardCharsets.UTF_8),
                    digest('e'), java.util.Set.of()));
            return null;
        }).when(fixture.sessionProtector).use(
                any(),
                any(),
                any(),
                anyLong(),
                any(SandboxProtectedProviderSession.class),
                any()
        );
        when(fixture.lifecycle.kill(any(SandboxProviderRequestContext.class), any(SandboxKillProviderRequest.class)))
                .thenReturn(new SandboxProviderOperationResult.Completed(
                        new SandboxProviderInstanceView(
                                7001L,
                                new SandboxProviderInstanceReference("provider-sandbox-1"),
                                "scope-tag-1",
                                SandboxInstanceStatus.TERMINATED
                        ),
                        new SandboxProviderReceipt("kill-receipt", NOW),
                        new SandboxProviderSessionUpdate.Clear()
                ));

        AsyncJobResult result = fixture.handler.handle(job(Map.of("operationId", "9001")));

        assertThat(result.succeeded()).isTrue();
        ArgumentCaptor<SandboxProviderRequestContext> context =
                ArgumentCaptor.forClass(SandboxProviderRequestContext.class);
        verify(fixture.sessionProtector).use(
                eq(SCOPE),
                eq(7001L),
                eq(digest('d')),
                eq(1L),
                any(SandboxProtectedProviderSession.class),
                any()
        );
        verify(fixture.lifecycle).kill(context.capture(), any(SandboxKillProviderRequest.class));
        assertThat(context.getValue().fencingToken()).isEqualTo(3L);
        assertThat(context.getValue().sessionMaterial()).isPresent();
    }

    private static AsyncJob job(Map<String, Object> payload) {
        return job(payload, "sandbox_operation", "9001");
    }

    private static AsyncJob job(Map<String, Object> payload, String bizType, String bizId) {
        return AsyncJob.create(
                10L,
                2L,
                5001L,
                SandboxOperationAsyncJobHandler.JOB_TYPE,
                bizType,
                bizId,
                payload,
                3,
                "sandbox-operation-9001",
                AsyncJobTriggerMode.SCHEDULED,
                0,
                Duration.ofMinutes(5),
                "trace-1",
                NOW
        );
    }

    private static SandboxInstance instance() {
        return SandboxInstance.reconstitute(
                7001L,
                SCOPE,
                "ORDER",
                "order-1001",
                "node-java",
                1,
                digest('a'),
                "default-runtime",
                1,
                digest('b'),
                "fake-sandbox",
                "v1",
                digest('c'),
                "{\"safe\":\"route\"}",
                "application/json",
                "binding-cipher",
                digest('d'),
                NOW,
                "scope-tag-1",
                "provider-sandbox-1",
                digest('e'),
                null,
                null,
                null,
                0L,
                SandboxInstanceStatus.RUNNING,
                1L,
                NOW.plusSeconds(3600),
                NOW,
                NOW
        );
    }

    private static SandboxInstance instanceWithProviderSession(long sessionFence, long currentFence) {
        return SandboxInstance.reconstitute(
                7001L,
                SCOPE,
                "ORDER",
                "order-1001",
                "node-java",
                1,
                digest('a'),
                "default-runtime",
                1,
                digest('b'),
                "fake-sandbox",
                "v1",
                digest('c'),
                "{\"safe\":\"route\"}",
                "application/json",
                "binding-cipher",
                digest('d'),
                NOW,
                "scope-tag-1",
                "provider-sandbox-1",
                digest('e'),
                "application/json",
                digest('e'),
                "session-cipher",
                2L,
                sessionFence,
                SandboxInstanceStatus.TERMINATING,
                currentFence,
                NOW.plusSeconds(3600),
                NOW,
                NOW
        );
    }

    @Test
    void lateInlineRevocationBeforeWireIsAcceptedAsTerminalRejection() {
        var admission = mock(SandboxInlineInputAdmission.class);
        when(admission.withinDispatch(eq(SCOPE), any(), any()))
                .thenReturn(Boolean.TRUE).thenThrow(SandboxInlineInputAdmission.denied());
        var fixture = new Fixture(null, admission);
        var operation = managedInlineWrite(fixture);
        doAnswer(call -> {
            var context = call.getArgument(0, SandboxProviderRequestContext.class);
            context.effectRecorder().advance(0, SandboxProviderEffectPhase.DATA_PLANE_PENDING, digest('d'));
            throw new AssertionError("wire was allowed after revocation");
        }).when(fixture.filesystem).write(any(), any());
        var completion = ArgumentCaptor.forClass(SandboxProviderOperationCompletion.class);

        assertThat(fixture.handler.handle(job(Map.of("operationId", "9001"))).succeeded()).isTrue();

        verify(fixture.acceptance).acceptManagedInlinePrewireDenial(completion.capture());
        assertThat(completion.getValue().result()).isInstanceOfSatisfying(SandboxProviderOperationResult.Rejected.class,
                rejected -> assertThat(rejected.error().code()).isEqualTo("SANDBOX_INLINE_INPUT_AUTHORITY_DENIED"));
        assertThat(operation.providerEffect().phase()).isEqualTo(SandboxProviderEffectPhase.NOT_STARTED);
    }

    @Test
    void confirmedManagedWriteUsesOnlyLocalProviderEvidenceOnReconciliation() {
        var admission = mock(SandboxInlineInputAdmission.class);
        when(admission.withinDispatch(eq(SCOPE), any(), any())).thenThrow(SandboxInlineInputAdmission.denied());
        var fixture = new Fixture(null, admission);
        var operation = managedInlineWrite(fixture);
        operation.advanceProviderEffect(0, SandboxProviderEffectPhase.NOT_STARTED, SandboxProviderEffectPhase.DATA_PLANE_PENDING, digest('d'), NOW);
        operation.advanceProviderEffect(1, SandboxProviderEffectPhase.DATA_PLANE_PENDING, SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED, digest('d'), NOW);
        var completion = ArgumentCaptor.forClass(SandboxProviderOperationCompletion.class);
        doAnswer(call -> {
            var identity = call.getArgument(0, SandboxProviderOperationIdentity.class);
            var request = call.getArgument(1, SandboxFileWriteRequest.class);
            var effect = call.getArgument(2, SandboxProviderEffectRecorder.class).current();
            assertThat(identity.operationId()).isEqualTo(operation.id());
            assertThat(identity.canonicalRequestDigest()).isEqualTo(operation.canonicalRequestDigest());
            assertThat(request.path().value()).isEqualTo("input.txt");
            assertThat(effect.phase()).isEqualTo(SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED);
            return Optional.of(new SandboxProviderOperationResult.Completed(new SandboxProviderResultPayload.Empty(),
                    new SandboxProviderReceipt("original", NOW), new SandboxProviderSessionUpdate.Unchanged()));
        }).when(fixture.filesystem).recoverConfirmedWrite(any(), any(), any());

        assertThat(fixture.handler.handle(job(Map.of("operationId", "9001", "reconcile", true))).succeeded()).isTrue();

        verify(fixture.acceptance).accept(completion.capture());
        assertThat(completion.getValue().result()).isInstanceOf(SandboxProviderOperationResult.Completed.class);
        verify(fixture.filesystem, never()).write(any(), any());
        verifyNoInteractions(admission, fixture.bindingProtector, fixture.sessionProtector);
    }

    @Test
    void providerWithoutLocalProofLeavesConfirmedTransportResponseUnknown() {
        var fixture = new Fixture();
        var operation = managedInlineWrite(fixture);
        operation.advanceProviderEffect(0, SandboxProviderEffectPhase.NOT_STARTED, SandboxProviderEffectPhase.DATA_PLANE_PENDING, digest('d'), NOW);
        operation.advanceProviderEffect(1, SandboxProviderEffectPhase.DATA_PLANE_PENDING, SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED, digest('d'), NOW);
        var completion = ArgumentCaptor.forClass(SandboxProviderOperationCompletion.class);

        assertThat(fixture.handler.handle(job(Map.of("operationId", "9001", "reconcile", true))).succeeded()).isTrue();

        verify(fixture.acceptance).accept(completion.capture());
        assertThat(completion.getValue().result()).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        verify(fixture.filesystem, never()).write(any(), any());
        verifyNoInteractions(fixture.bindingProtector, fixture.sessionProtector);
    }

    private static SandboxOperation managedInlineWrite(Fixture fixture) {
        byte[] bytes = "inline".getBytes(StandardCharsets.UTF_8);
        String digest = SandboxContentDigests.sha256(bytes);
        var request = new SandboxFileWriteRequest(new SandboxProviderInstanceReference("provider-sandbox-1"),
                new SandboxWorkspacePath("input.txt"), bytes, 0, digest, true, digest);
        String json = fixture.requestCodec.encode(SandboxOperationType.FILE_WRITE, request);
        var operation = SandboxOperation.pending(9001L, SCOPE, 7001L, SandboxOperationType.FILE_WRITE,
                SandboxContentDigests.sha256(json.getBytes(StandardCharsets.UTF_8)), "input", NOW);
        operation.recordOrigin(new SandboxInlineInputOrigin(30, 40, 50, 1, NOW.plusSeconds(10)).forActor("SYS_USER", 60L));
        when(fixture.operations.findByIdForUpdate(SCOPE, 9001L)).thenReturn(Optional.of(operation));
        when(fixture.operations.findById(SCOPE, 9001L)).thenReturn(Optional.of(operation));
        when(fixture.operations.findTypedRequestJson(SCOPE, 9001L)).thenReturn(Optional.of(json));
        return operation;
    }

    @Test
    void managedInlineWriteRejectsRevokedDispatchAndDoesNotReplayUnknown() {
        for (boolean reconciliation : new boolean[]{false, true}) {
            var admission = mock(SandboxInlineInputAdmission.class);
            when(admission.withinDispatch(eq(SCOPE), any(), any())).thenThrow(SandboxInlineInputAdmission.denied());
            var fixture = new Fixture(null, admission);
            var operation = SandboxOperation.pending(9001L, SCOPE, 7001L, SandboxOperationType.FILE_WRITE, digest('f'), "input", NOW);
            operation.recordOrigin(new SandboxInlineInputOrigin(30, 40, 50, 1, NOW.plusSeconds(10)).forActor("SYS_USER", 60L));
            when(fixture.operations.findByIdForUpdate(SCOPE, 9001L)).thenReturn(Optional.of(operation));
            var completion = ArgumentCaptor.forClass(SandboxProviderOperationCompletion.class);

            fixture.handler.handle(job(reconciliation ? Map.of("operationId", "9001", "reconcile", true) : Map.of("operationId", "9001")));

            if (reconciliation) {
                verify(fixture.acceptance).accept(completion.capture());
            } else {
                verify(fixture.acceptance).acceptManagedInlinePrewireDenial(completion.capture());
            }
            assertThat(completion.getValue().result()).isInstanceOf(reconciliation
                    ? SandboxProviderOperationResult.AcceptanceUnknown.class : SandboxProviderOperationResult.Rejected.class);
            verifyNoInteractions(fixture.bindingProtector, fixture.filesystem);
        }
    }

    @Test
    void revokedOriginalNativeCallerPreventsActualWorkerProviderIo() {
        var guard=mock(io.saasforge.sandbox.port.SandboxNativeDispatchGuard.class);
        org.mockito.Mockito.doThrow(new io.saasforge.sandbox.core.runtime.SandboxLeaseLostException("SANDBOX_NATIVE_DISPATCH_REVOKED"))
                .when(guard).requireDispatch(any(),any(),any());
        var fixture=new Fixture(guard);var operation=operation();
        operation.recordOrigin(new io.saasforge.sandbox.core.runtime.SandboxOperationOrigin("SYSTEM",null,"sandbox-execution:300","NATIVE_EXECUTION"));
        when(fixture.operations.findByIdForUpdate(SCOPE,9001L)).thenReturn(Optional.of(operation));
        when(fixture.operations.findById(SCOPE,9001L)).thenReturn(Optional.of(operation));
        assertThat(fixture.handler.handle(job(Map.of("operationId","9001"))).succeeded()).isFalse();
        verifyNoInteractions(fixture.lifecycle);
        verify(guard).requireDispatch(eq(SCOPE),eq(9001L),eq(io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.NOT_STARTED));
    }

    @Test
    void revokedNativeCreateCannotPrepareProviderBinding() {
        var fixture = new Fixture();
        var operation = operation();
        operation.recordOrigin(new io.saasforge.sandbox.core.runtime.SandboxOperationOrigin(
                "SYSTEM", null, "sandbox-execution:300", "NATIVE_EXECUTION"));
        when(fixture.operations.findById(SCOPE, 9001L)).thenReturn(Optional.of(operation));
        var coordinator = mock(SandboxOperationDeliveryCoordinator.class);
        when(coordinator.begin(SCOPE, 9001L)).thenReturn(new SandboxOperationDeliveryCoordinator.SandboxOperationDeliveryStart.BindingRequired(
                SCOPE, 7001L, 9001L, 0L, SandboxOperationDeliveryCoordinator.DeliveryEvidence.of(instance(), operation)));
        var preparation = mock(SandboxProviderBindingPreparationService.class);
        var handler = new SandboxOperationAsyncJobHandler(coordinator, fixture.operations,
                SandboxProviderRegistry.from(java.util.List.of()), preparation, fixture.acceptance,
                fixture.requestCodec, fixture.bindingProtector, fixture.sessionProtector, Clock.fixed(NOW, ZoneOffset.UTC), null);
        assertThat(handler.handle(job(Map.of("operationId", "9001"))).succeeded()).isFalse();
        verifyNoInteractions(preparation);
    }

    @Test
    void aNativeOperationWithoutAnInstalledGuardIsClosedBeforeProviderIo() {
        var fixture=new Fixture();var operation=operation();
        operation.recordOrigin(new io.saasforge.sandbox.core.runtime.SandboxOperationOrigin("SYSTEM",null,"sandbox-execution:300","NATIVE_EXECUTION"));
        when(fixture.operations.findByIdForUpdate(SCOPE,9001L)).thenReturn(Optional.of(operation));
        when(fixture.operations.findById(SCOPE,9001L)).thenReturn(Optional.of(operation));
        assertThat(fixture.handler.handle(job(Map.of("operationId","9001"))).succeeded()).isFalse();
        verifyNoInteractions(fixture.lifecycle);
    }

    private static SandboxOperation operation() {
        SandboxOperation operation = SandboxOperation.reconstitute(
                9001L,
                SCOPE,
                7001L,
                SandboxOperationType.SANDBOX_INSPECT,
                digest('f'),
                "inspect-9001",
                SandboxOperationStatus.PENDING,
                null,
                0L,
                0L,
                NOW,
                NOW
        );
        return operation;
    }

    private static SandboxOperation killOperation() {
        return SandboxOperation.reconstitute(
                9001L,
                SCOPE,
                7001L,
                SandboxOperationType.SANDBOX_KILL,
                digest('f'),
                "kill-9001",
                SandboxOperationStatus.PENDING,
                null,
                0L,
                0L,
                NOW,
                NOW
        );
    }

    private static SandboxPreparedProviderBinding preparedBinding() {
        return new SandboxPreparedProviderBinding(
                "fake-sandbox",
                "v1",
                "application/json",
                "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                digest('d'),
                "scope-tag-1"
        , java.util.Set.of());
    }

    private static String digest(char character) {
        return "sha256:" + String.valueOf(character).repeat(64);
    }

    private static final class Fixture {

        private final SandboxOperationRepository operations = mock(SandboxOperationRepository.class);
        private final SandboxInstanceRepository instances = mock(SandboxInstanceRepository.class);
        private final SandboxLifecycleProvider lifecycle = mock(SandboxLifecycleProvider.class);
        private final SandboxFilesystemProvider filesystem = mock(SandboxFilesystemProvider.class);
        private final SandboxOperationAcceptanceService acceptance = mock(SandboxOperationAcceptanceService.class);
        private final SandboxProviderBindingProtector bindingProtector = mock(SandboxProviderBindingProtector.class);
        private final SandboxProviderSessionProtector sessionProtector = mock(SandboxProviderSessionProtector.class);
        private final SandboxProviderRequestCodec requestCodec = new SandboxProviderRequestCodec(new tools.jackson.databind.json.JsonMapper());
        private final SandboxOperationAsyncJobHandler handler;

        private Fixture() {this(null);}
        private Fixture(SandboxNativeDispatchGuard guard) {this(guard, null);}

        private Fixture(SandboxNativeDispatchGuard guard, SandboxInlineInputAdmission inlineInputs) {
            io.saasforge.sandbox.provider.SandboxProvider provider = mock(io.saasforge.sandbox.provider.SandboxProvider.class);
            io.saasforge.sandbox.provider.SandboxProcessProvider process = mock(io.saasforge.sandbox.provider.SandboxProcessProvider.class);
            io.saasforge.sandbox.provider.SandboxNetworkProvider network = mock(io.saasforge.sandbox.provider.SandboxNetworkProvider.class);
            io.saasforge.sandbox.provider.SandboxSnapshotProvider snapshot = mock(io.saasforge.sandbox.provider.SandboxSnapshotProvider.class);
            when(provider.providerCode()).thenReturn("fake-sandbox");
            when(provider.protocolVersion()).thenReturn("v1");
            when(provider.conformanceDeclaration()).thenReturn(SandboxProviderConformanceDeclaration.completeBaseline());
            SandboxProviderBinding binding = new SandboxProviderBinding(
                    "fake-sandbox",
                    "v1",
                    provider,
                    lifecycle,
                    process,
                    filesystem,
                    network,
                    snapshot
            );
            when(operations.findByIdForUpdate(SCOPE, 9001L)).thenReturn(Optional.of(operation()));
            when(operations.findTypedRequestJson(SCOPE, 9001L)).thenReturn(Optional.of(requestCodec.encode(
                    SandboxOperationType.SANDBOX_INSPECT,
                    new SandboxInspectProviderRequest(new SandboxProviderInstanceReference("provider-sandbox-1"))
            )));
            when(operations.updateIfVersionMatches(any(), anyLong())).thenReturn(true);
            when(instances.findById(SCOPE, 7001L)).thenReturn(Optional.of(instance()));
            when(instances.findByIdForUpdate(SCOPE, 7001L)).thenReturn(Optional.of(instance()));
            when(lifecycle.inspect(any(), any(SandboxInspectProviderRequest.class))).thenReturn(new SandboxProviderOperationResult.Accepted(
                    new SandboxProviderReceipt("receipt-1", NOW),
                    new SandboxProviderSessionUpdate.Unchanged()
            ));
            doAnswer(invocation -> {
                Consumer<SandboxPreparedProviderBinding> action = invocation.getArgument(4);
                action.accept(preparedBinding());
                return null;
            }).when(bindingProtector).use(any(), any(), any(), any(SandboxProtectedProviderBinding.class), any());
            var clock = Clock.fixed(NOW, ZoneOffset.UTC);
            handler = new SandboxOperationAsyncJobHandler(
                    new SandboxOperationDeliveryCoordinator(operations, instances, clock),
                    operations,
                    SandboxProviderRegistry.from(java.util.List.of(binding)),
                    mock(SandboxProviderBindingPreparationService.class),
                    acceptance,
                    requestCodec,
                    bindingProtector,
                    sessionProtector,
                    clock,
                    guard,
                    inlineInputs
            );
        }
    }
}
