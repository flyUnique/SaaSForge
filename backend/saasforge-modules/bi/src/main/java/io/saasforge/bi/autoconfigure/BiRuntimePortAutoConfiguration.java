package io.saasforge.bi.autoconfigure;

import io.saasforge.bi.adapter.cache.caffeine.CaffeineBiQueryCache;
import io.saasforge.bi.adapter.file.FileApplicationBiExportAdapter;
import io.saasforge.bi.adapter.logging.Slf4jBiRuntimeLog;
import io.saasforge.bi.adapter.metrics.MicrometerBiMetrics;
import io.saasforge.bi.application.port.BiExportFilePort;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.NoopBiMetrics;
import io.saasforge.bi.application.port.BiQueryCache;
import io.saasforge.bi.application.port.BiRuntimeLog;
import io.saasforge.bi.config.BiProperties;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(
        after = {FileRuntimeAutoConfiguration.class, EventRuntimeAutoConfiguration.class},
        before = BiApplicationAutoConfiguration.class
)
@EnableConfigurationProperties(BiProperties.class)
public class BiRuntimePortAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    Clock biRuntimeClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(BiMetrics.class)
    BiMetrics biMetrics(ObjectProvider<MeterRegistry> registry) {
        MeterRegistry meterRegistry = registry.getIfAvailable();
        if (meterRegistry != null) {
            return new MicrometerBiMetrics(meterRegistry);
        }
        return NoopBiMetrics.INSTANCE;
    }

    @Bean
    @ConditionalOnMissingBean(BiRuntimeLog.class)
    BiRuntimeLog biRuntimeLog() {
        return new Slf4jBiRuntimeLog();
    }

    @Bean
    @ConditionalOnMissingBean(BiExportFilePort.class)
    @ConditionalOnBean(FileApplicationService.class)
    BiExportFilePort biExportFilePort(FileApplicationService files) {
        return new FileApplicationBiExportAdapter(files);
    }

    @Bean
    @ConditionalOnMissingBean(BiQueryCache.class)
    BiQueryCache biQueryCache(BiProperties properties) {
        properties.validate();
        return new CaffeineBiQueryCache(
                properties.getCache().getMaximumBytes(),
                properties.getCache().getMaximumEntryBytes(),
                properties.getCache().getMaximumEntryCells());
    }
}
