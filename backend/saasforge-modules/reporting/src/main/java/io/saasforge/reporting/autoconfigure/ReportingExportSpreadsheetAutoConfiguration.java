package io.saasforge.reporting.autoconfigure;

import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.reporting.adapter.spreadsheet.DataExchangeReportSpreadsheetAdapter;
import io.saasforge.reporting.application.export.ReportWorkbookXlsxAssembler;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportSpreadsheetPort;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {
        ReportingPersistenceAutoConfiguration.class,
        ReportingRuntimeAutoConfiguration.class,
        ReportingFileAutoConfiguration.class
}, afterName = "io.saasforge.dataexchange.autoconfigure.DataExchangeRuntimeAutoConfiguration")
@ConditionalOnBean({SpreadsheetPort.class, ReportResultSnapshotRepository.class, ReportVersionRepository.class, ReportSnapshotStore.class})
public class ReportingExportSpreadsheetAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ReportSpreadsheetPort reportSpreadsheetPort(SpreadsheetPort spreadsheets) {
        return new DataExchangeReportSpreadsheetAdapter(spreadsheets);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportWorkbookXlsxAssembler reportWorkbookXlsxAssembler(ReportSpreadsheetPort spreadsheets,
                                                             ReportSnapshotStore snapshots) {
        return new ReportWorkbookXlsxAssembler(spreadsheets, snapshots);
    }
}
