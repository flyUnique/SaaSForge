package io.saasforge.reporting.adapter.file;

import io.saasforge.file.application.DeleteInternalFilesCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class FileModuleReportRetentionTest {
    @Test
    void deletionUsesTheFileOwnerWithAnExactAppTenantSnapshotBindingAndJobReference() {
        var files = mock(FileApplicationService.class);
        var app = new AppContext(11L, "report-app", "Report app", 1L);
        var adapter = new FileModuleReportFileAdapter(files, appId -> app);
        adapter.deleteSnapshotPayload(new ReportFilePort.DeleteRequest(11L, 22L, 33L, 44L));
        verify(files).deleteInternal(new DeleteInternalFilesCommand(22L, "REPORT_SNAPSHOT", "33", Set.of("PAYLOAD"),
                        "Expired report snapshot payload"),
                new InternalFileExecutionContext(app, "report-retention-job:44:snapshot:33"));
    }
}
