package io.saasforge.contract.autoconfigure;

import io.saasforge.contract.adapter.retention.ContractInstallationPreviewRetentionGuard;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@AutoConfiguration(afterName = "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration")
@ConditionalOnBean(JdbcTemplate.class)
public class ContractRetentionAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(ContractInstallationPreviewRetentionGuard.class)
    public ContractInstallationPreviewRetentionGuard contractInstallationPreviewRetentionGuard(JdbcTemplate jdbc) {
        return new ContractInstallationPreviewRetentionGuard(jdbc);
    }
}
