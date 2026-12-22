package io.saasforge.sandbox.opensandbox;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OpenSandboxSessionMaterialCodecTest {

    @Test
    void roundTripPreservesEndpointBindingButRedactsSecrets() {
        var codec = new OpenSandboxSessionMaterialCodec(new tools.jackson.databind.json.JsonMapper());
        var original = new OpenSandboxSessionMaterialCodec.OpenSandboxSessionMaterial(
                "os-1",
                URI.create("https://sandbox.local/runtime?signature=secret"),
                Map.of("X-OpenSandbox-Token", "signed-secret"),
                "runtime-secret-0123456789abcdef",
                "Running",
                3L,
                Instant.parse("2026-09-12T00:00:00Z"),
                Instant.parse("2026-09-12T00:00:00Z"),
                "cf-session-30",
                OpenSandboxTestFixtures.binding().bindingDigest(),
                10L,
                20L,
                30L);

        var encoded = codec.encode(original);
        var decoded = codec.decode(encoded);

        assertThat(encoded.format()).isEqualTo("opensandbox-session-v1");
        assertThat(encoded.toString()).doesNotContain("secret");
        assertThat(decoded.toString()).doesNotContain("secret");
        assertThat(decoded.openSandboxId()).isEqualTo("os-1");
        assertThat(decoded.runtimeAccess().bindingDigest()).isEqualTo(original.runtimeAccess().bindingDigest());
    }
}
