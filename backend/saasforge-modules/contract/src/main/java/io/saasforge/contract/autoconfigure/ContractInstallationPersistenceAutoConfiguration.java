package io.saasforge.contract.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.adapter.persistence.jdbc.JdbcContractTemplateInstallationRepository;
import io.saasforge.contract.adapter.persistence.jdbc.JdbcContractTemplatePublicationRepository;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.contract.port.ContractTemplatePublicationRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@AutoConfiguration(after = ContractPersistenceAutoConfiguration.class,
        afterName = {"org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration", "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration"})
@ConditionalOnBean({JdbcTemplate.class, ObjectMapper.class})
public class ContractInstallationPersistenceAutoConfiguration {
    @Bean @ConditionalOnMissingBean(ContractTemplateInstallationRepository.class)
    ContractTemplateInstallationRepository contractTemplateInstallationRepository(JdbcTemplate jdbc, ObjectMapper json) {
        return new JdbcContractTemplateInstallationRepository(jdbc,json);
    }
    @Bean @ConditionalOnMissingBean(ContractTemplatePublicationRepository.class)
    ContractTemplatePublicationRepository contractTemplatePublicationRepository(JdbcTemplate jdbc) {
        return new JdbcContractTemplatePublicationRepository(jdbc);
    }
}
