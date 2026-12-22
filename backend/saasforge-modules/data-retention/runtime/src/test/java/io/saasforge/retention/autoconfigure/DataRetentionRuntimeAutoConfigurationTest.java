package io.saasforge.retention.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.retention.adapter.asynctask.DataRetentionAsyncJobHandler;
import io.saasforge.retention.adapter.asynctask.DataRetentionScheduledTaskHandler;
import io.saasforge.retention.application.RetentionCleanupCoordinator;
import io.saasforge.retention.application.RetentionPolicyRegistry;
import io.saasforge.retention.application.RetentionRunService;
import io.saasforge.retention.application.RetentionTargetCatalog;
import io.saasforge.retention.application.RetentionHoldRepository;
import io.saasforge.retention.application.RetentionHoldService;
import io.saasforge.retention.core.RetentionTenantPage;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.retention.port.RetentionTenantProvider;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

import java.util.List;
import java.util.Set;

class DataRetentionRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner infrastructureRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    DataRetentionCoreAutoConfiguration.class,
                    DataRetentionRuntimeAutoConfiguration.class
            ))
            .withBean(RetentionTenantProvider.class,
                    () -> (afterTenantId, limit) -> new RetentionTenantPage(List.of(1L), null, false))
            .withBean(io.saasforge.retention.port.RetentionAppProvider.class, () -> tenantId -> List.of(1L, 2L))
            .withBean(PlatformTransactionManager.class,
                    DataRetentionRuntimeAutoConfigurationTest::transactionManager)
            .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
            .withBean(io.saasforge.retention.support.InMemoryRetentionInfrastructure.class,
                    io.saasforge.retention.support.InMemoryRetentionInfrastructure::new);

    private final ApplicationContextRunner runner = infrastructureRunner
            .withBean(RetentionHoldLookup.class, () -> (context, targetCode, resourceIds, now) -> Set.of());

    @Test
    void assemblesCoordinatorHandlersAndOperationsServicesWithoutCentralAudit() {
        runner.withBean(RetentionHoldRepository.class, () -> mock(RetentionHoldRepository.class)).run(context -> {
            assertThat(context).hasSingleBean(RetentionPolicyRegistry.class);
            assertThat(context).hasSingleBean(RetentionTargetCatalog.class);
            assertThat(context).hasSingleBean(RetentionCleanupCoordinator.class);
            assertThat(context).hasSingleBean(DataRetentionAsyncJobHandler.class);
            assertThat(context).hasSingleBean(DataRetentionScheduledTaskHandler.class);
            assertThat(context).hasSingleBean(RetentionRunService.class);
            assertThat(context).hasSingleBean(RetentionHoldService.class);
        });
    }

    @Test
    void coordinatorBacksOffWithoutTenantProviderButScheduleDescriptorRemainsAvailable() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        DataRetentionCoreAutoConfiguration.class,
                        DataRetentionRuntimeAutoConfiguration.class
                ))
                .withBean(RetentionHoldLookup.class,
                        () -> (context, targetCode, resourceIds, now) -> Set.of())
                .withBean(PlatformTransactionManager.class,
                        DataRetentionRuntimeAutoConfigurationTest::transactionManager)
                .run(context -> {
                    assertThat(context).doesNotHaveBean(RetentionCleanupCoordinator.class);
                    assertThat(context).hasSingleBean(DataRetentionScheduledTaskHandler.class);
                });
    }

    @Test
    void missingHoldLookupDisablesCleanupButKeepsIndependentOperations() {
        infrastructureRunner.withBean(RetentionHoldRepository.class, () -> mock(RetentionHoldRepository.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .hasSingleBean(RetentionHoldService.class)
                        .hasSingleBean(RetentionRunService.class)
                        .hasSingleBean(DataRetentionScheduledTaskHandler.class)
                        .doesNotHaveBean(RetentionCleanupCoordinator.class)
                        .doesNotHaveBean(DataRetentionAsyncJobHandler.class));
    }

    @Test
    void defaultPersistenceLookupEnablesCleanupWithoutCustomHoldLookup() {
        infrastructureRunner
                .withConfiguration(AutoConfigurations.of(DataRetentionPersistenceAutoConfiguration.class))
                .withBean(org.apache.ibatis.session.SqlSessionFactory.class,
                        () -> mock(org.apache.ibatis.session.SqlSessionFactory.class))
                .withBean(io.saasforge.retention.adapter.persistence.mybatis.DataRetentionHoldMapper.class,
                        () -> mock(io.saasforge.retention.adapter.persistence.mybatis.DataRetentionHoldMapper.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .hasSingleBean(RetentionHoldLookup.class)
                        .hasSingleBean(RetentionHoldService.class)
                        .hasSingleBean(RetentionCleanupCoordinator.class)
                        .hasSingleBean(DataRetentionAsyncJobHandler.class));
    }

    @Test
    void replacementHoldLookupRemainsTheCleanupDependency() {
        var custom = mock(RetentionHoldLookup.class);
        infrastructureRunner.withBean(RetentionHoldLookup.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasNotFailed()
                            .hasSingleBean(RetentionCleanupCoordinator.class)
                            .hasSingleBean(DataRetentionAsyncJobHandler.class);
                    assertThat(context.getBean(RetentionHoldLookup.class)).isSameAs(custom);
                });
    }

    private static PlatformTransactionManager transactionManager() {
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any(TransactionDefinition.class))).thenReturn(mock(TransactionStatus.class));
        return manager;
    }
}
