package io.saasforge.sandbox.application.config;

import io.saasforge.metadata.MetadataScope;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class SandboxConfigurationDigestsTest {
    @Test void targetAppOwnershipIsPartOfTheNativeDigest() {
        var appA = SandboxConfigurationDigests.profileDigest(MetadataScope.APP,21L,"profile",3,600,false,true);
        var appB = SandboxConfigurationDigests.profileDigest(MetadataScope.APP,22L,"profile",3,600,false,true);
        assertThat(appA).isEqualTo("sha256:4edff06b5bb15d3d67a1885d87b7ddc6d7ec325a34529f40e2d8d05305223bd1");
        assertThat(appB).isNotEqualTo(appA);
        assertThat(SandboxConfigurationDigests.profileDigest(MetadataScope.GLOBAL,null,"profile",3,600,false,true))
                .isNotEqualTo(appA);
        assertThat(SandboxConfigurationDigests.profileDigest(MetadataScope.APP,21L,"profile",3,600,true,true))
                .isNotEqualTo(appA);
    }
}
