package io.saasforge.file.application;

import java.util.Locale;
import java.util.Map;

public final class InternalArtifactFilenamePolicy {

    private static final Map<String, String> EXTENSIONS = Map.ofEntries(
            Map.entry("image/jpeg", "jpg"),
            Map.entry("image/png", "png"),
            Map.entry("image/webp", "webp"),
            Map.entry("application/pdf", "pdf"),
            Map.entry("application/zip", "zip"),
            Map.entry("application/octet-stream", "bin"),
            Map.entry("application/json", "json"),
            Map.entry("application/json+gzip", "json.gz"),
            Map.entry("text/plain", "txt"),
            Map.entry("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsx"),
            Map.entry("text/csv", "csv")
    );

    public String filename(String fileCode, String contentType) {
        requireText(fileCode, "fileCode must not be blank");
        return "internal-" + fileCode + "." + extension(contentType);
    }

    public String extension(String contentType) {
        String canonical = canonicalMimeType(contentType);
        String extension = EXTENSIONS.get(canonical);
        if (extension == null) {
            throw new FileValidationException("unsupported internal artifact content type");
        }
        return extension;
    }

    public String canonicalMimeType(String contentType) {
        requireText(contentType, "contentType must not be blank");
        String canonical = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if ("application/x-zip-compressed".equals(canonical)
                || "application/zip-compressed".equals(canonical)
                || "application/x-zip".equals(canonical)
                || "multipart/x-zip".equals(canonical)) {
            return "application/zip";
        }
        if (!EXTENSIONS.containsKey(canonical)) {
            throw new FileValidationException("unsupported internal artifact content type");
        }
        return canonical;
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new FileValidationException(message);
        }
    }
}
