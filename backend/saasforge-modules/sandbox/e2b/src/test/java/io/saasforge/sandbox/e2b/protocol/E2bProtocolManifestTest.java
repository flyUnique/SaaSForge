package io.saasforge.sandbox.e2b.protocol;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class E2bProtocolManifestTest {

    @Test
    void locksEveryReviewedE2bInput() {
        E2bProtocolManifest manifest = E2bProtocolManifest.current();

        assertThat(manifest.e2bCommit()).isEqualTo("587c15fffb2867ff1a66e1b267834e667da304f5");
        assertThat(manifest.infraCommit()).isEqualTo("e19a12b8fc5d318c6e88a8edba0a94d1f153a841");
        assertThat(manifest.controlOpenApiBlob()).isEqualTo("6ddde58ad77840174566d871b84b3230e296567a");
        assertThat(manifest.envdOpenApiBlob()).isEqualTo("a6c0500090e9018f8125b179b6704d7b5af92f4c");
        assertThat(manifest.processProtoBlob()).isEqualTo("99376a0e378e0aa2e959dbbf00a73c36d88fadb4");
        assertThat(manifest.filesystemProtoBlob()).isEqualTo("7c4c43174c6f75fa15773c2d7d3cacf72a307a04");
        assertThat(manifest.protocolVersion()).isEqualTo("e2b-587c15fffb2867ff1a66e1b267834e667da304f5");
        assertThat(manifest.verifyClasspathResources())
                .as("mismatches: %s", manifest.classpathResourceMismatches())
                .isTrue();
    }
}
