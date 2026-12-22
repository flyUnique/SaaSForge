package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportShareLinkPort;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.share.ReportSnapshotShareApplicationService;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = ReportingRuntimeAutoConfiguration.class)
public class ReportingSnapshotSharingAutoConfiguration {

    @Bean
    @ConditionalOnBean({ReportShareLinkPort.class, ReportAccessPolicy.class, ReportSnapshotAccessAuthorizer.class, ReportResultSnapshotRepository.class, ReportSnapshotStore.class, ReportVersionRepository.class, Clock.class})
    @ConditionalOnMissingBean
    ReportSnapshotShareApplicationService reportSnapshotShareApplicationService(
            ReportAccessPolicy accessPolicy, ReportSnapshotAccessAuthorizer authorizer,
            ReportResultSnapshotRepository snapshots,
            ReportShareLinkPort links,
            ReportSnapshotStore snapshotStore, ReportVersionRepository versions, Clock clock,
            ObjectProvider<ReportNotificationPort> notifications
    ) {
        return new ReportSnapshotShareApplicationService(
                accessPolicy,
                authorizer,
                snapshots,
                links,
                snapshotStore,
                versions,
                clock,
                ReportingApplicationAutoConfiguration.lateBoundNotifications(notifications));
    }
}
