package io.saasforge.dataexchange.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.ResumableStepExecutor;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.application.port.ExportAcceptanceRepository;
import io.saasforge.dataexchange.adapter.asynctask.DataExchangeExportAsyncJobHandler;
import io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ExportExecutionContextResolver;
import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {DataExchangePublishedQueryAutoConfiguration.class, DataExchangeRuntimeAutoConfiguration.class})
@ConditionalOnBean({PublishedExchangeQueryReadService.class, ExchangeTemplateRepository.class,
        ExchangeQueryRepository.class, ExchangeDataSourceRepository.class})
public class DataExchangeExportAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({AsyncJobService.class, AsyncJobRepository.class, ExportAcceptanceRepository.class})
    DataExchangeExportApplicationService dataExchangeExportApplicationService(
            ExchangeTemplateRepository templates, ExchangeQueryRepository queries,
            ExchangeDataSourceRepository sources, AsyncJobService jobs, PublishedExchangeQueryReadService published,
            AsyncJobRepository jobRecords, ExportAcceptanceRepository acceptances) {
        return new DataExchangeExportApplicationService(templates, queries, sources, jobs, published, jobRecords, acceptances);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({ExportExecutionContextResolver.class, SpreadsheetPort.class,
            ExchangeFilePort.class, ResumableStepExecutor.class})
    DataExchangeExportAsyncJobHandler dataExchangeExportAsyncJobHandler(
            ExchangeTemplateRepository templates, ExchangeQueryRepository queries, ExchangeDataSourceRepository sources,
            PublishedExchangeQueryReadService published, ExportExecutionContextResolver contexts,
            SpreadsheetPort spreadsheets, ExchangeFilePort files, ResumableStepExecutor steps,
            DataExchangeProperties properties, ObjectMapper mapper) {
        return new DataExchangeExportAsyncJobHandler(templates, queries, sources, published, contexts,
                spreadsheets, files, steps, properties, mapper);
    }
}
