package io.saasforge.sandbox.cloudfunction;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.application.ManagedFunctionBoundInvocationService;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;
import io.saasforge.managedfunction.application.ManagedFunctionRouteReference;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.port.SandboxProviderCredentialReference;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCall;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ManagedFunctionSandboxRuntimeTransportTest {

    private static final String DIGEST = "sha256:" + "a".repeat(64);

    @Test
    void bindsEveryRuntimeRequestToDurableWorkspaceAndPhysicalSession() throws Exception {
        ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
        ManagedFunctionBoundInvocationService invocations = mock(ManagedFunctionBoundInvocationService.class);
        when(invocations.invoke(any(), any(), any())).thenReturn(
                ManagedFunctionInvokeResult.completed(Map.of("ok", true), "runtime-request"));
        ManagedFunctionTargetSnapshot target = new ManagedFunctionTargetSnapshot(
                "cloud-runtime",
                ManagedFunctionPlatform.ALIYUN_FC,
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
        ManagedFunctionRouteBinding managedFunction = new ManagedFunctionRouteBinding(
                ManagedFunctionRouteReference.app(42L),
                "sandbox.protocol.dispatch",
                "affinity",
                "route-v2",
                target,
                DIGEST);
        CloudFunctionProviderBinding binding = new CloudFunctionProviderBinding(
                managedFunction,
                DIGEST,
                "runtime-token",
                "durable-workspace-v1",
                "scope-tag",
                10L,
                42L,
                7001L);
        SandboxProviderCredentialPort secrets = new SandboxProviderCredentialPort() {
        @Override
        public void validateReference(
            io.saasforge.metadata.MetadataScope routeScope,
            Long sourceAppId,
            String providerCode,
            io.saasforge.sandbox.port.SandboxProviderCredentialReference reference,
            String purpose
    ) {
            throw new AssertionError("Unused test capability: SandboxProviderCredentialPort.validateReference");
        }



            @Override
            public <T> T use(
                    SandboxRuntimeScope scope,
                    String providerCode,
                    SandboxProviderCredentialReference reference,
                    String purpose,
                    Function<byte[], T> action
            ) {
                return action.apply("0123456789abcdef".getBytes(StandardCharsets.UTF_8));
            }
        };
        ManagedFunctionSandboxRuntimeTransport transport = new ManagedFunctionSandboxRuntimeTransport(
                invocations,
                objectMapper,
                secrets,
                new SandboxRuntimeScope(10L, 42L),
                binding,
                "provider-session-2",
                "sha256:" + "b".repeat(64));

        transport.exchange(new SandboxFunctionRuntimeCall(
                "SANDBOX_CREATE",
                "{\"operationId\":\"9001\",\"tenantId\":\"55\",\"sourceAppId\":\"56\",\"payload\":{\"ttlSeconds\":60}}".getBytes(StandardCharsets.UTF_8),
                Instant.parse("2026-09-12T12:00:00Z"),
                DIGEST,
                null));

        ArgumentCaptor<ManagedFunctionInvokeCommand> command = ArgumentCaptor.forClass(
                ManagedFunctionInvokeCommand.class);
        verify(invocations).invoke(any(), command.capture(), any());
        assertThat(command.getValue().tenantId()).isEqualTo("10");
        assertThat(command.getValue().appId()).isEqualTo("42");
        Map<String, Object> payload = objectMapper.convertValue(
                command.getValue().input().get("payload"),
                new TypeReference<>() { });
        assertThat(payload).containsEntry("workspaceBinding", "durable-workspace-v1");
        assertThat(payload).containsEntry(
                "physicalSessionBinding",
                "sha256:" + "b".repeat(64));
    }
}
