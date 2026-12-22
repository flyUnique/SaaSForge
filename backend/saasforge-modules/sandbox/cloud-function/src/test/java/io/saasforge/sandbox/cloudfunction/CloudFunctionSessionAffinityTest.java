package io.saasforge.sandbox.cloudfunction;

import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;
import io.saasforge.managedfunction.application.ManagedFunctionRouteReference;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class CloudFunctionSessionAffinityTest {

    private static final String DIGEST = "sha256:" + "a".repeat(64);

    @Test
    void affinityIsStableAndSeparatedWithoutASecret() {
        CloudFunctionSessionAffinity affinity = new CloudFunctionSessionAffinity();
        SandboxRuntimeScope scope = new SandboxRuntimeScope(10L, 42L);
        SandboxProviderResourceAttempt attempt = new SandboxProviderResourceAttempt(
                SandboxProviderResourceAttemptKind.INITIAL_CREATE,
                9001L,
                SandboxOperationType.SANDBOX_CREATE,
                DIGEST);

        String first = affinity.derive(scope, binding(10L, 42L), 100L, attempt);

        assertThat(first).isEqualTo(affinity.derive(scope, binding(10L, 42L), 100L, attempt));
        assertThat(first).isNotEqualTo(affinity.derive(
                new SandboxRuntimeScope(11L, 43L), binding(11L, 43L), 100L, attempt));
        assertThat(first).matches("^lpx-[A-Z2-7]{32}$");
    }

    private static CloudFunctionProviderBinding binding(Long tenantId, Long sourceAppId) {
        ManagedFunctionTargetSnapshot target = new ManagedFunctionTargetSnapshot(
                "cloud-runtime", ManagedFunctionPlatform.ALIYUN_FC, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 1, true, "primary", "cn-hongkong", "sandbox-runtime", "LATEST",
                URI.create("https://sandbox.example.test/invoke"),
                ManagedFunctionSessionRouting.header("X-Sandbox-Session"), Duration.ofSeconds(30), "routes-v2");
        ManagedFunctionRouteBinding route = new ManagedFunctionRouteBinding(
                ManagedFunctionRouteReference.app(sourceAppId), "sandbox.protocol.dispatch", "cloud-sandbox",
                "routes-v2", target, "route-binding-v2");
        return new CloudFunctionProviderBinding(
                route, DIGEST, "cloud-runtime-auth", "persistent-workspace", "scope-digest",
                tenantId, sourceAppId, 100L);
    }
}
