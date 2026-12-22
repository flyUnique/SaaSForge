package io.saasforge.contract.autoconfigure;

import io.saasforge.contract.application.ContractTemplateValidationService;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.document.application.DocumentTemplateVariableExtractionService;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContractTemplateValidationConfigurationTest {
    @Test void extractionAndClockAreExplicitRequirements() {
        var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ContractTemplateValidationAutoConfiguration.class))
                .withBean(DocumentPublishedContentReader.class, () -> mock(DocumentPublishedContentReader.class))
                .withBean(ContractSigningEntityRepository.class, () -> mock(ContractSigningEntityRepository.class))
                .withBean(ContractSignerProfileRepository.class, () -> mock(ContractSignerProfileRepository.class))
                .withBean(ContractSigningAuthorizationRepository.class, () -> mock(ContractSigningAuthorizationRepository.class))
                .withBean(ContractSealProfileRepository.class, () -> mock(ContractSealProfileRepository.class));
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ContractTemplateValidationService.class));
        var extraction = runner.withBean(DocumentTemplateVariableExtractionService.class, () -> mock(DocumentTemplateVariableExtractionService.class));
        extraction.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ContractTemplateValidationService.class));
        extraction.withBean(Clock.class, Clock::systemUTC)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(ContractTemplateValidationService.class));
    }
}
