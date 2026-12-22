package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.adapter.retention.ReportRuntimeRetentionContributor;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ReportingRetentionAutoConfigurationTest {
    @Test
    void ownerFilePortIsResolvedWithoutAnAutoConfigurationOrderingCycle() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ReportingOperationsAutoConfiguration.class))
                .withBean(ReportExecutionRepository.class, () -> mock(ReportExecutionRepository.class))
                .withBean(ReportResultSnapshotRepository.class, () -> mock(ReportResultSnapshotRepository.class))
                .withBean(TransactionOperations.class, () -> mock(TransactionOperations.class))
                .withBean(ReportFilePort.class, () -> mock(ReportFilePort.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(ReportRuntimeRetentionContributor.class));
    }
}
