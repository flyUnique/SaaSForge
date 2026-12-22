package io.saasforge.managedfunction.autoconfigure;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ManagedFunctionEnvironmentTemplateTest {

    @Test
    void managedFunctionRouteBootstrapExamplesUseGlobalDefaults() throws IOException {
        Path repoRoot = repoRoot();

        assertThat(read(repoRoot.resolve("config/env/.env.test.example")))
                .contains("\"[external.site-operation]\":{\"route-config-version\":\"v1\"")
                .doesNotContain("MANAGED_FUNCTION_BOOTSTRAP_APP_ID");
        assertThat(read(repoRoot.resolve("config/env/.env.prod.example")))
                .contains("\"[external.site-operation]\":{\"route-config-version\":\"v1\"")
                .doesNotContain("MANAGED_FUNCTION_BOOTSTRAP_APP_ID");
        assertThat(read(repoRoot.resolve("docs/scope/environment-variables.md")))
                .contains("\"platform\":\"GENERIC\"")
                .contains("\"session-routing-type\":\"NONE\"");
        assertThat(read(repoRoot.resolve("config/env/.env.local.example")))
                .doesNotContain("MANAGED_FUNCTION_BOOTSTRAP_APP_ID");
    }

    @Test
    void localServiceScriptDoesNotRequireManagedFunctionBootstrapAppId() throws IOException {
        String script = read(repoRoot().resolve("scripts/local-test-service.sh"));

        assertThat(script).doesNotContain("MANAGED_FUNCTION_BOOTSTRAP_APP_ID");
    }

    private static Path repoRoot() {
        Path current = Path.of("").toAbsolutePath();
        while (current != null && !Files.exists(current.resolve("scripts/local-test-service.sh"))) {
            current = current.getParent();
        }
        assertThat(current).as("repository root").isNotNull();
        return current;
    }

    private static String read(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

}
