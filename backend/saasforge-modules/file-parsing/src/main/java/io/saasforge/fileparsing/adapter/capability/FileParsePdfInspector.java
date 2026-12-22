package io.saasforge.fileparsing.adapter.capability;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

import java.io.IOException;

public class FileParsePdfInspector {

    private static final String EMPTY_USER_PASSWORD = "";

    public Inspection inspect(byte[] bytes, Policy policy) {
        if (bytes == null) {
            throw new IllegalArgumentException("bytes must not be null");
        }
        try (PDDocument document = openReadablePdf(bytes)) {
            int pageCount = document.getNumberOfPages();
            if (pageCount < 1) {
                throw rejected("FILE_PARSE_PDF_DAMAGED", "PDF has no pages");
            }
            if (pageCount > policy.maxPages()) {
                throw rejected("FILE_PARSE_PDF_PAGE_LIMIT_EXCEEDED", "PDF page count exceeds policy");
            }
            return new Inspection(pageCount);
        } catch (InvalidPasswordException exception) {
            throw rejected("FILE_PARSE_PDF_ENCRYPTED", "encrypted PDF is not supported", exception);
        } catch (IOException exception) {
            throw rejected("FILE_PARSE_PDF_DAMAGED", "PDF cannot be read", exception);
        }
    }

    PDDocument openReadablePdf(byte[] bytes) throws IOException {
        return Loader.loadPDF(bytes, EMPTY_USER_PASSWORD);
    }

    private static FileParseInputRejectedException rejected(String code, String message) {
        return new FileParseInputRejectedException(code, message);
    }

    private static FileParseInputRejectedException rejected(String code, String message, Throwable cause) {
        return new FileParseInputRejectedException(code, message, cause);
    }

    public record Policy(int maxPages) {

        public Policy {
            if (maxPages < 1) {
                throw new IllegalArgumentException("maxPages must be positive");
            }
        }
    }

    public record Inspection(int pageCount) {

        public Inspection {
            if (pageCount < 1) {
                throw new IllegalArgumentException("pageCount must be positive");
            }
        }
    }
}
