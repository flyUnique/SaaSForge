package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.provider.SandboxContentDigests;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class E2bGuardResourceContractTest {
    @Test
    void packagedTrustedGuardIsPresentAndMatchesPinnedManifest() throws Exception {
        try (var input = getClass().getResourceAsStream("/e2b/helpers/manifest.sha256")) {
            assertThat(input).as("trusted helper manifest must be packaged in the runtime JAR").isNotNull();
            String manifest = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            assertThat(manifest.lines().filter(line -> !line.isBlank())).hasSize(10);
            for (String line : manifest.lines().filter(value -> !value.isBlank()).toList()) {
                String[] parts = line.split("  ", 2);
                assertThat(parts).hasSize(2);
                try (var resource = getClass().getResourceAsStream("/e2b/helpers/" + parts[1])) {
                    assertThat(resource).as(parts[1]).isNotNull();
                    assertThat(SandboxContentDigests.sha256(resource.readAllBytes())).isEqualTo("sha256:" + parts[0]);
                }
            }
        }
    }
}
