package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.domain.business.ReportBusinessReference;
import io.saasforge.reporting.application.business.ReportBusinessSnapshotApplicationService;
import io.saasforge.reporting.application.business.ReportBusinessSnapshotBinding;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.port.ReportBusinessSnapshotAccessPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Optional;
import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ReportingBusinessSnapshotAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                        () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(ReportingBusinessSnapshotAutoConfiguration.class));

    @Test
    void completeRuntimeRegistersBusinessServiceAndDeniesUnconfiguredBusinessAccess() {
        required(runner).run(context -> {
            assertThat(context).hasSingleBean(ReportBusinessSnapshotApplicationService.class)
                    .hasSingleBean(ReportBusinessSnapshotAccessPort.class);
            assertThat(context.getBean(ReportBusinessSnapshotAccessPort.class)
                    .authorizeView(null, new ReportBusinessReference("test_record", 42L))).isEmpty();
        });
    }

    @Test
    void explicitlyConfiguredBusinessPolicyOverridesDefaultDeny() {
        ReportBusinessReference reference = new ReportBusinessReference("test_record", 42L);
        ReportBusinessSnapshotAccessPort access = (context, requested) -> Optional.of(
                new ReportBusinessSnapshotBinding(reference, 2L, 20L, 700L));
        required(runner).withBean(ReportBusinessSnapshotAccessPort.class, () -> access)
                .run(context -> assertThat(context.getBean(ReportBusinessSnapshotAccessPort.class)).isSameAs(access));
    }

    @Test
    void incompleteRuntimeDoesNotRegisterBusinessServices() {
        runner.run(context -> assertThat(context).doesNotHaveBean(ReportBusinessSnapshotApplicationService.class));
    }

    @Test
    void storeProvidedByFileAutoConfigurationIsAvailableBeforeBusinessConditions() {
        runner.withConfiguration(AutoConfigurations.of(ReportingFileAutoConfiguration.class))
                .withBean(ReportCanonicalJson.class, ReportCanonicalJson::new)
                .withBean(ReportSnapshotApplicationService.class, () -> mock(ReportSnapshotApplicationService.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ReportVersionRepository.class, () -> mock(ReportVersionRepository.class))
                .withBean(ReportExecutionRepository.class, () -> mock(ReportExecutionRepository.class))
                .withBean(ReportResultSnapshotRepository.class, () -> mock(ReportResultSnapshotRepository.class))
                .run(context -> assertThat(context).hasSingleBean(ReportSnapshotStore.class)
                        .hasSingleBean(ReportBusinessSnapshotApplicationService.class));
    }

    private static ApplicationContextRunner required(ApplicationContextRunner runner) {
        return runner.withBean(ReportSnapshotApplicationService.class, () -> mock(ReportSnapshotApplicationService.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ReportVersionRepository.class, () -> mock(ReportVersionRepository.class))
                .withBean(ReportExecutionRepository.class, () -> mock(ReportExecutionRepository.class))
                .withBean(ReportResultSnapshotRepository.class, () -> mock(ReportResultSnapshotRepository.class))
                .withBean(ReportSnapshotStore.class, () -> mock(ReportSnapshotStore.class));
    }
}
