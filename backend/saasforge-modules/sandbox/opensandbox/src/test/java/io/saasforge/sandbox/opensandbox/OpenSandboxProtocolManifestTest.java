package io.saasforge.sandbox.opensandbox;

import io.saasforge.sandbox.opensandbox.protocol.OpenSandboxProtocolManifest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OpenSandboxProtocolManifestTest {

    @Test
    void pinnedResourcesMatchReviewedRelease() {
        OpenSandboxProtocolManifest manifest = OpenSandboxProtocolManifest.current();

        assertThat(manifest.serverCommit())
                .isEqualTo("207d94c7dc7735c143856fe5c6538b743e478786");
        assertThat(manifest.sdkVersion()).isEqualTo("1.0.19");
        assertThat(manifest.sdkSha256())
                .isEqualTo("708664ef6852eef4d8eb791f80dee6a8490c4980eac774e5fe2ecd500c56fae0");
        assertThat(manifest.classpathResourceMismatches()).isEmpty();
        assertThat(manifest.execdSupportsPtyResize()).isFalse();
        assertThat(manifest.execdSupportsFileWatch()).isFalse();
        assertThat(manifest.execdSupportsPortProxy()).isFalse();
    }
}
