package io.saasforge.app.agent.file;

import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.autoconfigure.AgentReleaseInstallationAutoConfiguration;
import io.saasforge.app.metadatarelease.adapter.AgentReleaseAvatarSourcePort;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {FileRuntimeAutoConfiguration.class, AgentReleaseInstallationAutoConfiguration.class})
@ConditionalOnBean({AgentReleaseInstallationService.class, FileApplicationService.class})
public class AgentReleaseAvatarSourceConfiguration {
    @Bean @ConditionalOnMissingBean(AgentReleaseAvatarSourcePort.class)
    AgentReleaseAvatarFileSourceAdapter agentReleaseAvatarFileSourceAdapter(AgentReleaseInstallationService releases, FileApplicationService files) {
        return new AgentReleaseAvatarFileSourceAdapter(releases, files);
    }
}
