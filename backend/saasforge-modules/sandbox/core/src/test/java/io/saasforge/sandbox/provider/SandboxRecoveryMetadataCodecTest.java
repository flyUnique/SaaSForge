package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SandboxRecoveryMetadataCodecTest {

    @Test
    void exposesPlainSystemIdentityAndReversibleDigestEncodings() {
        SandboxRecoveryMetadataCodec codec = new SandboxRecoveryMetadataCodec();
        SandboxRuntimeScope scope = new SandboxRuntimeScope(100L, 200L);
        String digest = "sha256:" + "00".repeat(32);

        String scopeTag = codec.scopeTag(scope, 300L);
        String attemptTag = codec.attemptTag(scope, 300L, 400L, digest);

        assertThat(scopeTag).isEqualTo("100.200.300");
        assertThat(attemptTag).isEqualTo("300.400");
        assertThat(codec.metadata(scopeTag, attemptTag, digest, digest))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "saasforge.scope", "100.200.300",
                        "saasforge.attempt", "300.400",
                        "saasforge.request", "sha256-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
                        "saasforge.binding", "sha256-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"));
    }
}
