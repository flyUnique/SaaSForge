package io.saasforge.sandbox.e2b;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class E2bSessionMaterialCodecTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);
    private static final String BINDING_DIGEST = "sha256:" + "a".repeat(64);
    private final E2bSessionMaterialCodec codec =
            new E2bSessionMaterialCodec(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build());

    @Test
    void createAndConnectReturnBoundRedactedReplaceableSessionMaterial() {
        Instant expiry = Instant.parse("2026-09-12T00:00:00Z");
        SandboxProviderSessionUpdate.Replace update = codec.replace(
                "sandbox-1", "e2b.dev", "envd-test-token", "traffic-test-token",
                expiry, 3L, BINDING_DIGEST, SCOPE, 7001L);

        assertThat(update.toString()).doesNotContain("envd-test-token", "traffic-test-token");

        E2bSessionCredentials credentials = codec.decode(update.material());
        assertThat(credentials.toString()).doesNotContain("envd-test-token", "traffic-test-token");
        assertThat(credentials.use(E2bSessionCredentials.View::sandboxId)).isEqualTo("sandbox-1");
        assertThat(credentials.use(E2bSessionCredentials.View::domain)).isEqualTo("e2b.dev");
        assertThat(credentials.use(E2bSessionCredentials.View::generation)).isEqualTo(3L);
        assertThat(credentials.use(E2bSessionCredentials.View::bindingDigest)).isEqualTo(BINDING_DIGEST);
        assertThat(credentials.use(E2bSessionCredentials.View::envdAccessToken)).isEqualTo("envd-test-token");

        credentials.close();
        update.close();
        assertThatThrownBy(() -> credentials.use(E2bSessionCredentials.View::trafficToken))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> codec.decode(update.material()))
                .isInstanceOf(IllegalStateException.class);
    }
}
