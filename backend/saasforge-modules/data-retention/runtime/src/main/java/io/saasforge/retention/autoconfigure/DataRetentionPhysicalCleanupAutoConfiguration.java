package io.saasforge.retention.autoconfigure;

import io.saasforge.retention.application.RetentionExecutionLock;
import io.saasforge.retention.application.TransactionalRetentionPhysicalCleanupGuard;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.retention.port.RetentionPhysicalCleanupGuard;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;

@AutoConfiguration(after = {DataRetentionCoreAutoConfiguration.class, DataRetentionPersistenceAutoConfiguration.class},
        afterName = "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration")
@ConditionalOnBean({RetentionExecutionLock.class, RetentionHoldLookup.class, PlatformTransactionManager.class})
public class DataRetentionPhysicalCleanupAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(RetentionPhysicalCleanupGuard.class)
    public RetentionPhysicalCleanupGuard retentionPhysicalCleanupGuard(RetentionExecutionLock executionLock,
            RetentionHoldLookup holds, Clock clock, PlatformTransactionManager manager) {
        return new TransactionalRetentionPhysicalCleanupGuard(executionLock, holds, clock, manager);
    }
}
