package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskPersistenceAutoConfiguration;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.adapter.retention.DataExchangeAsyncJobRetentionGuard;
import io.saasforge.dataexchange.adapter.retention.DataExchangeExportAcceptanceRetention;
import io.saasforge.dataexchange.adapter.retention.DataExchangeRetentionContributor;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExportAcceptanceRepository;
import io.saasforge.file.port.StorageWriteRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {
        AsyncTaskPersistenceAutoConfiguration.class,
        AsyncTaskRuntimeAutoConfiguration.class,
        DataExchangeRuntimeAutoConfiguration.class
})
@ConditionalOnBean(AsyncJobRepository.class)
public class DataExchangeRetentionAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(DataExchangeAsyncJobRetentionGuard.class)
    public DataExchangeAsyncJobRetentionGuard dataExchangeAsyncJobRetentionGuard(AsyncJobRepository jobs) {
        return new DataExchangeAsyncJobRetentionGuard(jobs);
    }

    @Bean
    @ConditionalOnBean(ExportAcceptanceRepository.class)
    @ConditionalOnMissingBean(DataExchangeExportAcceptanceRetention.class)
    public DataExchangeExportAcceptanceRetention dataExchangeExportAcceptanceRetention(
            ExportAcceptanceRepository acceptances, ObjectProvider<StorageWriteRepository> writes) {
        return new DataExchangeExportAcceptanceRetention(acceptances, writes::getIfAvailable);
    }

    @Bean
    @ConditionalOnBean({ExchangeFilePort.class, AsyncJobControlService.class})
    @ConditionalOnMissingBean(DataExchangeRetentionContributor.class)
    public DataExchangeRetentionContributor dataExchangeRetentionContributor(
            AsyncJobRepository jobs,
            ExchangeFilePort files,
            AsyncJobControlService control,
            ObjectProvider<DataExchangeExportAcceptanceRetention> exportAcceptances
    ) {
        return new DataExchangeRetentionContributor(jobs, files, control, exportAcceptances::getIfAvailable);
    }
}
