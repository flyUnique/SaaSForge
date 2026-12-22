package io.saasforge.reporting.autoconfigure;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.reporting.adapter.async.ReportExportAsyncJobHandler;
import io.saasforge.reporting.adapter.async.TransactionalReportExportCompletion;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.export.ReportExportWorkerService;
import io.saasforge.reporting.application.export.ReportWorkbookXlsxAssembler;
import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportArtifactRenderPort;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

@AutoConfiguration(after = ReportingExportSpreadsheetAutoConfiguration.class)
@ConditionalOnBean({ReportExportRepository.class, ReportVersionRepository.class,
        ReportWorkbookXlsxAssembler.class, ReportFilePort.class, ReportExecutionContextPort.class,
        ReportSnapshotAccessAuthorizer.class, ReportSnapshotApplicationService.class, Clock.class,
        AsyncJobRepository.class, PlatformTransactionManager.class})
public class ReportingExportWorkerAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ReportExportWorkerService reportExportWorkerService(ReportExportRepository exports,
                                                        ReportVersionRepository versions,
                                                        ReportWorkbookXlsxAssembler assembler,
                                                        ObjectProvider<ReportArtifactRenderPort> artifactRenderer,
                                                        ReportFilePort files,
                                                        ReportExecutionContextPort contexts,
                                                        ReportSnapshotAccessAuthorizer authorizer,
                                                        ReportSnapshotApplicationService snapshots,
                                                        ObjectProvider<ReportNotificationPort> notifications,
                                                        ObjectProvider<io.saasforge.reporting.application.business.ReportBusinessSnapshotApplicationService> business,
                                                        AsyncJobRepository jobs,
                                                        PlatformTransactionManager transactions,
                                                        Clock clock) {
        ReportArtifactRenderPort availableRenderer = artifactRenderer.getIfAvailable();
        return new ReportExportWorkerService(exports, versions, assembler, availableRenderer, files, contexts,
                authorizer, snapshots, clock,
                ReportingApplicationAutoConfiguration.lateBoundNotifications(notifications), business::getIfAvailable,
                new TransactionalReportExportCompletion(jobs, exports, transactions, clock));
    }

    @Bean
    @ConditionalOnMissingBean
    ReportExportAsyncJobHandler reportExportAsyncJobHandler(ReportExportWorkerService worker) {
        return new ReportExportAsyncJobHandler(worker);
    }
}
