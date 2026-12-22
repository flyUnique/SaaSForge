package io.saasforge.app.agent.studio;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.ai.application.AiExecutionService;
import io.saasforge.ai.application.SynchronousStructuredAiService;
import io.saasforge.ai.autoconfigure.AiSynchronousRuntimeAutoConfiguration;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.security.AuthorizationPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentStudioCompositionConfigurationTest {

    @Test
    void missingMetadataPortDoesNotCreateStudioCatalog() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentStudioCompositionConfiguration.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(AgentStudioResourceCatalogService.class));
    }

    @Test
    void registersAuthorizedResourceCatalogAndPromptOptimizerAfterSynchronousAiRuntime() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        AgentStudioCompositionConfiguration.class,
                        AiSynchronousRuntimeAutoConfiguration.class
                ))

                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(AgentDefinitionRepository.class, () -> mock(AgentDefinitionRepository.class))
                .withBean(AuthorizationPort.class, () -> mock(AuthorizationPort.class))
                .withBean(AiUseCaseRepository.class, () -> mock(AiUseCaseRepository.class))
                .withBean(AiExecutionService.class, () -> mock(AiExecutionService.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentStudioResourceCatalogService.class)
                        .hasSingleBean(SynchronousStructuredAiService.class)
                        .hasSingleBean(AgentPromptOptimizationService.class));
    }
}
