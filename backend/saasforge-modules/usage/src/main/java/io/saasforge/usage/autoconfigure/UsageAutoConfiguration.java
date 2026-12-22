package io.saasforge.usage.autoconfigure;

import io.saasforge.usage.adapter.persistence.JdbcUsageStore;
import io.saasforge.usage.core.UsageRecordingService;
import io.saasforge.usage.port.UsageStore;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@AutoConfiguration(after={JdbcTemplateAutoConfiguration.class,DataSourceTransactionManagerAutoConfiguration.class})
@ConditionalOnBean({JdbcTemplate.class,PlatformTransactionManager.class})
public class UsageAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(UsageStore.class)
    public UsageStore usageStore(JdbcTemplate jdbc) { return new JdbcUsageStore(jdbc); }
    @Bean
    @ConditionalOnMissingBean(UsageRecordingService.class)
    public UsageRecordingService usageRecordingService(UsageStore store,PlatformTransactionManager manager) {
        return new UsageRecordingService(store,manager);
    }
}
