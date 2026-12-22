package io.saasforge.sandbox.sessionruntime;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTestFixtures.PROFILE_DIGEST;
import static io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTestFixtures.TEMPLATE_DIGEST;
import static io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTestFixtures.context;
import static io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTestFixtures.digest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxFunctionRuntimeClientTest {

    @Test
    void recordsDataPlaneBoundariesAroundAValidatedExchange() {
        var codec = new SandboxFunctionRuntimeCodec(new tools.jackson.databind.json.JsonMapper());
        var client = new DefaultSandboxFunctionRuntimeClient(codec);
        var context = context(SandboxOperationType.SANDBOX_CREATE);
        var request = new SandboxCreateProviderRequest(
                7001L,
                TEMPLATE_DIGEST,
                PROFILE_DIGEST,
                Duration.ofMinutes(30));
        var captured = new AtomicReference<SandboxFunctionRuntimeCall>();
        var transport = new SandboxFunctionRuntimeTransport() {
            @Override
            public SandboxFunctionRuntimeExchange exchange(SandboxFunctionRuntimeCall call) {
                captured.set(call);
                return new SandboxFunctionRuntimeExchange(
                        200,
                        succeededResponse(),
                        URI.create("https://runtime.example/operations"));
            }

            @Override
            public String endpointBindingDigest() {
                return digest('e');
            }
        };

        SandboxProviderOperationResult result = client.execute(context, request, transport);

        assertThat(result).isInstanceOf(SandboxProviderOperationResult.Completed.class);
        assertThat(captured.get().deadline()).isEqualTo(context.deadline());
        assertThat(context.effectRecorder().current().phase())
                .isEqualTo(SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED);
        assertThat(context.effectRecorder().current().providerReferenceDigest()).isEqualTo(digest('e'));
    }

    @Test
    void invalidRequestDoesNotClaimThatTheDataPlaneWasContacted() {
        var client = new DefaultSandboxFunctionRuntimeClient(
                new SandboxFunctionRuntimeCodec(new tools.jackson.databind.json.JsonMapper()));
        var context = context(SandboxOperationType.FILE_STAT);
        var request = new SandboxCreateProviderRequest(
                7001L,
                TEMPLATE_DIGEST,
                PROFILE_DIGEST,
                Duration.ofMinutes(30));

        assertThatThrownBy(() -> client.execute(context, request, new SandboxFunctionRuntimeTransport() {
            @Override
            public SandboxFunctionRuntimeExchange exchange(SandboxFunctionRuntimeCall call) {
                throw new AssertionError("transport must not be called");
            }

            @Override
            public String endpointBindingDigest() {
                return digest('e');
            }
        })).hasMessageContaining("operation type");

        assertThat(context.effectRecorder().current().phase())
                .isEqualTo(SandboxProviderEffectPhase.NOT_STARTED);
    }

    private static byte[] succeededResponse() {
        return ("""
                {"schemaVersion":"sandbox-function-v1","operationId":"9001",\
                "requestId":"sandbox-request-9001","status":"SUCCEEDED",\
                "receipt":{"providerRequestId":"runtime-9001","acceptedAt":"2026-09-11T12:00:01Z"},\
                "result":{"logicalSandboxId":"7001","reference":"session-7001",\
                "providerScopeTag":"provider-scope-tag-7001","status":"RUNNING"}}
                """).getBytes(StandardCharsets.UTF_8);
    }
}
