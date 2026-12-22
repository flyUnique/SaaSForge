package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseInputInspection;
import io.saasforge.fileparsing.port.FileParseInputAdapter;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

public class PdfShallowFileParseInputAdapter implements FileParseInputAdapter {

    @Override
    public String adapterCode() {
        return "builtin.pdf-shallow-input";
    }

    @Override
    public Set<String> supportedContentTypes() {
        return Set.of("application/pdf");
    }

    @Override
    public FileParseInputInspection inspect(String contentType, byte[] header) {
        String canonicalContentType = canonicalContentType(contentType);
        if (!"application/pdf".equals(canonicalContentType)) {
            throw new IllegalArgumentException("unsupported pdf content type");
        }
        if (header == null || header.length < 5) {
            throw new IllegalArgumentException("file header is too short for pdf inspection");
        }
        String magic = new String(header, 0, 5, StandardCharsets.US_ASCII);
        if (!"%PDF-".equals(magic)) {
            throw new IllegalArgumentException("content type magic mismatch");
        }
        return new FileParseInputInspection("application/pdf", 1, 0, false);
    }

    private static String canonicalContentType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            throw new IllegalArgumentException("contentType must not be blank");
        }
        return contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
    }
}
