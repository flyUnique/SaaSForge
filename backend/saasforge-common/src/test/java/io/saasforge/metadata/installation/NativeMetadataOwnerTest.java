package io.saasforge.metadata.installation;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NativeMetadataOwnerTest {
    @Test
    void forbidsFallbackAndSentinelOwners() {
        assertThatThrownBy(() -> new NativeMetadataOwner(MetadataScope.APP, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NativeMetadataOwner(MetadataScope.TENANT, 21L, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NativeMetadataOwner(MetadataScope.GLOBAL, 21L, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NativeMetadataOwner(MetadataScope.APP, 21L, 11L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void typedOwnerKeepsFlatWireIdentityAndExactLargeIds() throws Exception {
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, 9007199254740993L, 9007199254740995L);
        assertThat(owner.asMetadataOwner()).isEqualTo(io.saasforge.metadata.MetadataOwner.tenant(9007199254740993L, 9007199254740995L));
        var json = new tools.jackson.databind.json.JsonMapper().readTree(new tools.jackson.databind.json.JsonMapper().writeValueAsString(owner));
        assertThat(json.get("scope").asText()).isEqualTo("TENANT");
        assertThat(json.get("appId").isTextual()).isTrue();
        assertThat(json.get("appId").asText()).isEqualTo("9007199254740993");
        assertThat(json.get("tenantId").asText()).isEqualTo("9007199254740995");
        assertThat(json.size()).isEqualTo(3);
        assertThat(new tools.jackson.databind.json.JsonMapper().readValue(json.toString(), NativeMetadataOwner.class)).isEqualTo(owner);
    }

    @Test
    void installationReferenceCannotFakeExecutionIdentityOrAcceptPartialContentDigest() {
        assertThatThrownBy(() -> new NativeInstallationReference(0L, 1L, "a".repeat(64)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NativeInstallationReference(31L, 0L, "a".repeat(64)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NativeInstallationReference(31L, 1L, "a"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
