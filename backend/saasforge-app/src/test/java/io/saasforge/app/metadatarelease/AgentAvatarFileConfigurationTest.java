package io.saasforge.app.metadatarelease;

import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.app.agent.file.AgentReleaseAvatarFileSourceAdapter;
import io.saasforge.app.agent.file.AgentReleaseAvatarSourceConfiguration;
import io.saasforge.app.metadatarelease.adapter.AgentReleaseAvatarSourcePort;
import io.saasforge.file.application.FileApplicationService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentAvatarFileConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withConfiguration(
            AutoConfigurations.of(AgentReleaseAvatarSourceConfiguration.class));

    @Test
    void missingNativeOrFileBoundaryRegistersNoAvatarProvider() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentReleaseAvatarSourcePort.class));
        runner.withBean(AgentReleaseInstallationService.class, () -> mock(AgentReleaseInstallationService.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentReleaseAvatarSourcePort.class));
    }

    @Test
    void nativeSourceAssemblesWithoutAnyFileAuthorizationPolicy() {
        runner.withBean(AgentReleaseInstallationService.class, () -> mock(AgentReleaseInstallationService.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AgentReleaseAvatarFileSourceAdapter.class);
                    assertThat(context.getBean(AgentReleaseAvatarSourcePort.class))
                            .isSameAs(context.getBean(AgentReleaseAvatarFileSourceAdapter.class));
                });
    }
}
