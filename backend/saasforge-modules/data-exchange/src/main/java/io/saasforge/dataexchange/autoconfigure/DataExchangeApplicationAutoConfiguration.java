package io.saasforge.dataexchange.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.ResumableStepExecutor;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.dataexchange.adapter.asynctask.DataExchangeImportAsyncJobHandler;
import io.saasforge.dataexchange.application.common.CodeExchangeDefinitionRegistrar;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.importing.DataExchangeImportApplicationService;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.job.DataExchangeMetrics;
import io.saasforge.dataexchange.application.job.DataExchangeMetricsAsyncJobHook;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceConnectionTester;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ImportTransactionRunner;
import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.dataexchange.application.port.SqlOutputSchemaInferer;
import io.saasforge.dataexchange.application.port.SqlQueryExecutor;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService;
import io.saasforge.dataexchange.application.query.ExchangeQueryPreviewService;
import io.saasforge.dataexchange.application.query.ExchangeQuerySchemaInferenceService;
import io.saasforge.dataexchange.application.query.QueryVersionBindingService;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.application.template.DirectWriteTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.template.ExchangeTemplateApplicationService;
import io.saasforge.dataexchange.application.template.SpreadsheetTemplateDefinitionValidator;
import io.saasforge.dataexchange.config.DataExchangeProperties;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = DataExchangeRuntimeAutoConfiguration.class)
public class DataExchangeApplicationAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ExchangeTemplateDefinitionValidator.class)
    @ConditionalOnBean({ExchangeFilePort.class, SpreadsheetPort.class})
    public SpreadsheetTemplateDefinitionValidator spreadsheetTemplateDefinitionValidator(
            ExchangeFilePort files,
            SpreadsheetPort spreadsheets,
            ObjectMapper objectMapper,
            ImportHandlerRegistry importHandlers
    ) {
        return new SpreadsheetTemplateDefinitionValidator(files, spreadsheets, objectMapper, importHandlers);
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeTemplateDefinitionValidator.class)
    public ExchangeTemplateDefinitionValidator directWriteTemplateDefinitionValidator() {
        return new DirectWriteTemplateDefinitionValidator();
    }

    @Bean
    @ConditionalOnMissingBean(DataExchangeImportApplicationService.class)
    @ConditionalOnBean({
            ExchangeTemplateRepository.class,
            ExchangeFilePort.class,
            ImportHandlerRegistry.class,
            AsyncJobService.class,
            AsyncJobRepository.class,
            AsyncJobControlService.class,
            AsyncJobProgressService.class
    })
    public DataExchangeImportApplicationService dataExchangeImportApplicationService(
            ExchangeTemplateRepository templates,
            ExchangeFilePort files,
            ImportHandlerRegistry importHandlers,
            AsyncJobService jobs,
            AsyncJobRepository jobRepository,
            AsyncJobControlService jobControl,
            AsyncJobProgressService progress,
            DataExchangeProperties properties
    ) {
        return new DataExchangeImportApplicationService(
                templates,
                files,
                importHandlers,
                jobs,
                jobRepository,
                jobControl,
                progress,
                properties
        );
    }

    @Bean
    @ConditionalOnBean(DataExchangeMetrics.class)
    @ConditionalOnMissingBean(name = "dataExchangeMetricsAsyncJobHook")
    public AsyncJobHook dataExchangeMetricsAsyncJobHook(DataExchangeMetrics metrics) {
        return new DataExchangeMetricsAsyncJobHook(metrics);
    }

    @Bean
    @ConditionalOnMissingBean(name = "dataExchangeImportAsyncJobHandler")
    @ConditionalOnBean({
            ExchangeTemplateRepository.class,
            ImportHandlerRegistry.class,
            SpreadsheetPort.class,
            ExchangeFilePort.class,
            ImportTransactionRunner.class,
            AsyncJobRepository.class,
            ResumableStepExecutor.class,
            AsyncJobProgressService.class
    })
    public AsyncJobHandler dataExchangeImportAsyncJobHandler(
            ExchangeTemplateRepository templates,
            ImportHandlerRegistry importHandlers,
            SpreadsheetPort spreadsheets,
            ExchangeFilePort files,
            ImportTransactionRunner transactions,
            AsyncJobRepository jobs,
            ResumableStepExecutor stepExecutor,
            AsyncJobProgressService progress,
            DataExchangeProperties properties,
            ObjectMapper objectMapper
    ) {
        return new DataExchangeImportAsyncJobHandler(
                templates,
                importHandlers,
                spreadsheets,
                files,
                transactions,
                jobs,
                stepExecutor,
                progress,
                properties,
                objectMapper
        );
    }

    @Bean
    @ConditionalOnMissingBean(DataSourceApplicationService.class)
    @ConditionalOnBean({ExchangeDataSourceRepository.class})
    public DataSourceApplicationService dataSourceApplicationService(
            ExchangeDataSourceRepository dataSources,
            Clock clock,
            ObjectProvider<ExchangeDataSourceConnectionTester> connectionTester,
            ObjectProvider<DataSourceConfigurationRevisionService> configurations
    ) {
        return new DataSourceApplicationService(
                dataSources,
                MybatisPlusIdGenerator::nextId,
                clock,
                connectionTester.getIfAvailable(),
                configurations.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeQueryApplicationService.class)
    @ConditionalOnBean({
            ExchangeQueryRepository.class,
            ExchangeDataSourceRepository.class,

    })
    public ExchangeQueryApplicationService exchangeQueryApplicationService(
            ExchangeQueryRepository queries,
            ExchangeDataSourceRepository dataSources,
            Clock clock,
            ObjectProvider<QueryVersionBindingService> versionBindings
    ) {
        return new ExchangeQueryApplicationService(
                queries,
                dataSources,
                MybatisPlusIdGenerator::nextId,
                clock, versionBindings::getObject
        );
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeQueryPreviewService.class)
    @ConditionalOnBean({
            ExchangeQueryRepository.class,
            ExchangeDataSourceRepository.class,
            SqlSafetyValidator.class,
            SqlQueryExecutor.class
    })
    public ExchangeQueryPreviewService exchangeQueryPreviewService(
            ExchangeQueryRepository queries,
            ExchangeDataSourceRepository dataSources,
            SqlSafetyValidator safetyValidator,
            SqlQueryExecutor queryExecutor,
            DataExchangeProperties properties,
            ObjectMapper objectMapper,
            DataScopeGuardProfileRegistry dataScopeProfiles,
            ObjectProvider<QueryVersionBindingService> versionBindings
    ) {
        return new ExchangeQueryPreviewService(
                queries,
                dataSources,
                safetyValidator,
                queryExecutor,
                properties,
                objectMapper,
                dataScopeProfiles, versionBindings::getObject
        );
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeQuerySchemaInferenceService.class)
    @ConditionalOnBean({
            ExchangeDataSourceRepository.class,
            SqlOutputSchemaInferer.class
    })
    public ExchangeQuerySchemaInferenceService exchangeQuerySchemaInferenceService(
            ExchangeDataSourceRepository dataSources,
            SqlOutputSchemaInferer schemaInferer
    ) {
        return new ExchangeQuerySchemaInferenceService(dataSources, schemaInferer);
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeTemplateApplicationService.class)
    @ConditionalOnBean({
            ExchangeTemplateRepository.class,
            ExchangeQueryRepository.class,

    })
    public ExchangeTemplateApplicationService exchangeTemplateApplicationService(
            ExchangeTemplateRepository templates,
            ExchangeQueryRepository queries,
            Clock clock,
            ObjectProvider<SpreadsheetTemplateDefinitionValidator> workbookValidator
    ) {
        return new ExchangeTemplateApplicationService(
                templates,
                queries,
                MybatisPlusIdGenerator::nextId,
                clock,
                workbookValidator.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean(ExchangeApprovalService.class)
    @ConditionalOnBean({
            ExchangeDataSourceRepository.class,
            ExchangeQueryRepository.class,
            ExchangeTemplateRepository.class
    })
    public ExchangeApprovalService exchangeApprovalService(
            ExchangeDataSourceRepository dataSources,
            ExchangeQueryRepository queries,
            ExchangeTemplateRepository templates,
            ExchangeTemplateDefinitionValidator templateValidator,
            Clock clock,
            ObjectProvider<QueryVersionBindingService> versionBindings,
            ObjectProvider<DataSourceConfigurationRevisionService> configurations
    ) {
        return new ExchangeApprovalService(
                dataSources,
                queries,
                templates,
                templateValidator,
                clock, versionBindings::getObject, configurations::getIfAvailable
        );
    }

    @Bean
    @ConditionalOnMissingBean(CodeExchangeDefinitionRegistrar.class)
    @ConditionalOnBean({
            ExchangeDataSourceRepository.class,
            ExchangeQueryRepository.class,
            ExchangeTemplateRepository.class,

    })
    public CodeExchangeDefinitionRegistrar codeExchangeDefinitionRegistrar(
            ExchangeDataSourceRepository dataSources,
            ExchangeQueryRepository queries,
            ExchangeTemplateRepository templates,
            Clock clock) {
        return new CodeExchangeDefinitionRegistrar(
                dataSources,
                queries,
                templates,
                MybatisPlusIdGenerator::nextId,
                clock);
    }
}
