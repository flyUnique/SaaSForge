package io.saasforge.app.sandbox.fileparsing;

import io.saasforge.fileparsing.application.scheduling.FileParseResourceRegistration;
import io.saasforge.fileparsing.autoconfigure.FileParsingToolFlowProductionRemoteAutoConfiguration;
import io.saasforge.fileparsing.autoconfigure.FileParsingToolFlowTargetAutoConfiguration;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionService;
import io.saasforge.sandbox.autoconfigure.SandboxNativeExecutionAutoConfiguration;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** A default mechanism with an empty target catalog until actual Tool-v1 software is explicitly registered. */
@AutoConfiguration(after={SandboxNativeExecutionAutoConfiguration.class,FileParsingSandboxToolConfiguration.class},
        before={FileParsingToolFlowTargetAutoConfiguration.class,FileParsingToolFlowProductionRemoteAutoConfiguration.class})
@ConditionalOnBean({SandboxConfigurationRepository.class,SandboxExecutionFacade.class,SandboxNativeExecutionRepository.class,
        SandboxNativeExecutionService.class,FileParsingProperties.class})
public class FileParsingSandboxToolTargetsConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParsingSandboxToolTargets.class)
    public FileParsingSandboxToolTargets fileParsingSandboxToolTargets(List<FileParsingSandboxToolProfileProvider> providers,
            SandboxConfigurationRepository metadata,SandboxExecutionFacade facade,SandboxNativeExecutionRepository facts,
            SandboxNativeExecutionService service,FileParsingProperties properties,List<FileParseResourceRegistration> resources) {
        return new FileParsingSandboxToolTargets(providers,metadata,facade,facts,service,properties,resources);
    }
}
