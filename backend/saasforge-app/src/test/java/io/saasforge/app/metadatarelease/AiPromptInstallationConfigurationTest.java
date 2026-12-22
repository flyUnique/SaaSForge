package io.saasforge.app.metadatarelease;

import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.autoconfigure.AiPromptInstallationAutoConfiguration;
import io.saasforge.ai.autoconfigure.AiPromptInstallationPersistenceAutoConfiguration;
import io.saasforge.ai.adapter.persistence.mybatis.AiPromptInstallationMapper;
import io.saasforge.ai.adapter.persistence.mybatis.AiPromptTemplateMapper;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiPromptInstallationRepository;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AiPromptInstallationConfigurationTest {
    private final ApplicationContextRunner runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AiPromptInstallationAutoConfiguration.class))
            .withBean(AiUseCaseRepository.class,()->mock(AiUseCaseRepository.class))
            .withBean(AiPromptTemplateRepository.class,()->mock(AiPromptTemplateRepository.class))
            .withBean(AiPromptInstallationRepository.class,()->mock(AiPromptInstallationRepository.class))
            .withBean(MetadataOwnerAuthorizationPort.class,()->mock(MetadataOwnerAuthorizationPort.class))
            .withBean(NativeInstallationJournal.class,()->mock(NativeInstallationJournal.class)).withBean(Clock.class,Clock::systemUTC);
    @Test void finalizerRequiresCurrentTargetModelConfiguration() {
        runner.run(context->assertThat(context).hasNotFailed().doesNotHaveBean(AiPromptInstallationService.class));
        runner.withBean(AiModelProfileRegistry.class,()->mock(AiModelProfileRegistry.class))
                .run(context->assertThat(context).hasNotFailed().hasSingleBean(AiPromptInstallationService.class));
    }
    @Test void ownedPersistenceIsOrderedSeparatelyAndBothConfigurationsAssemble() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AiPromptInstallationAutoConfiguration.class,AiPromptInstallationPersistenceAutoConfiguration.class))
                .withBean(AiUseCaseRepository.class,()->mock(AiUseCaseRepository.class))
                .withBean(AiPromptTemplateRepository.class,()->mock(AiPromptTemplateRepository.class))
                .withBean(AiPromptTemplateMapper.class,()->mock(AiPromptTemplateMapper.class))
                .withBean(AiPromptInstallationMapper.class,()->mock(AiPromptInstallationMapper.class))
                .withBean(MetadataOwnerAuthorizationPort.class,()->mock(MetadataOwnerAuthorizationPort.class))
                .withBean(NativeInstallationJournal.class,()->mock(NativeInstallationJournal.class)).withBean(Clock.class,Clock::systemUTC)
                .withBean(AiModelProfileRegistry.class,()->mock(AiModelProfileRegistry.class))
                .run(context->assertThat(context).hasNotFailed().hasSingleBean(AiPromptInstallationRepository.class).hasSingleBean(AiPromptInstallationService.class));
    }
}
