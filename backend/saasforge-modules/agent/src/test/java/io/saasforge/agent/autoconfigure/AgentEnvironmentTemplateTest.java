package io.saasforge.agent.autoconfigure;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class AgentEnvironmentTemplateTest {

    private static final String EXECUTION_POLICY = "saasforge.agent.platform-hard-policy.execution-enabled";

    @Test
    void localTemplateUsesDefaultExecutionPolicy() throws IOException {
        String content = read(repoRoot().resolve("config/env/.env.local.example"));

        assertNoAgentModuleSwitches(content);
        assertThat(content).contains("AI_ENABLED=false").doesNotContain("AGENT_EXECUTION_ENABLED=");
    }

    @Test
    void testAndProductionTemplatesKeepTheirExplicitExecutionPolicy() throws IOException {
        Path repoRoot = repoRoot();
        for (String environment : new String[]{"test", "prod"}) {
            String content = read(repoRoot.resolve("config/env/.env." + environment + ".example"));
            assertNoAgentModuleSwitches(content);
            assertThat(content).contains("AGENT_EXECUTION_ENABLED=false");
        }
    }

    @Test
    void localServiceScriptLeavesExecutionPolicyDefaultToTheApplication() throws IOException {
        String script = read(repoRoot().resolve("scripts/local-test-service.sh"));

        assertNoAgentModuleSwitches(script);
        assertThat(script).doesNotContain("AGENT_EXECUTION_ENABLED=");
    }

    @Test
    void applicationExecutionPolicyFollowsAiAndHonorsExplicitOverrides() throws IOException {
        var config = new FileSystemResource(repoRoot().resolve("backend/saasforge-app/src/main/resources/application.yml"));
        var environment = new MockEnvironment();
        new YamlPropertySourceLoader().load("application", config).forEach(environment.getPropertySources()::addLast);

        assertThat(environment.getRequiredProperty(EXECUTION_POLICY, Boolean.class)).isFalse();
        environment.setProperty("AI_ENABLED", "true");
        assertThat(environment.getRequiredProperty(EXECUTION_POLICY, Boolean.class)).isTrue();
        environment.setProperty("AGENT_EXECUTION_ENABLED", "false");
        assertThat(environment.getRequiredProperty(EXECUTION_POLICY, Boolean.class)).isFalse();
        environment.setProperty("AI_ENABLED", "false");
        environment.setProperty("AGENT_EXECUTION_ENABLED", "true");
        assertThat(environment.getRequiredProperty(EXECUTION_POLICY, Boolean.class)).isTrue();
    }

    private static void assertNoAgentModuleSwitches(String content) {
        assertThat(content).doesNotContain("AGENT_ENABLED", "AGENT_STUDIO_ENABLED", "AGENT_STUDIO_PREVIEW_ENABLED");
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
