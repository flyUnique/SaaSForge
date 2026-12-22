package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportShareLinkPort;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.share.ReportSnapshotShareApplicationService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ReportingSnapshotSharingAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ReportingSnapshotSharingAutoConfiguration.class))
            .withBean(ReportShareLinkPort.class, () -> mock(ReportShareLinkPort.class));

    @Test
    void customSharePortWithoutReportRuntimeDoesNotCreateAcceptingService() {
        runner.run(context -> assertThat(context).hasNotFailed()
                .doesNotHaveBean(ReportSnapshotShareApplicationService.class));
    }

    @Test
    void customSharePortWithActualDependenciesNeedsNoModuleConfiguration() {
        runner.withBean(ReportAccessPolicy.class, ReportAccessPolicy::new)
                .withBean(ReportSnapshotAccessAuthorizer.class, () -> mock(ReportSnapshotAccessAuthorizer.class))
                .withBean(ReportResultSnapshotRepository.class, () -> mock(ReportResultSnapshotRepository.class))
                .withBean(ReportSnapshotStore.class, () -> mock(ReportSnapshotStore.class))
                .withBean(ReportVersionRepository.class, () -> mock(ReportVersionRepository.class))
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> assertThat(context).hasNotFailed()
                        .hasSingleBean(ReportSnapshotShareApplicationService.class));
    }
}
