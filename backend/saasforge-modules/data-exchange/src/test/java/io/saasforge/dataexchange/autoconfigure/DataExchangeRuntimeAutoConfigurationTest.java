package io.saasforge.dataexchange.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.adapter.retention.DataExchangeRetentionContributor;
import io.saasforge.dataexchange.adapter.sql.jdbc.JdbcDataScopeBinder;
import io.saasforge.dataexchange.adapter.sql.jdbc.JdbcSqlGuardValidator;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.job.DataExchangeMetricsAsyncJobHook;
import io.saasforge.dataexchange.application.port.BoundSqlOutputSchemaInferer;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.SqlQueryExecutor;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.application.query.QueryVersionBindingService;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.retention.port.RetentionReferenceGuard;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DataExchangeRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(
                    AsyncTaskRuntimeAutoConfiguration.class,
                    DataExchangeRuntimeAutoConfiguration.class, io.saasforge.dataexchange.autoconfigure.DataExchangeApplicationAutoConfiguration.class,
                    DataExchangeReleaseAutoConfiguration.class,
                    DataExchangePublishedQueryAutoConfiguration.class,
                    DataExchangeRetentionAutoConfiguration.class
            ))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
            .withBean(ExchangeFilePort.class, () -> mock(ExchangeFilePort.class))
            .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class));

    @Test
    void assemblesConfigurationManagementWithoutCentralAuditOrEventPublisher() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataExchangeApplicationAutoConfiguration.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ExchangeDataSourceRepository.class, () -> mock(ExchangeDataSourceRepository.class))
                .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
                .withBean(io.saasforge.dataexchange.application.port.ExchangeTemplateRepository.class,
                        () -> mock(io.saasforge.dataexchange.application.port.ExchangeTemplateRepository.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .hasSingleBean(io.saasforge.dataexchange.application.datasource.DataSourceApplicationService.class)
                        .hasSingleBean(io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService.class)
                        .hasSingleBean(io.saasforge.dataexchange.application.template.ExchangeTemplateApplicationService.class)
                        .hasSingleBean(io.saasforge.dataexchange.application.common.ExchangeApprovalService.class)
                        .hasSingleBean(io.saasforge.dataexchange.application.common.CodeExchangeDefinitionRegistrar.class));
    }

    @Test
    void registersRetentionHandlerWithoutCreatingAsyncTaskCircularDependency() {
        runner
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).getBean(RetentionCleanupContributor.class)
                            .isInstanceOf(DataExchangeRetentionContributor.class);
                    assertThat(context).hasSingleBean(RetentionReferenceGuard.class);
                    assertThat(context).doesNotHaveBean("dataExchangeRetentionAsyncJobHandler");
                    assertThat(context)
                            .getBean("dataExchangeMetricsAsyncJobHook")
                            .isInstanceOf(AsyncJobHook.class)
                            .isInstanceOf(DataExchangeMetricsAsyncJobHook.class);
                    assertThat(context).doesNotHaveBean("dataExchangeRetentionScheduler");
                    assertThat(context).hasSingleBean(DataScopeGuardProfileRegistry.class);
                    assertThat(context).hasSingleBean(JdbcDataScopeBinder.class);
                    assertThat(context).hasSingleBean(JdbcSqlGuardValidator.class);
                });
    }

    @Test
    void providesRetentionContributorWithoutModuleConfiguration() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(RetentionCleanupContributor.class);
            assertThat(context).hasSingleBean(RetentionReferenceGuard.class);
        });
    }

    @Test
    void registersPublishedQueryFacadeOnlyWhenEveryRuntimeDependencyExists() {
        runner
                .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
                .withBean(ExchangeDataSourceRepository.class, () -> mock(ExchangeDataSourceRepository.class))
                .withBean(SqlSafetyValidator.class, () -> mock(SqlSafetyValidator.class))
                .withBean(SqlQueryExecutor.class, () -> mock(SqlQueryExecutor.class))
                .withBean(QueryVersionBindingService.class, () -> mock(QueryVersionBindingService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(PublishedExchangeQueryReadService.class);
                });

        runner
                .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
                .withBean(ExchangeDataSourceRepository.class, () -> mock(ExchangeDataSourceRepository.class))
                .withBean(SqlSafetyValidator.class, () -> mock(SqlSafetyValidator.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(PublishedExchangeQueryReadService.class);
                });
    }

    @Test
    void backsOffForAUserProvidedPublishedQueryFacade() {
        PublishedExchangeQueryReadService custom = mock(PublishedExchangeQueryReadService.class);

        runner
                .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
                .withBean(ExchangeDataSourceRepository.class, () -> mock(ExchangeDataSourceRepository.class))
                .withBean(SqlSafetyValidator.class, () -> mock(SqlSafetyValidator.class))
                .withBean(SqlQueryExecutor.class, () -> mock(SqlQueryExecutor.class))
                .withBean(QueryVersionBindingService.class, () -> mock(QueryVersionBindingService.class))
                .withBean(PublishedExchangeQueryReadService.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).getBean(PublishedExchangeQueryReadService.class)
                            .isSameAs(custom);
                });
    }

    @Test
    void registersReleaseServiceOnlyAfterEveryExternalDependencyExists() {
        runner
                .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
                .withBean(ExchangeDataSourceRepository.class, () -> mock(ExchangeDataSourceRepository.class))
                .withBean(io.saasforge.dataexchange.application.port.ExchangeTemplateRepository.class,
                        () -> mock(io.saasforge.dataexchange.application.port.ExchangeTemplateRepository.class))
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class,
                        () -> mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class))
                .withBean(io.saasforge.dataexchange.application.importing.ImportHandlerRegistry.class,
                        () -> mock(io.saasforge.dataexchange.application.importing.ImportHandlerRegistry.class))
                .withBean(DataSourceConfigurationRevisionRepository.class,
                        () -> mock(DataSourceConfigurationRevisionRepository.class))
                .withBean(DataSourceConfigurationRevisionService.class,
                        () -> mock(DataSourceConfigurationRevisionService.class))
                .withBean(SqlSafetyValidator.class, () -> mock(SqlSafetyValidator.class))
                .withBean(BoundSqlOutputSchemaInferer.class,
                        () -> mock(BoundSqlOutputSchemaInferer.class))
                .withBean(org.springframework.transaction.PlatformTransactionManager.class,
                        () -> mock(org.springframework.transaction.PlatformTransactionManager.class))
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(io.saasforge.dataexchange.application.release.ExchangeInstallationService.class);
                });

        runner
                .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
                .withBean(ExchangeDataSourceRepository.class, () -> mock(ExchangeDataSourceRepository.class))
                .withBean(DataSourceConfigurationRevisionRepository.class,
                        () -> mock(DataSourceConfigurationRevisionRepository.class))
                .withBean(DataSourceConfigurationRevisionService.class,
                        () -> mock(DataSourceConfigurationRevisionService.class))
                .withBean(SqlSafetyValidator.class, () -> mock(SqlSafetyValidator.class))
                .withBean(org.springframework.transaction.PlatformTransactionManager.class,
                        () -> mock(org.springframework.transaction.PlatformTransactionManager.class))
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> assertThat(context)
                        .doesNotHaveBean(io.saasforge.dataexchange.application.release.ExchangeInstallationService.class));
    }
}
