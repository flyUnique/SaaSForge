package io.saasforge.contract.autoconfigure;

import io.saasforge.contract.adapter.retention.ContractInstallationPreviewRetentionGuard;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContractRetentionAutoConfigurationTest {
    @Test
    void registersReferenceProtectionWhenDatabaseIsAvailable() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ContractRetentionAutoConfiguration.class))
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .run(context -> assertThat(context).hasSingleBean(ContractInstallationPreviewRetentionGuard.class));
    }
}
