package io.saasforge.ai.autoconfigure;

import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiPromptInstallationRepository;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={AiPromptInstallationPersistenceAutoConfiguration.class,AiPersistenceAutoConfiguration.class,AiRuntimeAutoConfiguration.class},
        afterName={"io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration",
                "io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration"})
@ConditionalOnBean({AiUseCaseRepository.class,AiPromptTemplateRepository.class,AiPromptInstallationRepository.class,AiModelProfileRegistry.class,
        MetadataOwnerAuthorizationPort.class,NativeInstallationJournal.class,Clock.class})
public class AiPromptInstallationAutoConfiguration {
    @Bean @ConditionalOnMissingBean(AiPromptInstallationService.class)
    AiPromptInstallationService aiPromptInstallationService(AiUseCaseRepository useCases,AiPromptTemplateRepository templates,AiPromptInstallationRepository installation,
            AiModelProfileRegistry models,MetadataOwnerAuthorizationPort authorization,NativeInstallationJournal journal,Clock clock){
        return new AiPromptInstallationService(useCases,templates,installation,models,authorization,journal,clock);
    }
}
