package io.saasforge.retention.autoconfigure;

import io.saasforge.retention.adapter.metrics.DataRetentionMetrics;
import io.saasforge.retention.adapter.metrics.MicrometerDataRetentionMetrics;
import io.saasforge.retention.application.DataRetentionProperties;
import io.saasforge.retention.application.RetentionPolicyRegistry;
import io.saasforge.retention.application.RetentionTargetCatalog;
import io.saasforge.retention.port.RetentionCleanupContributor;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.List;

@AutoConfiguration
@EnableConfigurationProperties(DataRetentionProperties.class)
public class DataRetentionCoreAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock dataRetentionClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(DataRetentionMetrics.class)
    public DataRetentionMetrics dataRetentionMetrics(ObjectProvider<MeterRegistry> meterRegistry) {
        MeterRegistry registry = meterRegistry.getIfAvailable();
        return registry == null ? DataRetentionMetrics.noop() : new MicrometerDataRetentionMetrics(registry);
    }

    @Bean
    @ConditionalOnMissingBean(RetentionPolicyRegistry.class)
    public RetentionPolicyRegistry retentionPolicyRegistry(
            List<RetentionCleanupContributor> contributors,
            DataRetentionProperties properties
    ) {
        return new RetentionPolicyRegistry(contributors, properties);
    }

    @Bean
    @ConditionalOnMissingBean(RetentionTargetCatalog.class)
    public RetentionTargetCatalog retentionTargetCatalog(RetentionPolicyRegistry policies) {
        return new RetentionTargetCatalog(policies);
    }
}
