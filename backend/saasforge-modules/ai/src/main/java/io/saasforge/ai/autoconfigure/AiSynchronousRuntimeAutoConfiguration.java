package io.saasforge.ai.autoconfigure;

import io.saasforge.ai.application.AiExecutionService;
import io.saasforge.ai.application.SynchronousStructuredAiService;
import io.saasforge.ai.port.AiUseCaseRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = AiRuntimeAutoConfiguration.class)
@ConditionalOnBean({AiExecutionService.class, AiUseCaseRepository.class})
public class AiSynchronousRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    SynchronousStructuredAiService synchronousStructuredAiService(
            AiUseCaseRepository useCases,
            AiExecutionService executionService
    ) {
        return new SynchronousStructuredAiService(useCases, executionService);
    }
}
