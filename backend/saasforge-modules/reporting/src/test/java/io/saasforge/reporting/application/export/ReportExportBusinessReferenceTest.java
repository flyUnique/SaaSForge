package io.saasforge.reporting.application.export;

import io.saasforge.reporting.domain.business.ReportBusinessReference;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.export.ReportExportFormat;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;

class ReportExportBusinessReferenceTest {
    @Test void persistsBusinessReferenceThroughEveryTransitionWhileLegacyExportRemainsPersonal() {
        var reference = new ReportBusinessReference("test-document", 90L);
        var export = ReportExport.queued(1L, 2L, 3L, 4L, "key", ReportExportFormat.XLSX, 5L, 6L, Instant.EPOCH, reference);
        assertThat(export.start(Instant.EPOCH).succeed("file", "digest", Instant.EPOCH).businessReference()).isEqualTo(reference);
        assertThat(export.start(Instant.EPOCH).fail("ERROR", "message", Instant.EPOCH).businessReference()).isEqualTo(reference);
        assertThat(export.cancel(Instant.EPOCH).businessReference()).isEqualTo(reference);
        assertThat(ReportExport.queued(1L, 2L, 3L, 4L, "key", ReportExportFormat.XLSX, 5L, 6L, Instant.EPOCH).businessReference()).isNull();
    }
}
