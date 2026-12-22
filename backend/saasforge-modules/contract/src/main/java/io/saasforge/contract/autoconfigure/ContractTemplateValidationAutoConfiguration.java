package io.saasforge.contract.autoconfigure;

import io.saasforge.contract.application.ContractTemplateValidationService;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.document.application.DocumentTemplateVariableExtractionService;
import io.saasforge.document.autoconfigure.DocumentRenderingAutoConfiguration;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Native validation never substitutes an empty template contract for a missing extraction capability. */
@AutoConfiguration(after = {ContractPersistenceAutoConfiguration.class, DocumentRenderingAutoConfiguration.class})
@ConditionalOnBean({DocumentPublishedContentReader.class, ContractSigningEntityRepository.class,
        ContractSignerProfileRepository.class, ContractSigningAuthorizationRepository.class,
        ContractSealProfileRepository.class, DocumentTemplateVariableExtractionService.class, Clock.class})
public class ContractTemplateValidationAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(ContractTemplateValidationService.class)
    ContractTemplateValidationService contractTemplateValidationService(DocumentPublishedContentReader documents,
            ContractSigningEntityRepository entities, ContractSignerProfileRepository signers,
            ContractSigningAuthorizationRepository authorizations, ContractSealProfileRepository seals,
            DocumentTemplateVariableExtractionService extraction, Clock clock) {
        return new ContractTemplateValidationService(documents, entities, signers, authorizations, seals, extraction, clock);
    }
}
