package io.saasforge.contract.autoconfigure;

import io.saasforge.contract.adapter.persistence.jdbc.JdbcContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.autoconfigure.DocumentContentAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@AutoConfiguration(after = {ContractInstallationPersistenceAutoConfiguration.class,DocumentContentAutoConfiguration.class})
@ConditionalOnBean({JdbcTemplate.class,DocumentTemplateContentCodec.class})
public class ContractInstallationPreviewPersistenceAutoConfiguration {
    @Bean @ConditionalOnMissingBean(ContractInstallationPreviewRepository.class)
    ContractInstallationPreviewRepository contractInstallationPreviewRepository(JdbcTemplate jdbc,DocumentTemplateContentCodec documents) {
        return new JdbcContractInstallationPreviewRepository(jdbc,documents);
    }
}
