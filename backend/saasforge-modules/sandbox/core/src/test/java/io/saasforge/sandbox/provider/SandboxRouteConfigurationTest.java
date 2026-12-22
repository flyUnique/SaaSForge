package io.saasforge.sandbox.provider;

import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxRouteConfigurationTest {
    @Test
    void rejectsCredentialsHeadersAndPolicyInEditableRouteSnapshot() {
        for (String snapshot : new String[]{"[]", "{\"functionCode\":4}", "{\"token\":\"secret\"}",
                "{\"headers\":{\"Authorization\":\"secret\"}}", "{\"executionPolicy\":{\"networkAllowed\":true}}"}) {
            assertThatThrownBy(() -> SandboxRouteConfiguration.parse(snapshot, Set.of("functionCode"), false))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void validatesPinnedPolicyAndDefaultsLegacySnapshotToRestricted() {
        assertThat(SandboxExecutionPolicy.fromSnapshot("{}")).isEqualTo(SandboxExecutionPolicy.restricted());
        assertThat(SandboxRouteConfiguration.parse(new SandboxExecutionPolicy(true, false)
                .pinTo("{\"functionCode\":\"worker\"}"), Set.of("functionCode"), true)).containsEntry("functionCode", "worker");
        assertThatThrownBy(() -> SandboxExecutionPolicy.fromSnapshot("{\"executionPolicy\":{\"networkAllowed\":\"true\"}}"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
