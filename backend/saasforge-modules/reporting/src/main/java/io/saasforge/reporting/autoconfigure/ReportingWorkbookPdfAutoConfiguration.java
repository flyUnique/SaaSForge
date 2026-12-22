package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.adapter.render.WorkbookPdfArtifactRenderAdapter;
import io.saasforge.reporting.application.export.ReportWorkbookXlsxAssembler;
import io.saasforge.reporting.application.port.ReportArtifactRenderPort;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = ReportingExportSpreadsheetAutoConfiguration.class,
        before = {ReportingExportAutoConfiguration.class, ReportingExportWorkerAutoConfiguration.class})
@ConditionalOnBean({ReportResultSnapshotRepository.class, ReportVersionRepository.class, ReportWorkbookXlsxAssembler.class})
public class ReportingWorkbookPdfAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(ReportArtifactRenderPort.class)
    ReportArtifactRenderPort workbookPdfArtifactRenderer(ReportResultSnapshotRepository snapshots,
                                                        ReportVersionRepository versions, ReportWorkbookXlsxAssembler projection) {
        return new WorkbookPdfArtifactRenderAdapter(snapshots, versions, projection);
    }
}
