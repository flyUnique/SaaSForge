package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseInputInspection;
import io.saasforge.fileparsing.port.FileParseInputAdapter;

import java.util.Set;

public class ZipFileParseInputAdapter implements FileParseInputAdapter {

    @Override
    public String adapterCode() {
        return "builtin.zip-input";
    }

    @Override
    public Set<String> supportedContentTypes() {
        return Set.of("application/zip");
    }

    @Override
    public FileParseInputInspection inspect(String contentType, byte[] header) {
        if (!"application/zip".equals(canonicalContentType(contentType))) {
            throw new IllegalArgumentException("unsupported zip content type");
        }
        if (header == null || header.length < 4) {
            throw new IllegalArgumentException("file header is too short for zip inspection");
        }
        String detected = FileParseZipInspector.detectContentType(header);
        if (!"application/zip".equals(detected)) {
            throw new IllegalArgumentException("content type magic mismatch");
        }
        return new FileParseInputInspection("application/zip", 1, 0L, true);
    }

    private static String canonicalContentType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            throw new IllegalArgumentException("contentType must not be blank");
        }
        String canonical = contentType.split(";", 2)[0].trim().toLowerCase(java.util.Locale.ROOT);
        if (canonical.isBlank()) {
            throw new IllegalArgumentException("contentType must not be blank");
        }
        return canonical;
    }
}
