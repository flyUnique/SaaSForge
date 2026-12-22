package io.saasforge.dataexchange.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.autoconfigure.AsyncTaskPersistenceAutoConfiguration;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.ResumableStepExecutor;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.dataexchange.adapter.asynctask.DataExchangeImportAsyncJobHandler;
import io.saasforge.dataexchange.adapter.file.FileApplicationExchangeFileAdapter;
import io.saasforge.dataexchange.adapter.spreadsheet.fesod.FesodSpreadsheetAdapter;
import io.saasforge.dataexchange.adapter.spreadsheet.fesod.TemporaryExchangeFileManager;
import io.saasforge.dataexchange.adapter.sql.jdbc.JdbcDataScopeBinder;
import io.saasforge.dataexchange.adapter.sql.postgresql.PostgresSessionContext;
import io.saasforge.dataexchange.adapter.sql.jdbc.JdbcSqlGuardValidator;
import io.saasforge.dataexchange.adapter.sql.jdbc.JdbcSqlOutputSchemaInferer;
import io.saasforge.dataexchange.adapter.sql.jdbc.JdbcSqlQueryExecutor;
import io.saasforge.dataexchange.adapter.sql.jdbc.JdbcSqlSafetyValidator;
import io.saasforge.dataexchange.adapter.transaction.SpringImportTransactionRunner;
import io.saasforge.dataexchange.application.common.CodeExchangeDefinitionRegistrar;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.application.importing.DataExchangeImportApplicationService;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.job.DataExchangeJobQueryService;
import io.saasforge.dataexchange.application.job.DataExchangeMetrics;
import io.saasforge.dataexchange.application.job.DataExchangeMetricsAsyncJobHook;
import io.saasforge.dataexchange.application.job.MicrometerDataExchangeMetrics;
import io.saasforge.dataexchange.application.port.DataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.BoundDataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceConnectionTester;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ImportHandler;
import io.saasforge.dataexchange.application.port.ImportTransactionRunner;
import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.dataexchange.application.port.SqlOutputSchemaInferer;
import io.saasforge.dataexchange.application.port.SqlQueryExecutor;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService;
import io.saasforge.dataexchange.application.query.QueryVersionBindingService;
import io.saasforge.dataexchange.application.query.ExchangeQueryPreviewService;
import io.saasforge.dataexchange.application.query.ExchangeQuerySchemaInferenceService;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.application.template.DirectWriteTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.template.ExchangeTemplateAccessService;
import io.saasforge.dataexchange.application.template.ExchangeTemplateApplicationService;
import io.saasforge.dataexchange.application.template.SpreadsheetTemplateDefinitionValidator;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.file.port.FileRepository;
import io.saasforge.security.AppContextResolver;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
@AutoConfiguration(after = {
        DataExchangePersistenceAutoConfiguration.class,
        DataExchangeDataSourceAutoConfiguration.class,
        AsyncTaskRuntimeAutoConfiguration.class,
        AsyncTaskPersistenceAutoConfiguration.class,
        FileRuntimeAutoConfiguration.class
})
@ConditionalOnClass(DataSourceApplicationService.class)
@EnableConfigurationProperties(DataExchangeProperties.class)
public class DataExchangeRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock dataExchangeClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(TemporaryExchangeFileManager.class)
    public TemporaryExchangeFileManager temporaryExchangeFileManager() {
        return new TemporaryExchangeFileManager(
                Path.of(System.getProperty("java.io.tmpdir"), "saasforge-data-exchange")
        );
    }

    @Bean
    @ConditionalOnMissingBean(SpreadsheetPort.class)
    public SpreadsheetPort spreadsheetPort(TemporaryExchangeFileManager temporaryExchangeFileManager) {
        return new FesodSpreadsheetAdapter(temporaryExchangeFileManager);
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeFilePort.class)
    @ConditionalOnBean({FileApplicationService.class, FileRepository.class, AppContextResolver.class})
    public ExchangeFilePort exchangeFilePort(
            FileApplicationService fileApplicationService,
            FileRepository fileRepository,
            AppContextResolver appContextResolver
    ) {
        return new FileApplicationExchangeFileAdapter(fileApplicationService, fileRepository, appContextResolver);
    }

    @Bean
    @ConditionalOnMissingBean(ImportHandlerRegistry.class)
    public ImportHandlerRegistry importHandlerRegistry(List<ImportHandler> handlers) {
        return new ImportHandlerRegistry(handlers);
    }

    @Bean
    @ConditionalOnMissingBean(ImportTransactionRunner.class)
    @ConditionalOnBean(PlatformTransactionManager.class)
    public ImportTransactionRunner importTransactionRunner(PlatformTransactionManager transactionManager) {
        return new SpringImportTransactionRunner(new TransactionTemplate(transactionManager));
    }

    @Bean
    @ConditionalOnMissingBean(DataScopeGuardProfileRegistry.class)
    public DataScopeGuardProfileRegistry dataScopeGuardProfileRegistry() {
        return DataScopeGuardProfileRegistry.firstPhase();
    }

    @Bean
    @ConditionalOnMissingBean(JdbcSqlGuardValidator.class)
    public JdbcSqlGuardValidator postgresSqlGuardValidator(
            DataScopeGuardProfileRegistry profiles
    ) {
        return new JdbcSqlGuardValidator(profiles);
    }

    @Bean
    @ConditionalOnMissingBean(SqlSafetyValidator.class)
    public SqlSafetyValidator sqlSafetyValidator(
            ObjectMapper objectMapper,
            JdbcSqlGuardValidator guardValidator
    ) {
        return new JdbcSqlSafetyValidator(objectMapper, guardValidator);
    }

    @Bean
    @ConditionalOnMissingBean(PostgresSessionContext.class)
    public PostgresSessionContext postgresSessionContext() {
        return new PostgresSessionContext();
    }

    @Bean
    @ConditionalOnMissingBean(JdbcDataScopeBinder.class)
    public JdbcDataScopeBinder postgresDataScopeBinder(
            PostgresSessionContext sessionContext,
            ObjectMapper objectMapper,
            DataScopeGuardProfileRegistry profiles
    ) {
        return new JdbcDataScopeBinder(sessionContext, objectMapper, profiles);
    }

    @Bean
    @ConditionalOnMissingBean(SqlQueryExecutor.class)
    @ConditionalOnBean(DataSourceConnectionFactory.class)
    public SqlQueryExecutor sqlQueryExecutor(
            DataSourceConnectionFactory connectionFactory,
            ObjectProvider<BoundDataSourceConnectionFactory> boundConnectionFactory,
            SqlSafetyValidator safetyValidator,
            ObjectMapper objectMapper,
            JdbcDataScopeBinder dataScopeBinder
    ) {
        return new JdbcSqlQueryExecutor(
                connectionFactory,
                boundConnectionFactory.getIfAvailable(),
                safetyValidator,
                objectMapper,
                dataScopeBinder
        );
    }

    @Bean
    @ConditionalOnMissingBean(SqlOutputSchemaInferer.class)
    @ConditionalOnBean(DataSourceConnectionFactory.class)
    public JdbcSqlOutputSchemaInferer sqlOutputSchemaInferer(
            DataSourceConnectionFactory connectionFactory,
            ObjectProvider<BoundDataSourceConnectionFactory> boundConnectionFactory,
            SqlSafetyValidator safetyValidator,
            ObjectMapper objectMapper
    ) {
        return new JdbcSqlOutputSchemaInferer(
                connectionFactory,
                boundConnectionFactory.getIfAvailable(),
                safetyValidator,
                objectMapper
        );
    }

    @Bean
    @ConditionalOnMissingBean(DataExchangeMetrics.class)
    @ConditionalOnBean(MeterRegistry.class)
    public DataExchangeMetrics micrometerDataExchangeMetrics(MeterRegistry meterRegistry) {
        return new MicrometerDataExchangeMetrics(meterRegistry);
    }

    @Bean
    @ConditionalOnMissingBean(DataExchangeMetrics.class)
    public DataExchangeMetrics dataExchangeMetrics() {
        return DataExchangeMetrics.noop();
    }

    @Bean
    @ConditionalOnMissingBean(DataExchangeJobQueryService.class)
    @ConditionalOnBean(value = {AsyncJobRepository.class, AsyncJobControlService.class})
    public DataExchangeJobQueryService dataExchangeJobQueryService(
            AsyncJobRepository jobs,
            AsyncJobControlService jobControl,
            DataExchangeMetrics metrics
    ) {
        return new DataExchangeJobQueryService(jobs, jobControl, metrics);
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeTemplateAccessService.class)
    @ConditionalOnBean(value = {ExchangeTemplateRepository.class})
    public ExchangeTemplateAccessService exchangeTemplateAccessService(
            ExchangeTemplateRepository templates,
            ExchangeTemplateDefinitionValidator validator
    ) {
        return new ExchangeTemplateAccessService(templates, validator);
    }

}
