package io.saasforge.sandbox.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.metadata.SandboxProfile;
import io.saasforge.sandbox.core.metadata.SandboxProviderRoute;
import io.saasforge.sandbox.core.metadata.SandboxTemplate;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;

class SandboxExecutionPolicySnapshotTest {
    @Test
    void pinsEachAppsProfilePolicyAndOverridesUntrustedRoutePolicy() throws Exception {
        for (long appId : new long[]{1L, 2L}) {
            var scope = new SandboxAppMetadataScope(appId);
            var now = Instant.parse("2026-09-07T00:00:00Z");
            String digest = "sha256:" + "a".repeat(64);
            var template = new SandboxTemplate(1L, scope, "base", 1, digest,
                    "{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"GENERIC\"}", true, now);
            var profile = new SandboxProfile(2L, scope, "safe", 1, digest, Duration.ofMinutes(2),
                    appId == 1L, false, true, now);
            var route = new SandboxProviderRoute(3L, scope, "route", 1, scope, "base", 1, digest,
                    "e2b", "sandbox-function-v1", digest,
                    "{\"executionPolicy\":{\"networkAllowed\":true,\"backgroundProcessAllowed\":true}}", true, now);
            var snapshot = new tools.jackson.databind.json.JsonMapper().readTree(SandboxResolvedRoute.from(template, profile, route).providerRouteSnapshot());
            assertThat(snapshot.path("executionPolicy").path("networkAllowed").asBoolean()).isEqualTo(appId == 1L);
            assertThat(snapshot.path("executionPolicy").path("backgroundProcessAllowed").asBoolean()).isFalse();
        }
    }
}
