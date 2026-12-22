package io.saasforge.pdf.adapter.pdf;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

/** Bounded native text extraction; rendering and OCR remain separate capabilities. */
public final class PdfNativeText {
    private PdfNativeText() {}

    public static String extract(byte[] bytes, int maxInputBytes, int maxPages, int maxTextBytes) {
        if (maxInputBytes < 1 || maxPages < 1 || maxTextBytes < 1)
            throw new IllegalArgumentException("PDF_LIMIT_INVALID");
        if (bytes == null || bytes.length == 0) throw new IllegalArgumentException("PDF_INVALID");
        if (bytes.length > maxInputBytes) throw new IllegalArgumentException("PDF_INPUT_TOO_LARGE");
        try (var document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted()
                    || !document.getCurrentAccessPermission().canExtractContent()) {
                throw new IllegalArgumentException("PDF_EXTRACTION_DENIED");
            }
            if (document.getNumberOfPages() > maxPages)
                throw new IllegalArgumentException("PDF_PAGE_LIMIT");
            var bounded = new BoundedText(maxTextBytes);
            new PDFTextStripper().writeText(document, bounded);
            String text = bounded.value.toString();
            if (text.getBytes(StandardCharsets.UTF_8).length > maxTextBytes)
                throw new IllegalArgumentException("PDF_TEXT_TOO_LARGE");
            if (text.isBlank()) throw new IllegalArgumentException("PDF_NATIVE_TEXT_UNAVAILABLE");
            return text;
        } catch (IOException invalid) {
            throw new IllegalArgumentException("PDF_INVALID");
        }
    }

    private static final class BoundedText extends Writer {
        private final int limit;
        private final StringBuilder value = new StringBuilder();

        private BoundedText(int limit) {
            this.limit = limit;
        }

        @Override
        public void write(char[] buffer, int offset, int length) {
            if (length > limit - value.length())
                throw new IllegalArgumentException("PDF_TEXT_TOO_LARGE");
            value.append(buffer, offset, length);
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
    }
}
