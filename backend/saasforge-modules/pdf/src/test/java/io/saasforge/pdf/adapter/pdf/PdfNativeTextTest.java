package io.saasforge.pdf.adapter.pdf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;

class PdfNativeTextTest {
    @Test
    void extractsFullNativeTextAndEnforcesInputPagesAndOutputBounds() throws Exception {
        byte[] bytes = pdf("Native source text", 2);
        assertThat(PdfNativeText.extract(bytes, 10000, 2, 100)).contains("Native source text");
        assertThatThrownBy(() -> PdfNativeText.extract(bytes, 10, 2, 100))
                .hasMessage("PDF_INPUT_TOO_LARGE");
        assertThatThrownBy(() -> PdfNativeText.extract(bytes, 10000, 1, 100))
                .hasMessage("PDF_PAGE_LIMIT");
        assertThatThrownBy(() -> PdfNativeText.extract(bytes, 10000, 2, 5))
                .hasMessage("PDF_TEXT_TOO_LARGE");
    }

    @Test
    void rejectsScannedEmptyAndCorruptDocuments() throws Exception {
        byte[] blank = pdf(null, 1);
        assertThatThrownBy(() -> PdfNativeText.extract(blank, 10000, 2, 100))
                .hasMessage("PDF_NATIVE_TEXT_UNAVAILABLE");
        assertThatThrownBy(() -> PdfNativeText.extract(new byte[] {1, 2, 3}, 10000, 2, 100))
                .hasMessage("PDF_INVALID");
    }

    private byte[] pdf(String text, int pages) throws Exception {
        try (var doc = new PDDocument();
                var out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                var page = new PDPage();
                doc.addPage(page);
                if (text != null)
                    try (var stream = new PDPageContentStream(doc, page)) {
                        stream.beginText();
                        stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                        stream.newLineAtOffset(20, 700);
                        stream.showText(text);
                        stream.endText();
                    }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
