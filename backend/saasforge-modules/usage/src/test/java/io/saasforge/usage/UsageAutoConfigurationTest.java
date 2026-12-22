package io.saasforge.usage;
import io.saasforge.usage.autoconfigure.UsageAutoConfiguration;
import io.saasforge.usage.port.UsageRecorder;
import io.saasforge.usage.port.UsageRetentionPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.assertj.core.api.Assertions.assertThat;
class UsageAutoConfigurationTest {
    @Test void registersRecorderAndRetentionWithRealJdbcInfrastructure() {
        var source = new DriverManagerDataSource();
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(UsageAutoConfiguration.class))
                .withBean(JdbcTemplate.class, () -> new JdbcTemplate(source))
                .withBean(org.springframework.transaction.PlatformTransactionManager.class, () -> new DataSourceTransactionManager(source))
                .run(context -> {
                    assertThat(context).hasSingleBean(UsageRecorder.class);
                    assertThat(context).hasSingleBean(UsageRetentionPort.class);
                });
    }
    @Test void doesNotPretendPersistenceIsAvailableWithoutTransactions() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(UsageAutoConfiguration.class))
                .run(context -> assertThat(context).doesNotHaveBean(UsageRecorder.class));
    }
}
