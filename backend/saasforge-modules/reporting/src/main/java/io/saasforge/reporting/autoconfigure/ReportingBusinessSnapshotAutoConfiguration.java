package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.application.business.ReportBusinessSnapshotApplicationService;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.port.ReportBusinessSnapshotAccessPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

@AutoConfiguration(after = {ReportingRuntimeAutoConfiguration.class, ReportingFileAutoConfiguration.class})
@ConditionalOnBean({ReportSnapshotApplicationService.class, ReportSnapshotStore.class,
        ReportExecutionRepository.class, ReportResultSnapshotRepository.class, ReportVersionRepository.class})
public class ReportingBusinessSnapshotAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ReportBusinessSnapshotAccessPort reportBusinessSnapshotAccessPort() {
        return ReportBusinessSnapshotAccessPort.denyAll();
    }

    @Bean
    @ConditionalOnMissingBean
    ReportBusinessSnapshotApplicationService reportBusinessSnapshotApplicationService(
            ReportBusinessSnapshotAccessPort access, ReportResultSnapshotRepository snapshots,
            ReportExecutionRepository executions, ReportSnapshotApplicationService viewer,
            ReportSnapshotStore store, ReportVersionRepository versions) {
        return new ReportBusinessSnapshotApplicationService(access, snapshots, executions, viewer, store, versions);
    }
}
