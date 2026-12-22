package io.saasforge.reporting.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.autoconfigure.DataExchangeRuntimeAutoConfiguration;
import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.export.ReportExportApplicationService;
import io.saasforge.reporting.application.export.ReportWorkbookXlsxAssembler;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.application.port.ReportArtifactRenderPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaPolicy;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ReportingExportAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                        () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(ReportingExportAutoConfiguration.class))
            ;

    @Test
    void registersExportServiceWhenRequiredRuntimePortsAreAvailable() {
        runner.withBean(ReportExportRepository.class, () -> mock(ReportExportRepository.class))
                .withBean(ReportExecutionRepository.class, () -> mock(ReportExecutionRepository.class))
                .withBean(ReportResultSnapshotRepository.class, () -> mock(ReportResultSnapshotRepository.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(ReportAccessPolicy.class, ReportAccessPolicy::new)
                .withBean(ReportCanonicalJson.class, ReportCanonicalJson::new)
                .withBean(ReportSecurityDigests.class,
                        () -> new ReportSecurityDigests(new ReportCanonicalJson()))
                .withBean(ReportSnapshotAccessAuthorizer.class,
                        () -> mock(ReportSnapshotAccessAuthorizer.class))
                .withBean(ReportSnapshotApplicationService.class,
                        () -> mock(ReportSnapshotApplicationService.class))
                .withBean(ReportRendererCatalog.class, () -> mock(ReportRendererCatalog.class))
                .withBean(ReportRuntimeQuotaPolicy.class, () -> mock(ReportRuntimeQuotaPolicy.class))
                .withBean(TransactionOperations.class, () -> mock(TransactionOperations.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean("reportingIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 900L)
                .run(context -> assertThat(context).hasSingleBean(ReportExportApplicationService.class));
    }

    @Test
    void registersExportServiceWhenArtifactRenderPortIsAvailable() {
        runner.withBean(ReportExportRepository.class, () -> mock(ReportExportRepository.class))
                .withBean(ReportExecutionRepository.class, () -> mock(ReportExecutionRepository.class))
                .withBean(ReportResultSnapshotRepository.class, () -> mock(ReportResultSnapshotRepository.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(ReportAccessPolicy.class, ReportAccessPolicy::new)
                .withBean(ReportCanonicalJson.class, ReportCanonicalJson::new)
                .withBean(ReportSecurityDigests.class,
                        () -> new ReportSecurityDigests(new ReportCanonicalJson()))
                .withBean(ReportSnapshotAccessAuthorizer.class,
                        () -> mock(ReportSnapshotAccessAuthorizer.class))
                .withBean(ReportSnapshotApplicationService.class,
                        () -> mock(ReportSnapshotApplicationService.class))
                .withBean(ReportRendererCatalog.class, () -> mock(ReportRendererCatalog.class))
                .withBean(ReportArtifactRenderPort.class, () -> mock(ReportArtifactRenderPort.class))
                .withBean(ReportRuntimeQuotaPolicy.class, () -> mock(ReportRuntimeQuotaPolicy.class))
                .withBean(TransactionOperations.class, () -> mock(TransactionOperations.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean("reportingIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 900L)
                .run(context -> assertThat(context).hasSingleBean(ReportExportApplicationService.class));
    }

    @Test
    void registersWorkbookAssemblerFromSeparateSpreadsheetConfiguration() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                        () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(ReportingExportSpreadsheetAutoConfiguration.class))

                .withBean(SpreadsheetPort.class, () -> mock(SpreadsheetPort.class))
                .withBean(ReportResultSnapshotRepository.class, () -> mock(ReportResultSnapshotRepository.class))
                .withBean(ReportVersionRepository.class, () -> mock(ReportVersionRepository.class))
                .withBean(ReportSnapshotStore.class, () -> mock(ReportSnapshotStore.class))
                .run(context -> assertThat(context).hasSingleBean(ReportWorkbookXlsxAssembler.class));
    }

    @Test
    void registersWorkbookAssemblerAfterDataExchangeProvidesSpreadsheetPort() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                        () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(
                        ReportingExportSpreadsheetAutoConfiguration.class,
                        DataExchangeRuntimeAutoConfiguration.class, io.saasforge.dataexchange.autoconfigure.DataExchangeApplicationAutoConfiguration.class))

                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(ReportResultSnapshotRepository.class, () -> mock(ReportResultSnapshotRepository.class))
                .withBean(ReportVersionRepository.class, () -> mock(ReportVersionRepository.class))
                .withBean(ReportSnapshotStore.class, () -> mock(ReportSnapshotStore.class))
                .run(context -> assertThat(context).hasSingleBean(ReportWorkbookXlsxAssembler.class));
    }

    @Test
    void registersWorkbookAssemblerAfterReportingFileConfigurationProvidesSnapshotStore() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                        () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(
                        ReportingExportSpreadsheetAutoConfiguration.class,
                        ReportingFileAutoConfiguration.class))

                .withBean(ReportCanonicalJson.class, ReportCanonicalJson::new)
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(SpreadsheetPort.class, () -> mock(SpreadsheetPort.class))
                .withBean(ReportResultSnapshotRepository.class, () -> mock(ReportResultSnapshotRepository.class))
                .withBean(ReportVersionRepository.class, () -> mock(ReportVersionRepository.class))
                .run(context -> assertThat(context).hasSingleBean(ReportWorkbookXlsxAssembler.class));
    }
}
