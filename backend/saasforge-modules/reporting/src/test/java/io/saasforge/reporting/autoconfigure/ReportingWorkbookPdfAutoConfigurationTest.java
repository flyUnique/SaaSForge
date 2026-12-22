package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.adapter.render.WorkbookPdfArtifactRenderAdapter;
import io.saasforge.reporting.application.export.ReportWorkbookXlsxAssembler;
import io.saasforge.reporting.application.port.ReportArtifactRenderPort;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ReportingWorkbookPdfAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                        () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(ReportingWorkbookPdfAutoConfiguration.class))

            .withBean(ReportResultSnapshotRepository.class, () -> mock(ReportResultSnapshotRepository.class))
            .withBean(ReportVersionRepository.class, () -> mock(ReportVersionRepository.class))
            .withBean(ReportWorkbookXlsxAssembler.class, () -> mock(ReportWorkbookXlsxAssembler.class));
    @Test void registersGenericWorkbookPdfWhenItsProjectionIsAvailable() {
        runner.run(context -> assertThat(context.getBean(ReportArtifactRenderPort.class)).isInstanceOf(WorkbookPdfArtifactRenderAdapter.class));
    }
    @Test void respectsCustomRenderer() {
        var custom = mock(ReportArtifactRenderPort.class);
        runner.withBean(ReportArtifactRenderPort.class, () -> custom).run(context -> assertThat(context.getBean(ReportArtifactRenderPort.class)).isSameAs(custom));
    }
}
