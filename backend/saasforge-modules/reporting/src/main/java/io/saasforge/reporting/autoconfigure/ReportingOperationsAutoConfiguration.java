package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.adapter.metrics.MicrometerReportingMetrics;
import io.saasforge.reporting.adapter.retention.ReportRuntimeRetentionContributor;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.config.ReportingProperties;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionOperations;

@AutoConfiguration(
        after = ReportingApplicationAutoConfiguration.class,
        before = ReportingRuntimeAutoConfiguration.class
)
@EnableConfigurationProperties(ReportingProperties.class)
public class ReportingOperationsAutoConfiguration {

    @Bean
    @ConditionalOnBean(MeterRegistry.class)
    @ConditionalOnMissingBean(ReportingMetrics.class)
    MicrometerReportingMetrics reportingMetrics(MeterRegistry meterRegistry) {
        return new MicrometerReportingMetrics(meterRegistry);
    }

    @Bean
    @ConditionalOnBean({
            ReportExecutionRepository.class,
            ReportResultSnapshotRepository.class,
            TransactionOperations.class
    })
    @ConditionalOnMissingBean(ReportRuntimeRetentionContributor.class)
    ReportRuntimeRetentionContributor reportRuntimeRetentionContributor(
            ReportExecutionRepository executions,
            ReportResultSnapshotRepository snapshots,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.reporting.application.port.ReportFilePort> files,
            TransactionOperations transactions
    ) {
        return new ReportRuntimeRetentionContributor(executions, snapshots, files::getObject, transactions);
    }
}
