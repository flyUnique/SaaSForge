package io.saasforge.retention.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.retention.adapter.asynctask.AsyncJobRetentionScanProgressStore;
import io.saasforge.retention.application.RetentionScanProgressStore;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = {DataRetentionCoreAutoConfiguration.class, AsyncTaskRuntimeAutoConfiguration.class})
@ConditionalOnBean({AsyncJobRepository.class, AsyncJobProgressService.class})
public class DataRetentionJobProgressAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(RetentionScanProgressStore.class)
    public RetentionScanProgressStore retentionScanProgressStore(AsyncJobRepository jobs, AsyncJobProgressService progress, Clock clock) {
        return new AsyncJobRetentionScanProgressStore(jobs, progress, clock);
    }
}
