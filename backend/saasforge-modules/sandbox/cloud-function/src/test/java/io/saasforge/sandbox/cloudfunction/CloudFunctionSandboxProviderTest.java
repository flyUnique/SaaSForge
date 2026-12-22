package io.saasforge.sandbox.cloudfunction;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.application.ManagedFunctionBoundInvocationService;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBindingService;
import io.saasforge.managedfunction.application.ManagedFunctionRouteReference;
import io.saasforge.managedfunction.application.ManagedFunctionSessionCapabilities;
import io.saasforge.managedfunction.application.ManagedFunctionSessionCommand;
import io.saasforge.managedfunction.application.ManagedFunctionSessionControllerRegistry;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionSessionSelector;
import io.saasforge.managedfunction.application.ManagedFunctionSessionView;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionState;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionSessionController;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.BearerGrant;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderJobProof;
import io.saasforge.sandbox.provider.SandboxProviderOperationIdentity;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceSelector;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderSnapshotReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRestoreRequest;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.sessionruntime.DefaultSandboxFunctionRuntimeClient;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeClient;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCodec;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeExchange;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeSessionReplacementRequest;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeSessionReplacementStage;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTransport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CloudFunctionSandboxProviderTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 42L);
    private static final Instant NOW = Instant.parse("2026-09-12T00:00:00Z");
    private static final String DIGEST = "sha256:" + "a".repeat(64);
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();

    @ParameterizedTest
    @ValueSource(strings = {
            "found", "absent", "wrong-instance", "execute-intent", "missing-receipt",
            "wrong-operation", "wrong-request", "wrong-attempt"})
    void restoreReconciliationOnlyReadsExactOriginalRuntimeReceipt(String evidence) {
        var target = target(ManagedFunctionPlatform.ALIYUN_FC);
        var route = routeBinding(target);
        var bindingCodec = new CloudFunctionProviderBindingCodec(OBJECT_MAPPER, bindingService(route));
        var prepared = prepared(bindingCodec);
        var sessionCodec = new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER);
        var old = oldSession(target, route, prepared);
        var controller = new RecordingSessionController();
        var invocations = mock(ManagedFunctionBoundInvocationService.class);
        var credentials = mock(CloudFunctionCredentials.class);
        var codec = new SandboxFunctionRuntimeCodec(OBJECT_MAPPER);
        var provider = new CloudFunctionSandboxProvider(bindingCodec, new CloudFunctionSessionAffinity(), sessionCodec,
                new ManagedFunctionSessionControllerRegistry(List.of(controller)), invocations,
                new DefaultSandboxFunctionRuntimeClient(codec, Clock.fixed(NOW, ZoneOffset.UTC)),
                mock(SandboxProviderCredentialPort.class), OBJECT_MAPPER, new CloudFunctionSandboxProperties(),
                Clock.fixed(NOW, ZoneOffset.UTC), credentials);
        var effects = new TestSandboxProviderEffectRecorder();
        var base = context(prepared, sessionCodec.encode(old), effects, SandboxOperationType.SNAPSHOT_RESTORE);
        var identity = new SandboxProviderOperationIdentity(9002L, SandboxOperationType.SNAPSHOT_RESTORE, 100L, "original-restore", DIGEST);
        var context = new SandboxProviderRequestContext(base.scope(), identity, base.templateDigest(), base.profileDigest(),
                prepared, effects, base.sessionMaterial(), base.traceParent(), base.leaseId(), base.fencingToken(), base.issuedAt(), base.deadline(),
                new SandboxProviderJobProof(5001L, 1, NOW, identity, 6L, 1L, DIGEST, true));
        var request = new SandboxSnapshotRestoreRequest(
                new SandboxProviderInstanceReference("old-session"),
                new SandboxProviderSnapshotReference("snapshot-100"), false);
        when(credentials.useRuntime(eq(context), any(),
                eq("old-session"), eq(old.physicalSessionBinding()),
                any(), any())).thenAnswer(call -> {
                    BiFunction<BearerGrant,
                            CloudFunctionCredentials.RuntimeIntent, SandboxFunctionRuntimeExchange> action = call.getArgument(5);
                    var grant = mock(BearerGrant.class);
                    when(grant.token()).thenReturn("fixture-runtime-token-0123456789");
                    when(grant.remaining()).thenReturn(Duration.ofSeconds(30));
                    return action.apply(grant, evidence.equals("execute-intent")
                            ? CloudFunctionCredentials.RuntimeIntent.EXECUTE : CloudFunctionCredentials.RuntimeIntent.READ_RECEIPT);
                });
        when(invocations.invoke(any(), any(), any()))
                .thenAnswer(call -> {
                    ManagedFunctionInvokeCommand command = call.getArgument(1);
                    assertThat(command.input()).containsEntry("operation", "RECEIPT_READ");
                    var original = OBJECT_MAPPER.valueToTree(command.input().get("original"));
                    assertThat(original.path("operation").asText()).isEqualTo("SNAPSHOT_RESTORE");
                    assertThat(original.path("operationId").asText()).isEqualTo("9002");
                    assertThat(original.path("requestId").asText()).isEqualTo("sandbox-request-9002");
                    assertThat(original.path("idempotencyKey").asText()).isEqualTo("original-restore");
                    assertThat(original.path("tenantId").asText()).isEqualTo("10");
                    assertThat(original.path("sourceAppId").asText()).isEqualTo("42");
                    assertThat(original.path("sandboxId").asText()).isEqualTo("100");
                    assertThat(original.path("canonicalRequestDigest").asText()).isEqualTo(DIGEST);
                    assertThat(original.path("routeBindingDigest").asText()).isEqualTo(prepared.digest());
                    assertThat(original.path("fencingToken").asText()).isEqualTo(Long.toString(context.fencingToken()));
                    assertThat(original.path("payload").path("instance").asText()).isEqualTo("old-session");
                    assertThat(original.path("payload").path("snapshot").asText()).isEqualTo("snapshot-100");
                    assertThat(original.path("payload").path("physicalSessionBinding").asText()).isEqualTo(old.physicalSessionBinding());
                    var attempt = Map.of("kind", "SNAPSHOT_REPLACEMENT", "operationType", "SNAPSHOT_RESTORE",
                            "operationId", "9002", "canonicalRequestDigest",
                            evidence.equals("wrong-attempt") ? "sha256:" + "f".repeat(64) : DIGEST);
                    return ManagedFunctionInvokeResult.completed(Map.of(
                            "schemaVersion", "sandbox-function-v1", "operationId", evidence.equals("wrong-operation") ? "9003" : "9002",
                            "requestId", evidence.equals("wrong-request") ? "wrong-request" : original.path("requestId").asText(),
                            "status", evidence.equals("absent") ? "UNKNOWN" : "SUCCEEDED",
                            "receipt", evidence.equals("missing-receipt") ? Map.of() : Map.of(
                                    "providerRequestId", "original-restore-receipt", "acceptedAt", NOW.toString()),
                            "result", Map.of("logicalSandboxId", "100", "reference", evidence.equals("wrong-instance") ? "another-runtime" : old.runtimeInstanceId(),
                                    "providerScopeTag", prepared.providerScopeTag(), "status", "RUNNING",
                                    "expiresAt", NOW.plusSeconds(3600).toString(), "resourceAttempt", attempt)), "read-receipt");
                });
        var result = provider.reconcileControl(context, request, NOW.minusSeconds(60));
        assertThat(result).isPresent();
        if (evidence.equals("found")) {
            assertThat(result.orElseThrow()).isInstanceOfSatisfying(SandboxProviderOperationResult.Completed.class, completed -> {
                assertThat(completed.receipt().receiptId()).isEqualTo("original-restore-receipt");
                assertThat(completed.sessionUpdate()).isInstanceOf(SandboxProviderSessionUpdate.Unchanged.class);
                assertThat(((SandboxProviderInstanceView) completed.result()).reference()).isEqualTo(request.instance());
            });
        } else {
            assertThat(result.orElseThrow()).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        }
        if (evidence.equals("execute-intent")) {
            verifyNoInteractions(invocations);
        }
        assertThat(controller.actions).isEmpty();
        assertThat(effects.current().phase()).isEqualTo(SandboxProviderEffectPhase.NOT_STARTED);
    }

    @Test
    void plainSessionExistenceDoesNotProveInPlaceSnapshotRestore() {
        var bindingCodec = new CloudFunctionProviderBindingCodec(OBJECT_MAPPER,
                bindingService(routeBinding(target(ManagedFunctionPlatform.ALIYUN_FC))));
        var prepared = prepared(bindingCodec);
        var controller = new RecordingSessionController();
        var runtime = new RecordingRuntime();
        var provider = provider(bindingCodec, new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER), controller, runtime);
        var attempt = new SandboxProviderResourceAttempt(
                SandboxProviderResourceAttemptKind.SNAPSHOT_REPLACEMENT,
                9002L, SandboxOperationType.SNAPSHOT_RESTORE, DIGEST);
        var request = new SandboxProviderListRequest(List.of(
                new SandboxProviderInstanceSelector(
                        100L, Optional.of(new SandboxProviderInstanceReference("old-session")),
                        prepared.providerScopeTag(), Optional.of(attempt))));
        assertThat(provider.list(context(prepared, null, new TestSandboxProviderEffectRecorder(), SandboxOperationType.SANDBOX_LIST), request)).isEmpty();
        assertThat(controller.actions).doesNotContain("create-new", "pause-old", "terminate-old");
        assertThat(runtime.createCalls).isZero();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = SandboxProviderEffectPhase.class, names = {
            "NOT_STARTED", "CONTROL_PLANE_PENDING", "CONTROL_PLANE_CONFIRMED", "DATA_PLANE_PENDING",
            "DATA_PLANE_CONFIRMED", "RECONCILING"})
    void createRedeliveryRecoversTheSameSessionWithoutCreatingAnother(SandboxProviderEffectPhase phase) {
        var route = routeBinding(target(ManagedFunctionPlatform.ALIYUN_FC));
        var bindingCodec = new CloudFunctionProviderBindingCodec(OBJECT_MAPPER, bindingService(route));
        var sessionCodec = new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER);
        var controller = new RecordingSessionController();
        controller.replacementCreated = true;
        controller.replacementState = ManagedFunctionSessionState.ACTIVE;
        var runtime = new RecordingRuntime();
        var provider = provider(bindingCodec, sessionCodec, controller, runtime);
        var effects = new TestSandboxProviderEffectRecorder();
        if (phase != SandboxProviderEffectPhase.NOT_STARTED) {
            effects.advance(0, SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, DIGEST);
        }
        if (phase == SandboxProviderEffectPhase.RECONCILING) {
            effects.advance(1, phase, DIGEST);
        } else if (phase != SandboxProviderEffectPhase.CONTROL_PLANE_PENDING && phase != SandboxProviderEffectPhase.NOT_STARTED) {
            effects.advance(1, SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, DIGEST);
            if (phase == SandboxProviderEffectPhase.DATA_PLANE_PENDING
                    || phase == SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED) {
                effects.advance(2, SandboxProviderEffectPhase.DATA_PLANE_PENDING, DIGEST);
                if (phase == SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED) {
                    effects.advance(3, phase, DIGEST);
                }
            }
        }
        var prepared = prepared(bindingCodec);
        var context = context(prepared, null, effects, SandboxOperationType.SANDBOX_CREATE);

        var request = new SandboxCreateProviderRequest(100L, DIGEST, DIGEST, Duration.ofDays(3));
        var result = phase == SandboxProviderEffectPhase.NOT_STARTED
                ? provider.reconcileCreate(context, request) : provider.create(context, request);

        assertThat(result).isInstanceOfSatisfying(SandboxProviderOperationResult.Completed.class,
                completed -> assertThat(completed.sessionUpdate()).isInstanceOfSatisfying(
                        SandboxProviderSessionUpdate.Replace.class,
                        update -> assertThat(sessionCodec.decode(update.material()).runtimeInstanceId()).isEqualTo("runtime-100")));
        assertThat(controller.actions).containsExactly("inspect-new", "inspect-new");
        assertThat(runtime.createCalls).isEqualTo(1);
    }

    @Test
    void staticCapabilitiesAloneDoNotProveControlPlaneConnectivity() {
        var route = routeBinding(target(ManagedFunctionPlatform.ALIYUN_FC));
        var provider = provider(new CloudFunctionProviderBindingCodec(OBJECT_MAPPER, bindingService(route)),
                new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER),
                new RecordingSessionController(), new RecordingRuntime());

        assertThat(provider.testConnection(SCOPE, "{\"functionCode\":\"sandbox.protocol.dispatch\"}").healthy())
                .isFalse();
    }

    @Test
    void renewPastPhysicalLimitRotatesProviderSessionAndPreservesLogicalExpiry() {
        ManagedFunctionTargetSnapshot target = target(ManagedFunctionPlatform.ALIYUN_FC);
        ManagedFunctionRouteBinding routeBinding = routeBinding(target);
        CloudFunctionProviderBindingCodec bindingCodec = new CloudFunctionProviderBindingCodec(
                OBJECT_MAPPER, bindingService(routeBinding));
        SandboxPreparedProviderBinding prepared = prepared(bindingCodec);
        CloudFunctionSessionMaterialCodec sessionCodec = new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER);
        CloudFunctionSessionMaterial old = oldSession(target, routeBinding, prepared);
        RecordingSessionController controller = new RecordingSessionController();
        RecordingRuntime runtime = new RecordingRuntime();
        CloudFunctionSandboxProvider provider = provider(bindingCodec, sessionCodec, controller, runtime);
        TestSandboxProviderEffectRecorder effects = new TestSandboxProviderEffectRecorder();
        SandboxProviderRequestContext context = context(
                prepared, sessionCodec.encode(old), effects, SandboxOperationType.SANDBOX_RENEW);
        Instant logicalExpiresAt = NOW.plus(Duration.ofDays(3));

        SandboxProviderOperationResult result = provider.renew(
                context,
                new SandboxRenewProviderRequest(
                        new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                                "old-session"),
                        logicalExpiresAt));

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.Completed.class);
        var completed = (SandboxProviderOperationResult.Completed) result;
        var view = (SandboxProviderInstanceView) completed.result();
        assertThat(view.reference().value()).isEqualTo(controller.replacementSessionId);
        assertThat(view.expiresAt()).contains(logicalExpiresAt);
        assertThat(view.resourceAttempt()).hasValueSatisfying(attempt ->
                assertThat(attempt.kind()).isEqualTo(
                        io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind.SESSION_REPLACEMENT));
        assertThat(runtime.stages).containsExactly(
                SandboxFunctionRuntimeSessionReplacementStage.PREPARE,
                SandboxFunctionRuntimeSessionReplacementStage.ACTIVATE);
        assertThat(controller.actions).containsExactly("inspect-old", "create-new", "inspect-new", "terminate-old");
        assertThat(effects.current().phase()).isEqualTo(SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED);
        assertThat(completed.sessionUpdate()).isInstanceOf(SandboxProviderSessionUpdate.Replace.class);
        var replacement = sessionCodec.decode(
                ((SandboxProviderSessionUpdate.Replace) completed.sessionUpdate()).material());
        assertThat(replacement.generation()).isEqualTo(2L);
        assertThat(replacement.providerSessionId()).isEqualTo(controller.replacementSessionId);
        assertThat(replacement.runtimeInstanceId()).isEqualTo("runtime-100");
        assertThat(replacement.physicalSessionBinding()).isEqualTo(
                io.saasforge.sandbox.provider.SandboxContentDigests.sha256(
                        "container-new".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void pausedSandboxIsTemporarilyResumedForRotationAndReplacementIsPausedAfterActivation() {
        ManagedFunctionTargetSnapshot target = target(ManagedFunctionPlatform.ALIYUN_FC);
        ManagedFunctionRouteBinding routeBinding = routeBinding(target);
        CloudFunctionProviderBindingCodec bindingCodec = new CloudFunctionProviderBindingCodec(
                OBJECT_MAPPER, bindingService(routeBinding));
        SandboxPreparedProviderBinding prepared = prepared(bindingCodec);
        CloudFunctionSessionMaterialCodec sessionCodec = new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER);
        RecordingSessionController controller = new RecordingSessionController();
        controller.oldState = ManagedFunctionSessionState.PAUSED;
        CloudFunctionSandboxProvider provider = provider(
                bindingCodec, sessionCodec, controller, new RecordingRuntime());

        SandboxProviderOperationResult result = provider.renew(
                context(
                        prepared,
                        sessionCodec.encode(oldSession(
                                target, routeBinding, prepared, ManagedFunctionSessionState.PAUSED)),
                        new TestSandboxProviderEffectRecorder(),
                        SandboxOperationType.SANDBOX_RENEW),
                new SandboxRenewProviderRequest(
                        new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                                "old-session"),
                        NOW.plus(Duration.ofDays(3))));

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.Completed.class);
        assertThat(controller.actions).containsExactly(
                "inspect-old", "resume-old", "create-new", "pause-new", "inspect-new", "terminate-old");
    }

    @Test
    void pausedSandboxIsTemporarilyResumedForOrdinaryRenewAndPausedAfterRuntimeUpdate() {
        ManagedFunctionTargetSnapshot target = target(ManagedFunctionPlatform.ALIYUN_FC);
        ManagedFunctionRouteBinding routeBinding = routeBinding(target);
        CloudFunctionProviderBindingCodec bindingCodec = new CloudFunctionProviderBindingCodec(
                OBJECT_MAPPER, bindingService(routeBinding));
        SandboxPreparedProviderBinding prepared = prepared(bindingCodec);
        CloudFunctionSessionMaterialCodec sessionCodec = new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER);
        RecordingSessionController controller = new RecordingSessionController();
        controller.oldState = ManagedFunctionSessionState.PAUSED;
        RecordingRuntime runtime = new RecordingRuntime();
        CloudFunctionSandboxProvider provider = provider(bindingCodec, sessionCodec, controller, runtime);

        SandboxProviderOperationResult result = provider.renew(
                context(
                        prepared,
                        sessionCodec.encode(oldSession(
                                target, routeBinding, prepared, ManagedFunctionSessionState.PAUSED)),
                        new TestSandboxProviderEffectRecorder(),
                        SandboxOperationType.SANDBOX_RENEW),
                new SandboxRenewProviderRequest(
                        new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                                "old-session"),
                        NOW.plus(Duration.ofMinutes(45))));

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.Completed.class);
        assertThat(runtime.renewCalls).isEqualTo(1);
        assertThat(controller.actions).containsExactly("update-old", "resume-old", "pause-old", "inspect-old");
        var replacement = sessionCodec.decode(((SandboxProviderSessionUpdate.Replace)
                ((SandboxProviderOperationResult.Completed) result).sessionUpdate()).material());
        assertThat(replacement.providerState()).isEqualTo(ManagedFunctionSessionState.PAUSED.name());
    }

    @Test
    void rotationDoesNotTerminateOldSessionUntilRuntimeActivationSucceeds() {
        ManagedFunctionTargetSnapshot target = target(ManagedFunctionPlatform.ALIYUN_FC);
        ManagedFunctionRouteBinding routeBinding = routeBinding(target);
        CloudFunctionProviderBindingCodec bindingCodec = new CloudFunctionProviderBindingCodec(
                OBJECT_MAPPER, bindingService(routeBinding));
        SandboxPreparedProviderBinding prepared = prepared(bindingCodec);
        CloudFunctionSessionMaterialCodec sessionCodec = new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER);
        RecordingSessionController controller = new RecordingSessionController();
        RecordingRuntime runtime = new RecordingRuntime();
        runtime.failActivation = true;
        CloudFunctionSandboxProvider provider = provider(bindingCodec, sessionCodec, controller, runtime);

        SandboxProviderOperationResult result = provider.renew(
                context(
                        prepared,
                        sessionCodec.encode(oldSession(target, routeBinding, prepared)),
                        new TestSandboxProviderEffectRecorder(),
                        SandboxOperationType.SANDBOX_RENEW),
                new SandboxRenewProviderRequest(
                        new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                                "old-session"),
                        NOW.plus(Duration.ofDays(3))));

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.Rejected.class);
        assertThat(controller.actions).containsExactly("inspect-old", "create-new", "terminate-new", "inspect-new");
        assertThat(controller.oldTerminated).isFalse();
    }

    @Test
    void pausedRotationCompensatesOldAndReplacementSessionsAfterDefiniteActivationRejection() {
        ManagedFunctionTargetSnapshot target = target(ManagedFunctionPlatform.ALIYUN_FC);
        ManagedFunctionRouteBinding routeBinding = routeBinding(target);
        CloudFunctionProviderBindingCodec bindingCodec = new CloudFunctionProviderBindingCodec(
                OBJECT_MAPPER, bindingService(routeBinding));
        SandboxPreparedProviderBinding prepared = prepared(bindingCodec);
        CloudFunctionSessionMaterialCodec sessionCodec = new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER);
        RecordingSessionController controller = new RecordingSessionController();
        controller.oldState = ManagedFunctionSessionState.PAUSED;
        RecordingRuntime runtime = new RecordingRuntime();
        runtime.failActivation = true;
        CloudFunctionSandboxProvider provider = provider(bindingCodec, sessionCodec, controller, runtime);

        SandboxProviderOperationResult result = provider.renew(
                context(
                        prepared,
                        sessionCodec.encode(oldSession(
                                target, routeBinding, prepared, ManagedFunctionSessionState.PAUSED)),
                        new TestSandboxProviderEffectRecorder(),
                        SandboxOperationType.SANDBOX_RENEW),
                new SandboxRenewProviderRequest(
                        new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                                "old-session"),
                        NOW.plus(Duration.ofDays(3))));

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.Rejected.class);
        assertThat(controller.actions).containsExactly(
                "inspect-old", "resume-old", "create-new", "pause-old", "inspect-old",
                "terminate-new", "inspect-new");
        assertThat(controller.oldState).isEqualTo(ManagedFunctionSessionState.PAUSED);
        assertThat(controller.replacementState).isEqualTo(ManagedFunctionSessionState.TERMINATED);
    }

    @Test
    void pausedRotationRestoresOldPauseAfterDefinitePrepareRejection() {
        ManagedFunctionTargetSnapshot target = target(ManagedFunctionPlatform.ALIYUN_FC);
        ManagedFunctionRouteBinding routeBinding = routeBinding(target);
        CloudFunctionProviderBindingCodec bindingCodec = new CloudFunctionProviderBindingCodec(
                OBJECT_MAPPER, bindingService(routeBinding));
        SandboxPreparedProviderBinding prepared = prepared(bindingCodec);
        CloudFunctionSessionMaterialCodec sessionCodec = new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER);
        RecordingSessionController controller = new RecordingSessionController();
        controller.oldState = ManagedFunctionSessionState.PAUSED;
        RecordingRuntime runtime = new RecordingRuntime();
        runtime.failPrepare = true;
        CloudFunctionSandboxProvider provider = provider(bindingCodec, sessionCodec, controller, runtime);

        SandboxProviderOperationResult result = provider.renew(
                context(
                        prepared,
                        sessionCodec.encode(oldSession(
                                target, routeBinding, prepared, ManagedFunctionSessionState.PAUSED)),
                        new TestSandboxProviderEffectRecorder(),
                        SandboxOperationType.SANDBOX_RENEW),
                new SandboxRenewProviderRequest(
                        new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                                "old-session"),
                        NOW.plus(Duration.ofDays(3))));

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.Rejected.class);
        assertThat(controller.actions).containsExactly("inspect-old", "resume-old", "pause-old", "inspect-old");
        assertThat(controller.oldState).isEqualTo(ManagedFunctionSessionState.PAUSED);
        assertThat(controller.replacementCreated).isFalse();
    }

    @Test
    void pausedRotationKeepsSessionsReachableWhenActivationAcceptanceIsUnknown() {
        ManagedFunctionTargetSnapshot target = target(ManagedFunctionPlatform.ALIYUN_FC);
        ManagedFunctionRouteBinding routeBinding = routeBinding(target);
        CloudFunctionProviderBindingCodec bindingCodec = new CloudFunctionProviderBindingCodec(
                OBJECT_MAPPER, bindingService(routeBinding));
        SandboxPreparedProviderBinding prepared = prepared(bindingCodec);
        CloudFunctionSessionMaterialCodec sessionCodec = new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER);
        RecordingSessionController controller = new RecordingSessionController();
        controller.oldState = ManagedFunctionSessionState.PAUSED;
        RecordingRuntime runtime = new RecordingRuntime();
        runtime.unknownActivation = true;
        CloudFunctionSandboxProvider provider = provider(bindingCodec, sessionCodec, controller, runtime);

        SandboxProviderOperationResult result = provider.renew(
                context(
                        prepared,
                        sessionCodec.encode(oldSession(
                                target, routeBinding, prepared, ManagedFunctionSessionState.PAUSED)),
                        new TestSandboxProviderEffectRecorder(),
                        SandboxOperationType.SANDBOX_RENEW),
                new SandboxRenewProviderRequest(
                        new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                                "old-session"),
                        NOW.plus(Duration.ofDays(3))));

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        assertThat(controller.actions).containsExactly("inspect-old", "resume-old", "create-new");
        assertThat(controller.oldState).isEqualTo(ManagedFunctionSessionState.ACTIVE);
        assertThat(controller.replacementState).isEqualTo(ManagedFunctionSessionState.ACTIVE);
    }

    @Test
    void pausedRenewReturnsUnknownWhenRejectedRuntimeCannotProvePauseCompensation() {
        ManagedFunctionTargetSnapshot target = target(ManagedFunctionPlatform.ALIYUN_FC);
        ManagedFunctionRouteBinding routeBinding = routeBinding(target);
        CloudFunctionProviderBindingCodec bindingCodec = new CloudFunctionProviderBindingCodec(
                OBJECT_MAPPER, bindingService(routeBinding));
        SandboxPreparedProviderBinding prepared = prepared(bindingCodec);
        CloudFunctionSessionMaterialCodec sessionCodec = new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER);
        RecordingSessionController controller = new RecordingSessionController();
        controller.oldState = ManagedFunctionSessionState.PAUSED;
        controller.pauseOldUnknown = true;
        RecordingRuntime runtime = new RecordingRuntime();
        runtime.failRenew = true;
        CloudFunctionSandboxProvider provider = provider(bindingCodec, sessionCodec, controller, runtime);

        SandboxProviderOperationResult result = provider.renew(
                context(
                        prepared,
                        sessionCodec.encode(oldSession(
                                target, routeBinding, prepared, ManagedFunctionSessionState.PAUSED)),
                        new TestSandboxProviderEffectRecorder(),
                        SandboxOperationType.SANDBOX_RENEW),
                new SandboxRenewProviderRequest(
                        new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                                "old-session"),
                        NOW.plus(Duration.ofMinutes(45))));

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        assertThat(controller.oldState).isEqualTo(ManagedFunctionSessionState.ACTIVE);
    }

    @Test
    void pausedRotationRestoresPauseAfterUnknownThenReconcileReject() {
        ManagedFunctionTargetSnapshot target = target(ManagedFunctionPlatform.ALIYUN_FC);
        ManagedFunctionRouteBinding routeBinding = routeBinding(target);
        CloudFunctionProviderBindingCodec bindingCodec = new CloudFunctionProviderBindingCodec(
                OBJECT_MAPPER, bindingService(routeBinding));
        SandboxPreparedProviderBinding prepared = prepared(bindingCodec);
        CloudFunctionSessionMaterialCodec sessionCodec = new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER);
        RecordingSessionController controller = new RecordingSessionController();
        controller.oldState = ManagedFunctionSessionState.PAUSED;
        RecordingRuntime runtime = new RecordingRuntime();
        runtime.unknownActivation = true;
        CloudFunctionSandboxProvider provider = provider(bindingCodec, sessionCodec, controller, runtime);
        TestSandboxProviderEffectRecorder effects = new TestSandboxProviderEffectRecorder();
        SandboxProviderRequestContext context = context(
                prepared,
                sessionCodec.encode(oldSession(
                        target, routeBinding, prepared, ManagedFunctionSessionState.PAUSED)),
                effects,
                SandboxOperationType.SANDBOX_RENEW);
        SandboxRenewProviderRequest request = new SandboxRenewProviderRequest(
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                        "old-session"),
                NOW.plus(Duration.ofDays(3)));

        assertThat(provider.renew(context, request))
                .isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        effects.advance(effects.current().version(), SandboxProviderEffectPhase.RECONCILING, DIGEST);
        runtime.unknownActivation = false;
        runtime.failActivation = true;

        SandboxProviderOperationResult reconciled = provider.renew(context, request);

        assertThat(reconciled).isInstanceOf(SandboxProviderOperationResult.Rejected.class);
        assertThat(controller.oldState).isEqualTo(ManagedFunctionSessionState.PAUSED);
        assertThat(controller.replacementState).isEqualTo(ManagedFunctionSessionState.TERMINATED);
        assertThat(controller.actions).endsWith("pause-old", "inspect-old", "terminate-new", "inspect-new");
    }

    @Test
    void rotationReturnsUnknownWhenReplacementCleanupCannotBeProven() {
        ManagedFunctionTargetSnapshot target = target(ManagedFunctionPlatform.ALIYUN_FC);
        ManagedFunctionRouteBinding routeBinding = routeBinding(target);
        CloudFunctionProviderBindingCodec bindingCodec = new CloudFunctionProviderBindingCodec(
                OBJECT_MAPPER, bindingService(routeBinding));
        SandboxPreparedProviderBinding prepared = prepared(bindingCodec);
        CloudFunctionSessionMaterialCodec sessionCodec = new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER);
        RecordingSessionController controller = new RecordingSessionController();
        controller.terminateReplacementUnknown = true;
        RecordingRuntime runtime = new RecordingRuntime();
        runtime.failActivation = true;
        CloudFunctionSandboxProvider provider = provider(bindingCodec, sessionCodec, controller, runtime);

        SandboxProviderOperationResult result = provider.renew(
                context(
                        prepared,
                        sessionCodec.encode(oldSession(target, routeBinding, prepared)),
                        new TestSandboxProviderEffectRecorder(),
                        SandboxOperationType.SANDBOX_RENEW),
                new SandboxRenewProviderRequest(
                        new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                                "old-session"),
                        NOW.plus(Duration.ofDays(3))));

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        assertThat(controller.replacementState).isEqualTo(ManagedFunctionSessionState.ACTIVE);
    }

    @Test
    void tencentRouteFailsClosedWithoutAnOfficialLifecycleController() {
        ManagedFunctionTargetSnapshot target = target(ManagedFunctionPlatform.TENCENT_SCF);
        CloudFunctionProviderBindingCodec bindingCodec = new CloudFunctionProviderBindingCodec(
                OBJECT_MAPPER, bindingService(routeBinding(target)));
        CloudFunctionSandboxProvider provider = provider(
                bindingCodec,
                new CloudFunctionSessionMaterialCodec(OBJECT_MAPPER),
                null,
                new RecordingRuntime());

        assertThatThrownBy(() -> provider.validateRouteConfiguration(
                new io.saasforge.sandbox.provider.SandboxProviderRouteValidationContext(
                        io.saasforge.metadata.MetadataScope.APP,
                        SCOPE.sourceAppId(),
                        io.saasforge.metadata.MetadataScope.APP,
                        SCOPE.sourceAppId(),
                        "sandbox-function-v1",
                        1,
                        DIGEST,
                        new io.saasforge.sandbox.core.metadata.SandboxTemplateSpec(
                                "sandbox-function-v1",
                                io.saasforge.sandbox.core.metadata.SandboxTemplateSpec.RuntimeFamily.GENERIC
                        )
                ), routeSnapshot()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TENCENT_SCF");
    }

    private static CloudFunctionSessionMaterial oldSession(
            ManagedFunctionTargetSnapshot target,
            ManagedFunctionRouteBinding routeBinding,
            SandboxPreparedProviderBinding prepared
    ) {
        return oldSession(target, routeBinding, prepared, ManagedFunctionSessionState.ACTIVE);
    }

    private static CloudFunctionSessionMaterial oldSession(
            ManagedFunctionTargetSnapshot target,
            ManagedFunctionRouteBinding routeBinding,
            SandboxPreparedProviderBinding prepared,
            ManagedFunctionSessionState state
    ) {
        return new CloudFunctionSessionMaterial(
                "old-session",
                ManagedFunctionPlatform.ALIYUN_FC,
                target.code(),
                routeBinding.bindingDigest(),
                target.sessionRouting().type(),
                target.sessionRouting().keyName(),
                "old-session",
                "workspace-100",
                1L,
                5L,
                NOW.minus(Duration.ofHours(23)),
                NOW.plus(Duration.ofHours(1)),
                NOW.plus(Duration.ofMinutes(30)),
                state.name(),
                "runtime-100",
                io.saasforge.sandbox.provider.SandboxContentDigests.sha256(
                        "container-old".getBytes(StandardCharsets.UTF_8)),
                prepared.digest(),
                SCOPE.tenantId(),
                SCOPE.sourceAppId(),
                100L);
    }

    private static CloudFunctionSandboxProvider provider(
            CloudFunctionProviderBindingCodec bindingCodec,
            CloudFunctionSessionMaterialCodec sessionCodec,
            ManagedFunctionSessionController controller,
            SandboxFunctionRuntimeClient runtime
    ) {
        CloudFunctionSandboxProperties properties = new CloudFunctionSandboxProperties();
        properties.setEnabled(true);
        List<ManagedFunctionSessionController> controllers = controller == null ? List.of() : List.of(controller);
        SandboxProviderCredentialPort secrets = new SandboxProviderCredentialPort() {
            @Override
            public void validateReference(
                    io.saasforge.metadata.MetadataScope routeScope,
                    Long sourceAppId,
                    String providerCode,
                    io.saasforge.sandbox.port.SandboxProviderCredentialReference reference,
                    String purpose
            ) {
            }

            @Override
            public <T> T use(
                    SandboxRuntimeScope scope,
                    String providerCode,
                    io.saasforge.sandbox.port.SandboxProviderCredentialReference reference,
                    String purpose,
                    Function<byte[], T> action
            ) {
                return action.apply("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
            }
        };
        return new CloudFunctionSandboxProvider(
                bindingCodec,
                new CloudFunctionSessionAffinity(),
                sessionCodec,
                new ManagedFunctionSessionControllerRegistry(controllers),
                mock(ManagedFunctionBoundInvocationService.class),
                runtime,
                secrets,
                OBJECT_MAPPER,
                properties,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static SandboxPreparedProviderBinding prepared(CloudFunctionProviderBindingCodec codec) {
        return codec.prepare(
                new SandboxProviderPreparationContext(
                        SCOPE, 100L, 9001L, DIGEST, "renew-key", NOW, NOW.plusSeconds(30),
                        routeSnapshot()),
                new SandboxCreateProviderRequest(100L, DIGEST, DIGEST, Duration.ofDays(3)),
                Map.of(
                        "functionCode", "sandbox.protocol.dispatch",
                        "runtimeCredentialReference", "runtime-credential",
                        "workspaceBinding", "workspace-100"));
    }

    private static String routeSnapshot() {
        return "{\"functionCode\":\"sandbox.protocol.dispatch\","
                + "\"runtimeCredentialReference\":\"runtime-credential\","
                + "\"workspaceBinding\":\"workspace-100\"}";
    }

    private static SandboxProviderRequestContext context(
            SandboxPreparedProviderBinding prepared,
            SandboxProviderSessionMaterial material,
            TestSandboxProviderEffectRecorder effects,
            SandboxOperationType operationType
    ) {
        return new SandboxProviderRequestContext(
                SCOPE,
                new SandboxProviderOperationIdentity(9002L, operationType, 100L, "renew-key", DIGEST),
                DIGEST,
                DIGEST,
                prepared,
                effects,
                Optional.ofNullable(material),
                Optional.empty(),
                "sandbox-job-9002",
                6L,
                NOW,
                NOW.plusSeconds(30));
    }

    private static ManagedFunctionRouteBindingService bindingService(ManagedFunctionRouteBinding binding) {
        return (reference, functionCode, affinityKey) -> new ManagedFunctionRouteBinding(
                reference,
                functionCode,
                affinityKey,
                binding.routeConfigVersion(),
                binding.target(),
                binding.bindingDigest());
    }

    private static ManagedFunctionRouteBinding routeBinding(ManagedFunctionTargetSnapshot target) {
        return new ManagedFunctionRouteBinding(
                ManagedFunctionRouteReference.app(SCOPE.sourceAppId()),
                "sandbox.protocol.dispatch",
                "affinity",
                "route-v2",
                target,
                "target-binding-v2");
    }

    private static ManagedFunctionTargetSnapshot target(ManagedFunctionPlatform platform) {
        return new ManagedFunctionTargetSnapshot(
                "cloud-runtime",
                platform,
                ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC,
                1,
                true,
                "primary",
                "cn-hongkong",
                "sandbox-runtime",
                "LATEST",
                URI.create("https://sandbox.example.test/invoke"),
                ManagedFunctionSessionRouting.header("X-Sandbox-Session"),
                Duration.ofSeconds(30),
                "route-v2");
    }

    private static final class RecordingRuntime implements SandboxFunctionRuntimeClient {

        private final List<SandboxFunctionRuntimeSessionReplacementStage> stages = new ArrayList<>();
        private boolean failPrepare;
        private boolean failActivation;
        private boolean failRenew;
        private boolean unknownActivation;
        private int renewCalls;
        private int createCalls;

        @Override
        public SandboxProviderOperationResult execute(
                SandboxProviderRequestContext context,
                SandboxProviderRequest request,
                SandboxFunctionRuntimeTransport transport
        ) {
            if (request instanceof SandboxCreateProviderRequest create) {
                createCalls++;
                return completed(context, transport, SandboxInstanceStatus.RUNNING,
                        context.issuedAt().plus(create.ttl()), "runtime-original-create");
            }
            if (request instanceof SandboxRenewProviderRequest renew) {
                renewCalls++;
                if (failRenew) {
                    return new SandboxProviderOperationResult.Rejected(new SandboxError(
                            "SANDBOX_RUNTIME_RENEW_FAILED",
                            SandboxErrorCategory.PERMANENT,
                            "runtime renew failed",
                            false));
                }
                return completed(
                        context,
                        transport,
                        SandboxInstanceStatus.PAUSED,
                        renew.expiresAt(),
                        "runtime-renew");
            }
            var replacement = (SandboxFunctionRuntimeSessionReplacementRequest) request;
            stages.add(replacement.sessionReplacementStage());
            if (failPrepare && replacement.sessionReplacementStage()
                    == SandboxFunctionRuntimeSessionReplacementStage.PREPARE) {
                return new SandboxProviderOperationResult.Rejected(new SandboxError(
                        "SANDBOX_RUNTIME_PREPARE_FAILED",
                        SandboxErrorCategory.PERMANENT,
                        "runtime preparation failed",
                        false));
            }
            if (failActivation && replacement.sessionReplacementStage()
                    == SandboxFunctionRuntimeSessionReplacementStage.ACTIVATE) {
                return new SandboxProviderOperationResult.Rejected(new SandboxError(
                        "SANDBOX_RUNTIME_ACTIVATION_FAILED",
                        SandboxErrorCategory.PERMANENT,
                        "runtime activation failed",
                        false));
            }
            if (unknownActivation && replacement.sessionReplacementStage()
                    == SandboxFunctionRuntimeSessionReplacementStage.ACTIVATE) {
                return new SandboxProviderOperationResult.AcceptanceUnknown(new SandboxError(
                        "SANDBOX_RUNTIME_ACTIVATION_UNKNOWN",
                        SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                        "runtime activation outcome is unknown",
                        false));
            }
            SandboxInstanceStatus status = replacement.sessionReplacementStage()
                    == SandboxFunctionRuntimeSessionReplacementStage.PREPARE
                    ? SandboxInstanceStatus.ROTATING : replacement.returnStatus();
            return completed(context, transport, status, replacement.expiresAt(), "runtime-" + stages.size());
        }

        private static SandboxProviderOperationResult completed(
                SandboxProviderRequestContext context,
                SandboxFunctionRuntimeTransport transport,
                SandboxInstanceStatus status,
                Instant expiresAt,
                String receipt
        ) {
            var current = context.effectRecorder().current();
            var pending = context.effectRecorder().advance(
                    current.version(), SandboxProviderEffectPhase.DATA_PLANE_PENDING, transport.endpointBindingDigest());
            context.effectRecorder().advance(
                    pending.version(), SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED, transport.endpointBindingDigest());
            return new SandboxProviderOperationResult.Completed(
                    new SandboxProviderInstanceView(
                            100L,
                            new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                                    "runtime-100"),
                            context.preparedBinding().providerScopeTag(),
                            status,
                            Optional.of(expiresAt),
                            Optional.empty()),
                    new SandboxProviderReceipt(receipt, NOW),
                    new SandboxProviderSessionUpdate.Unchanged());
        }

        @Override
        public io.saasforge.sandbox.provider.SandboxProviderHealth health(
                SandboxRuntimeScope scope,
                SandboxPreparedProviderBinding binding,
                SandboxFunctionRuntimeTransport transport
        ) {
            return new io.saasforge.sandbox.provider.SandboxProviderHealth(true, "ok");
        }
    }

    private static final class RecordingSessionController implements ManagedFunctionSessionController {
        @Override
        public void checkConnection(io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot target, java.time.Instant deadline) {
            throw new IllegalStateException("Test control-plane probe is unavailable");
        }




        private final ManagedFunctionSessionCapabilities capabilities = new ManagedFunctionSessionCapabilities(
                true, true, true, true, true, Duration.ofHours(24), Duration.ofDays(30));
        private final List<String> actions = new ArrayList<>();
        private String replacementSessionId;
        private boolean oldTerminated;
        private boolean replacementCreated;
        private ManagedFunctionSessionState oldState = ManagedFunctionSessionState.ACTIVE;
        private ManagedFunctionSessionState replacementState = ManagedFunctionSessionState.TERMINATED;
        private boolean pauseOldUnknown;
        private boolean terminateReplacementUnknown;

        @Override
        public ManagedFunctionPlatform platform() {
            return ManagedFunctionPlatform.ALIYUN_FC;
        }

        @Override
        public ManagedFunctionSessionCapabilities capabilities(ManagedFunctionTargetSnapshot target) {
            return capabilities;
        }

        @Override
        public ManagedFunctionSessionView create(ManagedFunctionSessionCommand command) {
            actions.add("create-new");
            replacementSessionId = command.providerSessionId();
            replacementCreated = true;
            replacementState = ManagedFunctionSessionState.ACTIVE;
            return view(replacementSessionId, ManagedFunctionSessionState.ACTIVE, command.desiredExpiresAt());
        }

        @Override
        public ManagedFunctionSessionView inspect(ManagedFunctionSessionSelector selector) {
            if ("old-session".equals(selector.providerSessionId())) {
                actions.add("inspect-old");
                return view("old-session", oldTerminated
                        ? ManagedFunctionSessionState.TERMINATED : oldState,
                        NOW.plus(Duration.ofHours(1)));
            }
            actions.add("inspect-new");
            return view(selector.requireProviderSessionId(), replacementCreated
                    ? replacementState : ManagedFunctionSessionState.TERMINATED,
                    NOW.plus(Duration.ofHours(24)));
        }

        @Override
        public List<ManagedFunctionSessionView> list(ManagedFunctionSessionSelector selector) {
            return List.of();
        }

        @Override
        public ManagedFunctionSessionView updateLease(ManagedFunctionSessionCommand command) {
            actions.add("update-old");
            return view(command.providerSessionId(), oldState, command.desiredExpiresAt());
        }

        @Override
        public ManagedFunctionSessionView pause(ManagedFunctionSessionCommand command) {
            if ("old-session".equals(command.providerSessionId())) {
                actions.add("pause-old");
                if (pauseOldUnknown) {
                    return view(command.providerSessionId(), ManagedFunctionSessionState.UNKNOWN,
                            command.desiredExpiresAt());
                }
                oldState = ManagedFunctionSessionState.PAUSED;
            } else {
                actions.add("pause-new");
                replacementState = ManagedFunctionSessionState.PAUSED;
            }
            return view(command.providerSessionId(), ManagedFunctionSessionState.PAUSED, command.desiredExpiresAt());
        }

        @Override
        public ManagedFunctionSessionView resume(ManagedFunctionSessionCommand command) {
            if ("old-session".equals(command.providerSessionId())) {
                actions.add("resume-old");
                oldState = ManagedFunctionSessionState.ACTIVE;
            } else {
                actions.add("resume-new");
                replacementState = ManagedFunctionSessionState.ACTIVE;
            }
            return view(command.providerSessionId(), ManagedFunctionSessionState.ACTIVE, command.desiredExpiresAt());
        }

        @Override
        public ManagedFunctionSessionView terminate(ManagedFunctionSessionCommand command) {
            if ("old-session".equals(command.providerSessionId())) {
                actions.add("terminate-old");
                oldTerminated = true;
                oldState = ManagedFunctionSessionState.TERMINATED;
            } else {
                actions.add("terminate-new");
                if (terminateReplacementUnknown) {
                    return view(command.providerSessionId(), ManagedFunctionSessionState.UNKNOWN,
                            command.desiredExpiresAt());
                }
                replacementState = ManagedFunctionSessionState.TERMINATED;
            }
            return view(command.providerSessionId(), ManagedFunctionSessionState.TERMINATED, command.desiredExpiresAt());
        }

        private static ManagedFunctionSessionView view(
                String sessionId,
                ManagedFunctionSessionState state,
                Instant expiresAt
        ) {
            return new ManagedFunctionSessionView(
                    sessionId, state, NOW, NOW, expiresAt, Duration.ofMinutes(30),
                    "old-session".equals(sessionId) ? "container-old" : "container-new", "request-1");
        }
    }
}
