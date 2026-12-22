package io.saasforge.sandbox.cloudfunction;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionRoutingType;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CloudFunctionSessionMaterialCodecTest {

    private static final String DIGEST = "sha256:" + "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-09-12T00:00:00Z");

    @Test
    void roundTripsV2AndRejectsWrongBindingOrFence() {
        CloudFunctionSessionMaterialCodec codec = new CloudFunctionSessionMaterialCodec(
                new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build());
        CloudFunctionSessionMaterial source = new CloudFunctionSessionMaterial(
                "lpx-ABCDEFGHIJKLMNOPQRSTUVWX234567",
                ManagedFunctionPlatform.ALIYUN_FC,
                "cloud-runtime",
                "route-binding-v2",
                ManagedFunctionSessionRoutingType.HEADER,
                "X-Sandbox-Session",
                "lpx-ABCDEFGHIJKLMNOPQRSTUVWX234567",
                "persistent-workspace",
                2L,
                7L,
                NOW,
                NOW.plus(Duration.ofHours(24)),
                NOW.plus(Duration.ofMinutes(30)),
                "ACTIVE",
                "runtime-instance-1",
                "sha256:" + "b".repeat(64),
                DIGEST,
                10L,
                42L,
                100L);

        SandboxProviderSessionMaterial encoded = codec.encode(source);
        CloudFunctionSessionMaterial decoded = codec.decode(encoded);

        assertThat(encoded.format()).isEqualTo("cloud-function-session-v2");
        assertThat(decoded).isEqualTo(source);
        decoded.requireBinding(DIGEST, new SandboxRuntimeScope(10L, 42L), 100L, 7L);
        assertThatThrownBy(() -> decoded.requireBinding(
                "sha256:" + "b".repeat(64), new SandboxRuntimeScope(10L, 42L), 100L, 7L))
                .isInstanceOf(SandboxLeaseLostException.class);
        assertThatThrownBy(() -> decoded.requireBinding(
                DIGEST, new SandboxRuntimeScope(10L, 42L), 100L, 6L))
                .isInstanceOf(SandboxLeaseLostException.class);
        assertThat(decoded.toString()).doesNotContain(source.providerSessionId(), source.affinityValue());
    }
}
