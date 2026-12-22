package io.saasforge.retention.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.retention.adapter.asynctask.AsyncJobRetentionScanProgressStore;
import io.saasforge.retention.application.RetentionScanProgressStore;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DataRetentionJobProgressAutoConfigurationTest {
    @Test void usesTheExistingAsyncJobProgressApplicationService() {
        var jobs = mock(AsyncJobRepository.class);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(DataRetentionJobProgressAutoConfiguration.class))
                .withBean(Clock.class, Clock::systemUTC).withBean(AsyncJobRepository.class, () -> jobs)
                .withBean(AsyncJobProgressService.class, () -> new AsyncJobProgressService(jobs, Clock.systemUTC()))
                .run(context -> assertThat(context.getBean(RetentionScanProgressStore.class)).isInstanceOf(AsyncJobRetentionScanProgressStore.class));
    }
    @Test void doesNotCreateAnInMemoryFallbackWhenDurableAsyncJobsAreUnavailable() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(DataRetentionJobProgressAutoConfiguration.class))
                .run(context -> assertThat(context).doesNotHaveBean(RetentionScanProgressStore.class));
    }
}
