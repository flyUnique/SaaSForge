package io.saasforge.sandbox.application.execution;

import io.saasforge.sandbox.config.SandboxRuntimeProperties;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConfiguredSandboxSystemActorPolicyTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);

    @Test
    void acceptsOnlyConfiguredSystemActorBindingsWithinLimits() {
        ConfiguredSandboxSystemActorPolicy policy = new ConfiguredSandboxSystemActorPolicy(properties());

        SandboxSystemActorPolicy.SandboxSystemActorBinding binding = policy.requireBinding(command(Duration.ofSeconds(5)));

        assertThat(binding.actor().actorType()).isEqualTo("SYSTEM");
        assertThat(binding.actor().actorId()).isNull();
        assertThat(binding.actor().executionReference()).isEqualTo("sandbox-system:FILE_PARSE_STAGE");
        assertThat(binding.providerRouteCode()).isEqualTo("file-parse-cloud-function");
        assertThat(binding.maximumInlineOutputBytes()).isEqualTo(4096L);

        assertThatThrownBy(() -> policy.requireBinding(command(Duration.ofSeconds(60))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("wait timeout exceeds");
    }

    private static ExecuteSandboxProcessCommand command(Duration waitTimeout) {
        return new ExecuteSandboxProcessCommand(
                new SandboxExecutionAuthority.System(SCOPE, "FILE_PARSE_STAGE", null, "sandbox-system:FILE_PARSE_STAGE"),
                "FILE_PARSE_STAGE",
                "request-1",
                "file-parse-python",
                2,
                "file-parse-small",
                3,
                "file-parse-cloud-function",
                4,
                new SandboxProcessSpec(
                        "python",
                        List.of("parse.py"),
                        new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath("workspace"),
                        Map.of(),
                        new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits(
                                1,
                                256 * 1024 * 1024L,
                                4096L,
                                Duration.ofSeconds(30))),
                List.of(),
                Set.of(),
                waitTimeout,
                "caller-key");
    }

    private static SandboxRuntimeProperties properties() {
        SandboxRuntimeProperties properties = new SandboxRuntimeProperties();
        SandboxRuntimeProperties.Execution.SystemActor actor = new SandboxRuntimeProperties.Execution.SystemActor();
        actor.setTemplateCode("file-parse-python");
        actor.setTemplateVersion(2);
        actor.setProfileCode("file-parse-small");
        actor.setProfileVersion(3);
        actor.setProviderRouteCode("file-parse-cloud-function");
        actor.setProviderRouteVersion(4);
        actor.setMaximumWait(Duration.ofSeconds(30));
        actor.setMaximumInlineOutputBytes(4096L);
        properties.getExecution().setSystemActors(Map.of("FILE_PARSE_STAGE", actor));
        return properties;
    }
}
