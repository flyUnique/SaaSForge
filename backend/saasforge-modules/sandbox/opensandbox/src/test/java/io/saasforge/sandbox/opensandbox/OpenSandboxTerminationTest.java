package io.saasforge.sandbox.opensandbox;

import com.alibaba.opensandbox.sandbox.domain.exceptions.SandboxApiException;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.opensandbox.OpenSandboxSessionMaterialCodec.OpenSandboxSessionMaterial;
import io.saasforge.sandbox.provider.SandboxProviderEffectRecorder;
import io.saasforge.sandbox.provider.SandboxProviderEffectState;
import io.saasforge.sandbox.provider.SandboxProviderOperationIdentity;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxKillProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeClient;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTransport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenSandboxTerminationTest {
    private static final Instant NOW = Instant.parse("2026-10-16T00:00:00Z");

    @ParameterizedTest
    @ValueSource(ints = {-1, 30, 120})
    void physicalTerminationDoesNotRequireALiveRuntimeEndpoint(int accessSeconds) {
        var fixture = new Fixture(accessSeconds, 20L);

        var result = fixture.provider.kill(fixture.context, fixture.request);

        assertThat(result).isInstanceOfSatisfying(SandboxProviderOperationResult.Completed.class, completed -> {
            assertThat(completed.result()).isInstanceOf(SandboxProviderResultPayload.Empty.class);
            assertThat(completed.sessionUpdate()).isInstanceOf(SandboxProviderSessionUpdate.Clear.class);
        });
        assertThat(fixture.gateway.killedId).isEqualTo("os-1");
        assertThat(fixture.gateway.killCalls).isEqualTo(1);
        assertThat(fixture.runtimeCalls).isEqualTo(accessSeconds > 60 ? 1 : 0);
        assertThat(fixture.effects.current().phase()).isEqualTo(SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED);
    }

    @Test
    void alreadyAbsentPhysicalSandboxConfirmsTermination() {
        var fixture = new Fixture(-1, 20L);
        fixture.gateway.failure = apiFailure(404);

        assertThat(fixture.provider.kill(fixture.context, fixture.request))
                .isInstanceOfSatisfying(SandboxProviderOperationResult.Completed.class,
                        completed -> assertThat(completed.sessionUpdate()).isInstanceOf(SandboxProviderSessionUpdate.Clear.class));
        assertThat(fixture.gateway.killCalls).isEqualTo(1);
    }

    @Test
    void unrelatedNotFoundResponseDoesNotConfirmPhysicalAbsence() {
        var fixture = new Fixture(-1, 20L);
        fixture.gateway.failure = new SandboxApiException("wrong endpoint", null, 404,
                new com.alibaba.opensandbox.sandbox.domain.exceptions.SandboxError("ROUTE_NOT_FOUND", "missing route"));

        assertThat(fixture.provider.kill(fixture.context, fixture.request))
                .isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 500})
    void controlPlaneFailureDoesNotInventSuccessfulTermination(int status) {
        var fixture = new Fixture(-1, 20L);
        fixture.gateway.failure = apiFailure(status);

        assertThat(fixture.provider.kill(fixture.context, fixture.request))
                .isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        assertThat(fixture.effects.current().phase()).isEqualTo(SandboxProviderEffectPhase.CONTROL_PLANE_PENDING);
    }

    @Test
    void expiredMaterialStillRequiresTheTrustedAppBinding() {
        var fixture = new Fixture(-1, 21L);

        assertThatThrownBy(() -> fixture.provider.kill(fixture.context, fixture.request))
                .isInstanceOf(SandboxLeaseLostException.class);
        assertThat(fixture.gateway.killCalls).isZero();
        assertThat(fixture.runtimeCalls).isZero();
    }

    @Test
    void recoveryUsesOnlyExactAbsenceAndNeverResendsPhysicalTermination() {
        var fixture = new Fixture(-1, 20L);
        fixture.gateway.failure = apiFailure(500);
        assertThat(fixture.provider.kill(fixture.context, fixture.request))
                .isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class);
        var current = fixture.effects.current();
        fixture.effects.advance(current.version(), SandboxProviderEffectPhase.RECONCILING, current.providerReferenceDigest());

        fixture.gateway.failure = new SandboxApiException("wrong endpoint", null, 404,
                new com.alibaba.opensandbox.sandbox.domain.exceptions.SandboxError("ROUTE_NOT_FOUND", "missing route"));
        assertThat(fixture.provider.reconcileControl(fixture.context, fixture.request, NOW))
                .hasValueSatisfying(result -> assertThat(result)
                        .isInstanceOf(SandboxProviderOperationResult.AcceptanceUnknown.class));
        fixture.gateway.failure = apiFailure(404);
        assertThat(fixture.provider.reconcileControl(fixture.context, fixture.request, NOW))
                .hasValueSatisfying(result -> assertThat(result).isInstanceOfSatisfying(
                        SandboxProviderOperationResult.Completed.class,
                        completed -> assertThat(completed.sessionUpdate()).isInstanceOf(SandboxProviderSessionUpdate.Clear.class)));
        assertThat(fixture.gateway.inspectedId).isEqualTo("os-1");
        assertThat(fixture.gateway.killCalls).isOne();
        assertThat(fixture.runtimeCalls).isZero();
    }

    private static SandboxApiException apiFailure(int status) {
        return new SandboxApiException("control failure", null, status,
                new com.alibaba.opensandbox.sandbox.domain.exceptions.SandboxError(
                        status == 404 ? "DOCKER::SANDBOX_NOT_FOUND" : "TEST_CONTROL_FAILURE", "test failure"));
    }

    private static final class Fixture {
        private final RecordingGateway gateway = new RecordingGateway();
        private final Effects effects = new Effects();
        private final OpenSandboxSandboxProvider provider;
        private final SandboxProviderRequestContext context;
        private final SandboxKillProviderRequest request = new SandboxKillProviderRequest(
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference("os-1"));
        private int runtimeCalls;

        private Fixture(int accessSeconds, Long sessionAppId) {
            var json = new tools.jackson.databind.json.JsonMapper();
            var tags = new OpenSandboxMetadataTagCodec();
            var codec = new OpenSandboxSessionMaterialCodec(json);
            SandboxFunctionRuntimeClient runtime = new SandboxFunctionRuntimeClient() {
                @Override
                public SandboxProviderOperationResult execute(SandboxProviderRequestContext requestContext,
                        io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest providerRequest,
                        SandboxFunctionRuntimeTransport transport) {
                    runtimeCalls++;
                    return new SandboxProviderOperationResult.Completed(new SandboxProviderResultPayload.Empty(),
                            new SandboxProviderReceipt("runtime-kill", NOW), new SandboxProviderSessionUpdate.Unchanged());
                }

                @Override
                public io.saasforge.sandbox.provider.SandboxProviderHealth health(
                        io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope,
                        io.saasforge.sandbox.provider.SandboxPreparedProviderBinding binding,
                        SandboxFunctionRuntimeTransport transport) {
                    throw new AssertionError("termination must not require runtime health");
                }
            };
            var bindings = new OpenSandboxProviderBindingCodec(json, tags, OpenSandboxTestFixtures.credentialDeriver());
            provider = new OpenSandboxSandboxProvider(bindings, tags,
                    new OpenSandboxSdkAdapter((scope, binding, purpose) -> gateway),
                    new OpenSandboxRuntimeEndpointResolver(), codec, runtime, Optional.empty(), Clock.fixed(NOW, ZoneOffset.UTC));
            var preparation = new SandboxProviderPreparationContext(OpenSandboxTestFixtures.scope(), 30L, 40L,
                    "sha256:" + "a".repeat(64), "create-30", NOW, NOW.plusSeconds(60),
                    "{\"apiBaseUri\":\"http://127.0.0.1:18088\",\"authMode\":\"NONE\",\"runtimeProfile\":\"local-docker\","
                            + "\"runtimeImageDigest\":\"sha256:" + "c".repeat(64) + "\",\"runtimePort\":\"8080\",\"namespace\":\"local\"}");
            var binding = provider.prepareCreateBinding(preparation, new SandboxCreateProviderRequest(30L,
                    "sha256:" + "d".repeat(64), "sha256:" + "e".repeat(64), Duration.ofMinutes(5)));
            var material = codec.encode(new OpenSandboxSessionMaterial("os-1", URI.create("http://127.0.0.1:18089"),
                    Map.of(), "local-test-runtime-token", "Running", 1L, NOW.plusSeconds(accessSeconds),
                    NOW.plusSeconds(accessSeconds), "runtime-30",
                    bindings.decode(binding, OpenSandboxTestFixtures.scope(), 30L).bindingDigest(), 10L, sessionAppId, 30L));
            context = new SandboxProviderRequestContext(OpenSandboxTestFixtures.scope(),
                    new SandboxProviderOperationIdentity(40L, SandboxOperationType.SANDBOX_KILL, 30L,
                            "kill-30", "sha256:" + "f".repeat(64)),
                    "sha256:" + "d".repeat(64), "sha256:" + "e".repeat(64), binding, effects,
                    Optional.of(material), Optional.empty(), "lease-30", 7L, NOW, NOW.plusSeconds(60));
        }
    }

    private static final class RecordingGateway implements OpenSandboxSdkAdapter.Gateway {
        private String killedId;
        private String inspectedId;
        private int killCalls;
        private RuntimeException failure;

        @Override
        public OpenSandboxSdkAdapter.RemoteSandbox create(OpenSandboxProviderBindingCodec.OpenSandboxBinding binding,
                OpenSandboxSdkAdapter.CreateSpec spec) {
            throw new AssertionError("termination must not create another sandbox");
        }

        @Override
        public java.util.List<OpenSandboxSdkAdapter.RemoteSandbox> list(Map<String, String> metadata) {
            throw new AssertionError("termination must use the trusted physical identity");
        }

        @Override
        public OpenSandboxSdkAdapter.RemoteSandbox inspect(String sandboxId) {
            inspectedId = sandboxId;
            if (failure != null) throw failure;
            throw new AssertionError("fixture must provide the control readback result");
        }

        @Override
        public void kill(String sandboxId) {
            killedId = sandboxId;
            killCalls++;
            if (failure != null) throw failure;
        }
    }

    private static final class Effects implements SandboxProviderEffectRecorder {
        private SandboxProviderEffectState state = SandboxProviderEffectState.initial();

        @Override
        public SandboxProviderEffectState current() { return state; }

        @Override
        public SandboxProviderEffectState advance(long expectedVersion, SandboxProviderEffectPhase phase, String digest) {
            assertThat(state.version()).isEqualTo(expectedVersion);
            state = state.advance(phase, digest);
            return state;
        }
    }
}
