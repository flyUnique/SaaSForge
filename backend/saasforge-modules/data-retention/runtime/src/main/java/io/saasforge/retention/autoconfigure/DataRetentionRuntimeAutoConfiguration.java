package io.saasforge.retention.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.retention.adapter.asynctask.DataRetentionAsyncJobHandler;
import io.saasforge.retention.adapter.asynctask.DataRetentionScheduledTaskHandler;
import io.saasforge.retention.adapter.metrics.DataRetentionMetrics;
import io.saasforge.retention.application.DataRetentionProperties;
import io.saasforge.retention.application.RetentionCleanupCoordinator;
import io.saasforge.retention.application.RetentionExecutionLock;
import io.saasforge.retention.application.RetentionHoldRepository;
import io.saasforge.retention.application.RetentionHoldService;
import io.saasforge.retention.application.RetentionPolicyRegistry;
import io.saasforge.retention.application.RetentionRunService;
import io.saasforge.retention.application.RetentionScanProgressStore;
import io.saasforge.retention.port.RetentionAppProvider;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.retention.port.RetentionReferenceGuard;
import io.saasforge.retention.port.RetentionTenantProvider;
import io.saasforge.scheduledtask.autoconfigure.ScheduledTaskRuntimeAutoConfiguration;
import java.time.Clock;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;

@AutoConfiguration(
        after = {
                DataRetentionCoreAutoConfiguration.class,
                DataRetentionPersistenceAutoConfiguration.class,
                DataRetentionJobProgressAutoConfiguration.class,
                AsyncTaskRuntimeAutoConfiguration.class,
                ScheduledTaskRuntimeAutoConfiguration.class
        }
)
@ConditionalOnClass({AsyncJobService.class, PlatformTransactionManager.class})
public class DataRetentionRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(RetentionHoldService.class)
    @ConditionalOnBean({RetentionHoldRepository.class, RetentionExecutionLock.class})
    public RetentionHoldService retentionHoldService(
            RetentionHoldRepository repository,
            Clock clock,
            RetentionPolicyRegistry policies,
            RetentionExecutionLock executionLock
    ) {
        return new RetentionHoldService(
                repository,
                MybatisPlusIdGenerator::nextId,
                clock,
                policies, executionLock
        );
    }

    @Bean
    @ConditionalOnMissingBean(RetentionCleanupCoordinator.class)
    @ConditionalOnBean({RetentionTenantProvider.class, RetentionAppProvider.class, RetentionHoldLookup.class, PlatformTransactionManager.class,
            RetentionExecutionLock.class, RetentionScanProgressStore.class})
    public RetentionCleanupCoordinator retentionCleanupCoordinator(
            RetentionPolicyRegistry policies,
            RetentionTenantProvider tenants,
            RetentionAppProvider apps,
            RetentionHoldLookup holds,
            List<RetentionReferenceGuard> guards,
            DataRetentionProperties properties,
            Clock clock,
            PlatformTransactionManager transactionManager,
            DataRetentionMetrics metrics,
            RetentionExecutionLock executionLock,
            RetentionScanProgressStore progress
    ) {
        return new RetentionCleanupCoordinator(
                policies,
                tenants,
                apps,
                holds,
                guards,
                properties,
                clock,
                transactionManager,
                metrics, executionLock, progress
        );
    }

    @Bean
    @ConditionalOnMissingBean(DataRetentionAsyncJobHandler.class)
    @ConditionalOnBean({RetentionTenantProvider.class, RetentionAppProvider.class, RetentionHoldLookup.class, PlatformTransactionManager.class,
            RetentionExecutionLock.class, RetentionScanProgressStore.class})
    public DataRetentionAsyncJobHandler dataRetentionAsyncJobHandler(RetentionCleanupCoordinator coordinator) {
        return new DataRetentionAsyncJobHandler(coordinator);
    }

    @Bean
    @ConditionalOnMissingBean(DataRetentionScheduledTaskHandler.class)
    public DataRetentionScheduledTaskHandler dataRetentionScheduledTaskHandler() {
        return new DataRetentionScheduledTaskHandler();
    }

    @Bean
    @ConditionalOnMissingBean(RetentionRunService.class)
    @ConditionalOnBean(AsyncJobService.class)
    public RetentionRunService retentionRunService(AsyncJobService jobs, RetentionPolicyRegistry policies) {
        return new RetentionRunService(jobs, policies);
    }

}
