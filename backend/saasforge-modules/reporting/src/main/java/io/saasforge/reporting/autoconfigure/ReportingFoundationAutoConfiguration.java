package io.saasforge.reporting.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.reporting.config.ReportingProperties;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

@AutoConfiguration
@EnableConfigurationProperties(ReportingProperties.class)
public class ReportingFoundationAutoConfiguration {

    public ReportingFoundationAutoConfiguration(ReportingProperties properties) {
        properties.validate();
    }

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock reportingClock() {
        return Clock.systemUTC();
    }

    @Bean(name = "reportingIdSupplier")
    @ConditionalOnMissingBean(name = "reportingIdSupplier")
    public Supplier<Long> reportingIdSupplier() {
        return MybatisPlusIdGenerator::nextId;
    }

    @Bean(name = "reportingDatasetExecutor", destroyMethod = "shutdown")
    @ConditionalOnMissingBean(name = "reportingDatasetExecutor")
    public ThreadPoolExecutor reportingDatasetExecutor(ReportingProperties properties) {
        int concurrency = properties.getRuntime().getDatasetConcurrency();
        return new ThreadPoolExecutor(
                concurrency,
                concurrency,
                0L,
                TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(),
                new ReportingDatasetThreadFactory()
        );
    }

    private static final class ReportingDatasetThreadFactory implements ThreadFactory {

        private final AtomicInteger sequence = new AtomicInteger();

        @Override
        public Thread newThread(Runnable task) {
            Thread thread = new Thread(task, "reporting-dataset-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }
}
