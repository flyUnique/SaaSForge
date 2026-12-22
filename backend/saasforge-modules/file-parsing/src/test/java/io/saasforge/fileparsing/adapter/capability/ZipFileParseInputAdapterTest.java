package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseInputInspection;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ZipFileParseInputAdapterTest {

    private final ZipFileParseInputAdapter adapter = new ZipFileParseInputAdapter();

    @Test
    void recognizesZipHeaderAsLocallyPreprocessableArchive() {
        FileParseInputInspection inspection = adapter.inspect(
                "application/zip",
                new byte[]{'P', 'K', 0x03, 0x04}
        );

        assertThat(inspection.canonicalContentType()).isEqualTo("application/zip");
        assertThat(inspection.pageCount()).isEqualTo(1);
        assertThat(inspection.maxPixelsPerPage()).isZero();
        assertThat(inspection.locallyProcessable()).isTrue();
    }

    @Test
    void rejectsZipContentTypeWhenHeaderIsNotZip() {
        assertThatThrownBy(() -> adapter.inspect("application/zip", "not-zip".getBytes()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("magic");
    }
}
