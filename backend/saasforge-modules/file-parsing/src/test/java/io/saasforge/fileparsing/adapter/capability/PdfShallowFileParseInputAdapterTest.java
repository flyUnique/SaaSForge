package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseInputInspection;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfShallowFileParseInputAdapterTest {

    private final PdfShallowFileParseInputAdapter adapter = new PdfShallowFileParseInputAdapter();

    @Test
    void recognizesPdfHeaderButDoesNotMarkPdfAsLocallyProcessable() {
        FileParseInputInspection inspection = adapter.inspect(
                "application/pdf",
                "%PDF-1.7\n%".getBytes(StandardCharsets.US_ASCII)
        );

        assertThat(inspection.canonicalContentType()).isEqualTo("application/pdf");
        assertThat(inspection.pageCount()).isEqualTo(1);
        assertThat(inspection.maxPixelsPerPage()).isZero();
        assertThat(inspection.locallyProcessable()).isFalse();
    }

    @Test
    void rejectsPdfContentTypeWhenHeaderIsNotPdf() {
        assertThatThrownBy(() -> adapter.inspect("application/pdf", "not-pdf".getBytes(StandardCharsets.US_ASCII)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("magic");
    }
}
