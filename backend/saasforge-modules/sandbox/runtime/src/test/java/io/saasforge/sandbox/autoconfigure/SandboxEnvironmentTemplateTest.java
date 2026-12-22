package io.saasforge.sandbox.autoconfigure;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class SandboxEnvironmentTemplateTest {

    @Test
    void environmentTemplatesDocumentExplicitSandboxEnablementAndKeyring() throws IOException {
        Path repoRoot = repoRoot();

        assertSandboxEnvironment(read(repoRoot.resolve("config/env/.env.local.example")));
        assertSandboxEnvironment(read(repoRoot.resolve("config/env/.env.test.example")));
        assertSandboxEnvironment(read(repoRoot.resolve("config/env/.env.prod.example")));
    }

    @Test
    void localServiceScriptCarriesSandboxRuntimeEnvironment() throws IOException {
        String script = read(repoRoot().resolve("scripts/local-test-service.sh"));

        assertThat(script)
                .contains("SANDBOX_ENABLED=\"${SANDBOX_ENABLED:-false}\"")
                .contains("SANDBOX_CREDENTIALS_ACTIVE_KEY_VERSION=\"${SANDBOX_CREDENTIALS_ACTIVE_KEY_VERSION:-}\"")
                .contains("SANDBOX_CREDENTIALS_KEYS_BY_VERSION_V1=\"${SANDBOX_CREDENTIALS_KEYS_BY_VERSION_V1:-}\"");

        var exportedVariables = script.lines()
                .map(String::strip)
                .filter(line -> line.startsWith("export "))
                .flatMap(line -> Arrays.stream(line.substring("export ".length()).split("\\s+")))
                .toList();
        assertThat(exportedVariables).contains(
                "SANDBOX_ENABLED",
                "SANDBOX_CREDENTIALS_ACTIVE_KEY_VERSION",
                "SANDBOX_CREDENTIALS_KEYS_BY_VERSION_V1");
    }

    private static void assertSandboxEnvironment(String content) {
        assertThat(content)
                .contains("SANDBOX_ENABLED=false")
                .contains("SANDBOX_CREDENTIALS_ACTIVE_KEY_VERSION=")
                .contains("SANDBOX_CREDENTIALS_KEYS_BY_VERSION_V1=");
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
