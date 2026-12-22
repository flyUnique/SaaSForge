package io.saasforge.pdf.port;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

public interface PdfDocumentInspectionPort {

    PdfDocumentMetadata inspect(byte[] pdfBytes);

    record PdfDocumentMetadata(int pageCount, List<PdfPageMetadata> pages) {

        public PdfDocumentMetadata {
            Objects.requireNonNull(pages, "pages must not be null");
            pages = List.copyOf(pages);
        }
    }

    record PdfPageMetadata(int pageNo, BigDecimal width, BigDecimal height, int rotation) {

        public PdfPageMetadata {
            Objects.requireNonNull(width, "width must not be null");
            Objects.requireNonNull(height, "height must not be null");
        }
    }
}
