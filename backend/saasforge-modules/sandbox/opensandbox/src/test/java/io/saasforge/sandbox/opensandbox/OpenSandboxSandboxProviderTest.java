package io.saasforge.sandbox.opensandbox;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.sandbox.adapter.asynctask.SandboxOperationAsyncJobHandler;
import io.saasforge.sandbox.application.SandboxOperationAcceptanceService;
import io.saasforge.sandbox.application.SandboxOperationResultCodec;
import io.saasforge.sandbox.application.SandboxProviderBindingPreparationService;
import io.saasforge.sandbox.application.SandboxProviderOperationCompletion;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationOrigin;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.port.SandboxEventRepository;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxMetrics;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxOperationResultRepository;
import io.saasforge.sandbox.port.SandboxPortLeaseRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.port.SandboxProtectedProviderBinding;
import io.saasforge.sandbox.port.SandboxProtectedProviderSession;
import io.saasforge.sandbox.port.SandboxProviderBindingProtector;
import io.saasforge.sandbox.port.SandboxProviderSessionProtector;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderEffectRecorder;
import io.saasforge.sandbox.provider.SandboxProviderEffectState;
import io.saasforge.sandbox.provider.SandboxProviderOperationIdentity;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortExposeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortPolicy;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceSelector;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderPortTarget;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderSnapshotReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRestoreRequest;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxRecoveryMetadataCodec;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeClient;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTransport;
import io.saasforge.usage.port.UsageRecorder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OpenSandboxSandboxProviderTest {

    private static final Instant NOW = Instant.parse("2026-09-11T00:00:00Z");

    @ParameterizedTest
    @ValueSource(strings = {"missing", "request", "binding", "scope", "exact"})
    void restoreRecoveryRequiresObservedOriginalAttemptMetadata(String evidence) {
        var tags = new OpenSandboxMetadataTagCodec();
        var gateway = new RecordingGateway();
        var runtime = new CapturingRuntimeClient();
        var provider = new OpenSandboxSandboxProvider(new OpenSandboxProviderBindingCodec(
                new JsonMapper(), tags, OpenSandboxTestFixtures.credentialDeriver()),
                tags, new OpenSandboxSdkAdapter((scope, binding, purpose) -> gateway),
                new OpenSandboxRuntimeEndpointResolver(), new OpenSandboxSessionMaterialCodec(new JsonMapper()),
                runtime, Optional.empty(), Clock.fixed(NOW, ZoneOffset.UTC));
        var prepared = provider.prepareCreateBinding(preparation(), createRequest());
        var attempt = new SandboxProviderResourceAttempt(
                SandboxProviderResourceAttemptKind.SNAPSHOT_REPLACEMENT,
                40L, SandboxOperationType.SNAPSHOT_RESTORE, "sha256:" + "f".repeat(64));
        var observed = new HashMap<>(new SandboxRecoveryMetadataCodec().metadata(
                prepared.providerScopeTag(), "30.40", attempt.canonicalRequestDigest(), prepared.digest()));
        if (evidence.equals("missing")) observed.remove("saasforge.attempt");
        else if (!evidence.equals("exact")) observed.put("saasforge." + evidence, "different");
        gateway.observed = observed;
        gateway.lookupMatches = 1;
        var request = new SandboxProviderListRequest(List.of(
                new SandboxProviderInstanceSelector(
                        30L, Optional.of(new SandboxProviderInstanceReference("os-1")),
                        prepared.providerScopeTag(), Optional.of(attempt))));

        var recovered = recoverThroughNormalHandler(provider, prepared);
        assertThat(recovered).isInstanceOf(evidence.equals("exact")
                ? SandboxProviderOperationResult.Completed.class : SandboxProviderOperationResult.AcceptanceUnknown.class);
        var result = provider.list(context(prepared, SandboxOperationType.SANDBOX_LIST, Optional.empty()), request);

        if (evidence.equals("exact")) {
            assertThat(result).singleElement().satisfies(view -> assertThat(view.resourceAttempt()).contains(attempt));
        } else {
            assertThat(result).isEmpty();
        }
        assertThat(gateway.created).isFalse();
        assertThat(runtime.lastRequest).isNull();
    }

    @Test
    void routeDescriptorDefaultsLocalControlPlaneToNoAuth() {
        var tags = new OpenSandboxMetadataTagCodec();
        var provider = new OpenSandboxSandboxProvider(new OpenSandboxProviderBindingCodec(
                new tools.jackson.databind.json.JsonMapper(), tags, OpenSandboxTestFixtures.credentialDeriver()),
                tags, new OpenSandboxSdkAdapter((scope, binding, purpose) -> new RecordingGateway()),
                new OpenSandboxRuntimeEndpointResolver(), new OpenSandboxSessionMaterialCodec(new tools.jackson.databind.json.JsonMapper()),
                new SuccessfulRuntimeClient(), Optional.empty(), Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(provider.routeFields()).filteredOn(field -> field.name().equals("authMode"))
                .singleElement().satisfies(field -> {
                    assertThat(field.required()).isTrue();
                    assertThat(field.options()).containsExactly("NONE", "API_KEY");
                });
        assertThat(provider.routeFields()).filteredOn(field -> field.name().equals("credentialRef"))
                .singleElement().extracting(io.saasforge.sandbox.provider.SandboxProvider.RouteField::required)
                .isEqualTo(false);
        assertThat(provider.initialRouteSnapshot()).isEqualTo("{\"authMode\":\"NONE\"}");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void explicitCreateRecoveryOnlyQueriesEvenWithoutAnEffectRecord(int matches) {
        var tags = new OpenSandboxMetadataTagCodec();
        var gateway = new RecordingGateway();
        gateway.lookupMatches = matches;
        var runtime = new CapturingRuntimeClient();
        var provider = new OpenSandboxSandboxProvider(new OpenSandboxProviderBindingCodec(
                new tools.jackson.databind.json.JsonMapper(), tags, OpenSandboxTestFixtures.credentialDeriver()),
                tags, new OpenSandboxSdkAdapter((scope, binding, purpose) -> gateway),
                new OpenSandboxRuntimeEndpointResolver(), new OpenSandboxSessionMaterialCodec(new tools.jackson.databind.json.JsonMapper()),
                runtime, Optional.empty(), Clock.fixed(NOW, ZoneOffset.UTC));
        var context = context(provider.prepareCreateBinding(preparation(), createRequest()));

        var result = provider.reconcileCreate(context, createRequest());

        assertThat(gateway.created).isFalse();
        assertThat(gateway.lookupCalls).isEqualTo(1);
        if (matches == 1) {
            assertThat(result).isInstanceOfSatisfying(SandboxProviderOperationResult.Completed.class,
                    completed -> assertThat(completed.sessionUpdate()).isInstanceOf(SandboxProviderSessionUpdate.Replace.class));
        } else {
            assertThat(result).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
            assertThat(runtime.lastRequest).isNull();
        }
    }

    @ParameterizedTest
    @EnumSource(value = SandboxProviderEffectPhase.class, names = {
            "CONTROL_PLANE_PENDING", "CONTROL_PLANE_CONFIRMED", "DATA_PLANE_PENDING",
            "DATA_PLANE_CONFIRMED", "RECONCILING"})
    void redeliveryRecoversTheOriginalPhysicalCreateAndSessionWithoutCreatingAgain(SandboxProviderEffectPhase phase) {
        var tags = new OpenSandboxMetadataTagCodec();
        var gateway = new RecordingGateway();
        gateway.lookupMatches = 1;
        var runtime = new CapturingRuntimeClient();
        var provider = new OpenSandboxSandboxProvider(new OpenSandboxProviderBindingCodec(
                new tools.jackson.databind.json.JsonMapper(), tags, OpenSandboxTestFixtures.credentialDeriver()),
                tags, new OpenSandboxSdkAdapter((scope, binding, purpose) -> gateway),
                new OpenSandboxRuntimeEndpointResolver(), new OpenSandboxSessionMaterialCodec(new tools.jackson.databind.json.JsonMapper()),
                runtime, Optional.empty(), Clock.fixed(NOW, ZoneOffset.UTC));
        var context = context(provider.prepareCreateBinding(preparation(), createRequest()));
        ((Recorder) context.effectRecorder()).state = new SandboxProviderEffectState(phase, "sha256:" + "1".repeat(64), 3);

        var result = provider.create(context, createRequest());

        assertThat(gateway.created).isFalse();
        assertThat(gateway.lookupCalls).isEqualTo(1);
        assertThat(result).isInstanceOfSatisfying(SandboxProviderOperationResult.Completed.class,
                completed -> assertThat(completed.sessionUpdate()).isInstanceOf(SandboxProviderSessionUpdate.Replace.class));
        assertThat(runtime.lastRequest).isEqualTo(createRequest());
        assertThat(runtime.lastPhase).isEqualTo(SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void redeliveryWithMissingOrAmbiguousPhysicalCreateRemainsUnknown(int matches) {
        var tags = new OpenSandboxMetadataTagCodec();
        var gateway = new RecordingGateway();
        gateway.lookupMatches = matches;
        var runtime = new CapturingRuntimeClient();
        var provider = new OpenSandboxSandboxProvider(new OpenSandboxProviderBindingCodec(
                new tools.jackson.databind.json.JsonMapper(), tags, OpenSandboxTestFixtures.credentialDeriver()),
                tags, new OpenSandboxSdkAdapter((scope, binding, purpose) -> gateway),
                new OpenSandboxRuntimeEndpointResolver(), new OpenSandboxSessionMaterialCodec(new tools.jackson.databind.json.JsonMapper()),
                runtime, Optional.empty(), Clock.fixed(NOW, ZoneOffset.UTC));
        var context = context(provider.prepareCreateBinding(preparation(), createRequest()));
        ((Recorder) context.effectRecorder()).state = new SandboxProviderEffectState(
                SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED, "sha256:" + "1".repeat(64), 3);

        assertThat(provider.create(context, createRequest())).isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        assertThat(gateway.created).isFalse();
        assertThat(gateway.signedEndpointCalls).isZero();
        assertThat(runtime.lastRequest).isNull();
    }

    @Test
    void createCombinesSdkLifecycleWithFullSessionRuntimeAndOwnsSessionMaterial() {
        var tags = new OpenSandboxMetadataTagCodec();
        var bindings = new OpenSandboxProviderBindingCodec(
                new tools.jackson.databind.json.JsonMapper(), tags, OpenSandboxTestFixtures.credentialDeriver());
        RecordingGateway gateway = new RecordingGateway();
        var adapter = new OpenSandboxSdkAdapter((scope, binding, purpose) -> gateway);
        SandboxFunctionRuntimeClient runtime = new SuccessfulRuntimeClient();
        var provider = new OpenSandboxSandboxProvider(
                bindings,
                tags,
                adapter,
                new OpenSandboxRuntimeEndpointResolver(),
                new OpenSandboxSessionMaterialCodec(new tools.jackson.databind.json.JsonMapper()),
                runtime,
                Optional.empty(),
                Clock.fixed(NOW, ZoneOffset.UTC));
        SandboxCreateProviderRequest request = createRequest();
        SandboxPreparedProviderBinding prepared = provider.prepareCreateBinding(preparation(), request);

        SandboxProviderOperationResult result = provider.create(context(prepared), request);

        assertThat(provider.conformanceDeclaration().completeBaselineDeclared()).isTrue();
        assertThat(result).isInstanceOfSatisfying(SandboxProviderOperationResult.Completed.class, completed -> {
            assertThat(completed.result()).isInstanceOfSatisfying(SandboxProviderInstanceView.class, view -> {
                assertThat(view.reference().value()).isEqualTo("os-1");
                assertThat(view.logicalSandboxId()).isEqualTo(30L);
            });
            assertThat(completed.sessionUpdate()).isInstanceOfSatisfying(
                    SandboxProviderSessionUpdate.Replace.class,
                    update -> assertThat(update.material().format()).isEqualTo("opensandbox-session-v1"));
        });
        assertThat(gateway.created).isTrue();
        assertThat(gateway.signedEndpointCalls).isEqualTo(1);
    }

    @Test
    void exposeTranslatesPhysicalInstanceReferenceToRuntimeSessionReference() {
        var tags = new OpenSandboxMetadataTagCodec();
        var bindings = new OpenSandboxProviderBindingCodec(
                new tools.jackson.databind.json.JsonMapper(), tags, OpenSandboxTestFixtures.credentialDeriver());
        RecordingGateway gateway = new RecordingGateway();
        CapturingRuntimeClient runtime = new CapturingRuntimeClient();
        var provider = new OpenSandboxSandboxProvider(
                bindings,
                tags,
                new OpenSandboxSdkAdapter((scope, binding, purpose) -> gateway),
                new OpenSandboxRuntimeEndpointResolver(),
                new OpenSandboxSessionMaterialCodec(new tools.jackson.databind.json.JsonMapper()),
                runtime,
                Optional.empty(),
                Clock.fixed(NOW, ZoneOffset.UTC));
        SandboxPreparedProviderBinding prepared = provider.prepareCreateBinding(preparation(), createRequest());
        SandboxProviderOperationResult.Completed created = (SandboxProviderOperationResult.Completed) provider.create(
                context(prepared), createRequest());
        SandboxProviderSessionMaterial material = ((SandboxProviderSessionUpdate.Replace) created.sessionUpdate()).material();

        provider.expose(
                context(prepared, SandboxOperationType.PORT_EXPOSE, Optional.of(material)),
                new SandboxPortExposeRequest(
                        new SandboxProviderPortTarget(
                                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                                        "os-1"),
                                8080,
                                "http"),
                        new SandboxPortPolicy(false, Duration.ofMinutes(5), List.of())));

        assertThat(runtime.lastRequest).isInstanceOfSatisfying(SandboxPortExposeRequest.class, request ->
                assertThat(request.target().instance().value()).isEqualTo("cf-session-30"));
    }

    @Test
    void renewKeepsLogicalExpirySeparateFromThePhysicalOpenSandboxTimeout() {
        var tags = new OpenSandboxMetadataTagCodec();
        var bindings = new OpenSandboxProviderBindingCodec(
                new tools.jackson.databind.json.JsonMapper(), tags, OpenSandboxTestFixtures.credentialDeriver());
        RecordingGateway gateway = new RecordingGateway();
        var provider = new OpenSandboxSandboxProvider(
                bindings,
                tags,
                new OpenSandboxSdkAdapter((scope, binding, purpose) -> gateway),
                new OpenSandboxRuntimeEndpointResolver(),
                new OpenSandboxSessionMaterialCodec(new tools.jackson.databind.json.JsonMapper()),
                new SuccessfulRuntimeClient(),
                Optional.empty(),
                Clock.fixed(NOW, ZoneOffset.UTC));
        SandboxPreparedProviderBinding prepared = provider.prepareCreateBinding(preparation(), createRequest());
        SandboxProviderOperationResult.Completed created = (SandboxProviderOperationResult.Completed) provider.create(
                context(prepared), createRequest());
        SandboxProviderSessionMaterial session = ((SandboxProviderSessionUpdate.Replace) created.sessionUpdate()).material();
        Instant logicalExpiry = NOW.plus(Duration.ofDays(30));

        SandboxProviderOperationResult.Completed result = (SandboxProviderOperationResult.Completed) provider.renew(
                context(prepared, SandboxOperationType.SANDBOX_RENEW, Optional.of(session)),
                new SandboxRenewProviderRequest(
                        new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                                "os-1"),
                        logicalExpiry));

        SandboxProviderInstanceView view = (SandboxProviderInstanceView) result.result();
        assertThat(view.expiresAt()).contains(logicalExpiry);
        assertThat(view.physicalExpiresAt()).contains(NOW.plus(Duration.ofHours(24)));
    }

    private static SandboxProviderPreparationContext preparation() {
        return new SandboxProviderPreparationContext(
                OpenSandboxTestFixtures.scope(),
                30L,
                40L,
                "sha256:" + "a".repeat(64),
                "create-30",
                NOW,
                NOW.plusSeconds(60),
                "{"
                        + "\"apiBaseUri\":\"https://server.local\","
                        + "\"authMode\":\"API_KEY\","
                        + "\"credentialRef\":\"credential-ref\","
                        + "\"runtimeProfile\":\"local-docker\","
                        + "\"runtimeImageDigest\":\"sha256:" + "c".repeat(64) + "\","
                        + "\"runtimePort\":\"8080\","
                        + "\"namespace\":\"local\"}");
    }

    private static SandboxProviderOperationResult recoverThroughNormalHandler(
            OpenSandboxSandboxProvider provider, SandboxPreparedProviderBinding prepared) {
        var scope = OpenSandboxTestFixtures.scope();
        var operations = mock(SandboxOperationRepository.class);
        var instances = mock(SandboxInstanceRepository.class);
        var protector = mock(SandboxProviderBindingProtector.class);
        var sessions = mock(SandboxProviderSessionProtector.class);
        var codec = new SandboxProviderRequestCodec(new JsonMapper());
        var operation = SandboxOperation.pending(40L, scope, 30L,
                SandboxOperationType.SNAPSHOT_RESTORE, "sha256:" + "f".repeat(64), "original-restore", NOW.minusSeconds(60));
        operation.recordOrigin(new SandboxOperationOrigin(
                "SYSTEM", null, "owned-fixture:restore-40", "RESTORE_RECOVERY_TEST"));
        operation.markInFlight(NOW.minusSeconds(55), operation.fencingToken());
        operation.markUnknown(NOW.minusSeconds(20), operation.fencingToken(), new SandboxError(
                "SANDBOX_RESTORE_COMPLETION_UNCONFIRMED", SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                "original provider response was lost", false));
        operation.requestReconciliation(NOW.minusSeconds(5));
        var instance = SandboxInstance.reconstitute(
                30L, scope, "TEST", "fixture", "template", 1, "sha256:" + "d".repeat(64),
                "profile", 1, "sha256:" + "e".repeat(64), provider.providerCode(), provider.protocolVersion(),
                "sha256:" + "a".repeat(64), "{}", prepared.format(), "binding-cipher", prepared.digest(), NOW,
                prepared.providerScopeTag(), "os-1", "sha256:" + "b".repeat(64),
                "session-format", "sha256:" + "c".repeat(64), "original-session-cipher", 2L, 7L,
                SandboxInstanceStatus.RUNNING, 7L, NOW.plusSeconds(3600), NOW, NOW);
        when(operations.findByIdForUpdate(scope, 40L)).thenReturn(Optional.of(operation));
        when(operations.updateIfVersionMatches(any(), anyLong())).thenReturn(true);
        var restore = new SandboxSnapshotRestoreRequest(
                new SandboxProviderInstanceReference("os-1"),
                new SandboxProviderSnapshotReference("snapshot-1"), false);
        when(operations.findTypedRequestJson(scope, 40L)).thenReturn(Optional.of(codec.encode(SandboxOperationType.SNAPSHOT_RESTORE, restore)));
        when(instances.findById(scope, 30L)).thenReturn(Optional.of(instance));
        doAnswer(call -> {
            Consumer<SandboxPreparedProviderBinding> action = call.getArgument(4);
            action.accept(prepared);
            return null;
        }).when(protector).use(any(), any(), any(),
                any(SandboxProtectedProviderBinding.class), any());
        doAnswer(call -> {
            assertThat((Long) call.getArgument(3)).isEqualTo(7L);
            Consumer<SandboxProviderSessionMaterial> action = call.getArgument(5);
            action.accept(new SandboxProviderSessionMaterial("session-format", "{}".getBytes(StandardCharsets.UTF_8),
                    "sha256:" + "c".repeat(64), Set.of()));
            return null;
        }).when(sessions).use(any(), any(), any(),
                anyLong(), any(SandboxProtectedProviderSession.class), any());
        when(instances.findByIdForUpdate(scope, 30L)).thenReturn(Optional.of(instance));
        when(instances.updateIfVersionMatches(any(), anyLong())).thenReturn(true);
        var leases = mock(SandboxPortLeaseRepository.class);
        var ids = new AtomicLong(10000);
        var acceptance = spy(new SandboxOperationAcceptanceService(
                instances, mock(SandboxProcessRepository.class), operations,
                mock(SandboxOperationResultRepository.class),
                mock(SandboxEventRepository.class), leases, sessions,
                new SandboxOperationResultCodec(new JsonMapper()),
                ids::incrementAndGet, Clock.fixed(NOW, ZoneOffset.UTC), mock(SandboxMetrics.class),
                mock(UsageRecorder.class)));
        var handler = new SandboxOperationAsyncJobHandler(
                operations, instances, SandboxProviderRegistry.from(List.of(
                        new SandboxProviderBinding(provider.providerCode(), provider.protocolVersion(),
                                provider, provider, provider, provider, provider, provider))),
                mock(SandboxProviderBindingPreparationService.class),
                acceptance, codec, protector, sessions, Clock.fixed(NOW, ZoneOffset.UTC));
        var job = AsyncJob.create(scope.tenantId(), scope.sourceAppId(), 5001L,
                SandboxOperationAsyncJobHandler.JOB_TYPE,
                "sandbox_operation", "40", Map.of("operationId", "40", "reconcile", true), 3, "original-recovery",
                AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(5), "trace", NOW);
        job.markRunning(NOW);
        assertThat(handler.handle(job).succeeded()).isTrue();
        var completion = ArgumentCaptor.forClass(SandboxProviderOperationCompletion.class);
        verify(acceptance).accept(completion.capture());
        assertThat(instance.providerInstanceReference()).contains(restore.instance());
        assertThat(instance.providerSessionVersion()).isEqualTo(2L);
        assertThat(instance.providerSessionFencingToken()).contains(7L);
        assertThat(instance.fencingToken()).isEqualTo(7L);
        assertThat(operation.idempotencyKey()).isEqualTo("original-restore");
        assertThat(operation.status()).isEqualTo(completion.getValue().result() instanceof SandboxProviderOperationResult.Completed
                ? SandboxOperationStatus.SUCCEEDED : SandboxOperationStatus.UNKNOWN);
        verifyNoInteractions(leases);
        return completion.getValue().result();
    }

    private static SandboxCreateProviderRequest createRequest() {
        return new SandboxCreateProviderRequest(
                30L,
                "sha256:" + "d".repeat(64),
                "sha256:" + "e".repeat(64),
                Duration.ofDays(7));
    }

    private static SandboxProviderRequestContext context(SandboxPreparedProviderBinding binding) {
        return context(binding, SandboxOperationType.SANDBOX_CREATE, Optional.empty());
    }

    private static SandboxProviderRequestContext context(
            SandboxPreparedProviderBinding binding,
            SandboxOperationType operationType,
            Optional<SandboxProviderSessionMaterial> material
    ) {
        return new SandboxProviderRequestContext(
                OpenSandboxTestFixtures.scope(),
                new SandboxProviderOperationIdentity(
                        40L,
                        operationType,
                        30L,
                        "create-30",
                        "sha256:" + "f".repeat(64)),
                "sha256:" + "d".repeat(64),
                "sha256:" + "e".repeat(64),
                binding,
                new Recorder(),
                material,
                Optional.empty(),
                "lease-30",
                7L,
                NOW,
                NOW.plusSeconds(60));
    }

    private static final class Recorder implements SandboxProviderEffectRecorder {
        private SandboxProviderEffectState state = SandboxProviderEffectState.initial();

        @Override
        public SandboxProviderEffectState current() {
            return state;
        }

        @Override
        public SandboxProviderEffectState advance(
                long expectedVersion,
                SandboxProviderEffectPhase nextPhase,
                String providerReferenceDigest
        ) {
            assertThat(state.version()).isEqualTo(expectedVersion);
            state = state.advance(nextPhase, providerReferenceDigest);
            return state;
        }
    }

    private static final class RecordingGateway implements OpenSandboxSdkAdapter.Gateway {
        private boolean created;
        private int signedEndpointCalls;
        private int lookupMatches;
        private int lookupCalls;
        private Map<String, String> observed;

        @Override
        public OpenSandboxSdkAdapter.RemoteSandbox inspect(String sandboxId) {
            return new OpenSandboxSdkAdapter.RemoteSandbox(sandboxId, "Running", NOW.plusSeconds(3600),
                    "sha256:" + "c".repeat(64), observed);
        }


        @Override
        public OpenSandboxSdkAdapter.RemoteSandbox create(
                OpenSandboxProviderBindingCodec.OpenSandboxBinding binding,
                OpenSandboxSdkAdapter.CreateSpec spec
        ) {
            created = true;
            return OpenSandboxTestFixtures.remoteSandbox();
        }

        @Override
        public List<OpenSandboxSdkAdapter.RemoteSandbox> list(Map<String, String> metadata) {
            lookupCalls++;
            return java.util.stream.IntStream.range(0, lookupMatches).mapToObj(index ->
                    new OpenSandboxSdkAdapter.RemoteSandbox("os-" + (index + 1), "Running",
                            OpenSandboxTestFixtures.remoteSandbox().expiresAt(), "sha256:" + "c".repeat(64), observed == null ? metadata : observed)).toList();
        }

        @Override
        public OpenSandboxSdkAdapter.RemoteSandbox renew(String sandboxId, Duration ttl) {
            assertThat(ttl).isEqualTo(Duration.ofHours(24));
            return OpenSandboxTestFixtures.remoteSandbox();
        }

        @Override
        public OpenSandboxSdkAdapter.RemoteEndpoint signedEndpoint(String sandboxId, int port, Duration ttl) {
            signedEndpointCalls++;
            return new OpenSandboxSdkAdapter.RemoteEndpoint(
                    URI.create("https://sandbox.local/runtime"),
                    Map.of("X-OpenSandbox-Token", "signed-secret"));
        }
    }

    private static class SuccessfulRuntimeClient implements SandboxFunctionRuntimeClient {
        @Override
        public SandboxProviderOperationResult execute(
                SandboxProviderRequestContext context,
                io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest request,
                SandboxFunctionRuntimeTransport transport
        ) {
            return new SandboxProviderOperationResult.Completed(
                    new SandboxProviderInstanceView(
                            30L,
                            new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                                    "cf-session-30"),
                            context.preparedBinding().providerScopeTag(),
                            SandboxInstanceStatus.RUNNING,
                            Optional.of(NOW.plus(Duration.ofDays(7))),
                            Optional.empty()),
                    new SandboxProviderReceipt("runtime-request", NOW),
                    new SandboxProviderSessionUpdate.Unchanged());
        }

        @Override
        public io.saasforge.sandbox.provider.SandboxProviderHealth health(
                io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope,
                SandboxPreparedProviderBinding binding,
                SandboxFunctionRuntimeTransport transport
        ) {
            return new io.saasforge.sandbox.provider.SandboxProviderHealth(true, "ok");
        }
    }

    private static final class CapturingRuntimeClient extends SuccessfulRuntimeClient {
        private SandboxProviderRequest lastRequest;
        private SandboxProviderEffectPhase lastPhase;

        @Override
        public SandboxProviderOperationResult execute(
                SandboxProviderRequestContext context,
                SandboxProviderRequest request,
                SandboxFunctionRuntimeTransport transport
        ) {
            lastRequest = request;
            lastPhase = context.effectRecorder().current().phase();
            return super.execute(context, request, transport);
        }
    }
}
