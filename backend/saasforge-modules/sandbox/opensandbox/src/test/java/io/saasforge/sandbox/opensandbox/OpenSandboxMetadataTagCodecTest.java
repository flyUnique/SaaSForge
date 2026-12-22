package io.saasforge.sandbox.opensandbox;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OpenSandboxMetadataTagCodecTest {

    @Test
    void metadataUsesPlainSystemIdentityAndReversibleDigestEncoding() {
        var codec = new OpenSandboxMetadataTagCodec();
        var scope = new SandboxRuntimeScope(100L, 200L);
        String digest = "sha256:" + "00".repeat(32);

        String first = codec.scopeTag(scope, 300L);
        String otherApp = codec.scopeTag(new SandboxRuntimeScope(100L, 201L), 300L);
        String otherTenant = codec.scopeTag(new SandboxRuntimeScope(101L, 200L), 300L);
        String attempt = codec.attemptTag(scope, 300L, 400L, digest);

        assertThat(first).isEqualTo("100.200.300");
        assertThat(first).isNotEqualTo(otherApp).isNotEqualTo(otherTenant);
        assertThat(attempt).isEqualTo("300.400");
        assertThat(codec.metadata(first, attempt, digest, digest, digest, "local"))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "saasforge.scope", "100.200.300",
                        "saasforge.attempt", "300.400",
                        "saasforge.request", "sha256-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
                        "saasforge.binding", "sha256-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
                        "saasforge.runtime", "sha256-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
                        "saasforge.namespace", "local"));
    }
}
