package io.saasforge.contract.application;

import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Shared native PDF inspection and bounded metadata normalization for every conversion adapter. */
public final class ContractPdfInspectionSupport {
    private static final String PDF_CONTENT_TYPE = "application/pdf";
    private static final int MAX_DECIMAL_INPUT_LENGTH = 256;
    private static final int MAX_DECIMAL_PRECISION = 128;
    private static final int MAX_DECIMAL_ABSOLUTE_SCALE = 128;
    private ContractPdfInspectionSupport() { }
    public static PdfDocumentInspectionPort.PdfDocumentMetadata inspect(PdfDocumentInspectionPort inspectionPort, byte[] pdfContent) {
        try {
            PdfDocumentInspectionPort.PdfDocumentMetadata metadata = inspectionPort.inspect(pdfContent.clone());
            if (metadata == null || metadata.pageCount() < 1 || metadata.pages().size() != metadata.pageCount()) {
                throw ContractException.previewPdfInvalid();
            }
            return metadata;
        } catch (ContractException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw ContractException.previewPdfInvalid();
        }
    }

    public static List<ContractPdfDocument.Page> normalizedPages(
            PdfDocumentInspectionPort.PdfDocumentMetadata metadata
    ) {
        try {
            List<ContractPdfDocument.Page> pages = new ArrayList<>(metadata.pageCount());
            for (PdfDocumentInspectionPort.PdfPageMetadata page : metadata.pages()) {
                pages.add(new ContractPdfDocument.Page(
                        page.pageNo(),
                        decimal(page.width()),
                        decimal(page.height()),
                        page.rotation()
                ));
            }
            return List.copyOf(pages);
        } catch (RuntimeException exception) {
            throw ContractException.previewPdfInvalid();
        }
    }

    public static boolean isPdf(String contentType) {
        int separator = contentType.indexOf(';');
        String mediaType = (separator < 0 ? contentType : contentType.substring(0, separator)).trim();
        return PDF_CONTENT_TYPE.equalsIgnoreCase(mediaType);
    }

    public static String pdfFilename(String filename) {
        int slash = Math.max(filename.lastIndexOf('/'), filename.lastIndexOf('\\'));
        int dot = filename.lastIndexOf('.');
        return (dot > slash + 1 ? filename.substring(0, dot) : filename) + ".pdf";
    }

    public static String decimal(java.math.BigDecimal value) {
        java.math.BigDecimal checked = bounded(Objects.requireNonNull(
                value, "decimal value must not be null"));
        if (checked.signum() == 0) {
            return "0";
        }
        java.math.BigDecimal stripped = bounded(checked.stripTrailingZeros());
        return stripped.toPlainString();
    }

    public static String decimal(String value) {
        if (value == null || value.length() > MAX_DECIMAL_INPUT_LENGTH || value.isBlank()) {
            throw new IllegalArgumentException("provider decimal exceeds the input limit");
        }
        try {
            return decimal(new java.math.BigDecimal(value));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("provider decimal is invalid", exception);
        }
    }

    private static java.math.BigDecimal bounded(java.math.BigDecimal value) {
        int scale = value.scale();
        int precision = value.precision();
        long exponent = (long) precision - scale - 1L;
        if (scale < -MAX_DECIMAL_ABSOLUTE_SCALE
                || scale > MAX_DECIMAL_ABSOLUTE_SCALE
                || precision > MAX_DECIMAL_PRECISION
                || exponent < -MAX_DECIMAL_ABSOLUTE_SCALE
                || exponent > MAX_DECIMAL_ABSOLUTE_SCALE) {
            throw new IllegalArgumentException("provider decimal exceeds the normalization limit");
        }
        return value;
    }

}
