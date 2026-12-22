package io.saasforge.file.application;

import java.util.Locale;
import java.util.Set;

public final class FileContentTypeSupport {

    public static final String OCTET_STREAM = "application/octet-stream";

    private static final Set<String> SNIFFABLE_CONTENT_TYPES = Set.of(
            "application/pdf",
            "application/zip",
            "image/jpeg",
            "image/png",
            "image/webp"
    );

    private FileContentTypeSupport() {
    }

    public static String normalizeDeclared(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return OCTET_STREAM;
        }
        String normalized = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "image/jpg", "image/pjpeg" -> "image/jpeg";
            case "application/x-zip-compressed" -> "application/zip";
            default -> normalized;
        };
    }

    public static boolean acceptsProcessingDeclaration(String contentType, Set<String> allowedContentTypes) {
        String normalized = normalizeDeclared(contentType);
        return matchesAllowedContentType(normalized, allowedContentTypes)
                || isOctetStreamSniffCandidate(normalized, allowedContentTypes);
    }

    static boolean matchesAllowedContentType(String contentType, Set<String> allowedContentTypes) {
        String normalized = normalizeDeclared(contentType);
        return allowedContentTypes.stream()
                .map(FileContentTypeSupport::normalizeDeclared)
                .anyMatch(normalized::equals);
    }

    static boolean isOctetStreamSniffCandidate(String contentType, Set<String> allowedContentTypes) {
        return OCTET_STREAM.equals(contentType) && hasSniffableAllowedType(allowedContentTypes);
    }

    public static boolean hasSniffableAllowedType(Set<String> allowedContentTypes) {
        return allowedContentTypes.stream()
                .map(FileContentTypeSupport::normalizeDeclared)
                .anyMatch(SNIFFABLE_CONTENT_TYPES::contains);
    }

    public static String detectContentType(byte[] bytes) {
        if (bytes == null) {
            return OCTET_STREAM;
        }
        if (isPdf(bytes)) {
            return "application/pdf";
        }
        if (isZip(bytes)) {
            return "application/zip";
        }
        if (isPng(bytes)) {
            return "image/png";
        }
        if (isJpeg(bytes)) {
            return "image/jpeg";
        }
        if (isWebp(bytes)) {
            return "image/webp";
        }
        return OCTET_STREAM;
    }

    private static boolean isPdf(byte[] bytes) {
        return bytes.length >= 5
                && bytes[0] == '%'
                && bytes[1] == 'P'
                && bytes[2] == 'D'
                && bytes[3] == 'F'
                && bytes[4] == '-';
    }

    private static boolean isZip(byte[] bytes) {
        return bytes.length >= 4
                && bytes[0] == 'P'
                && bytes[1] == 'K'
                && (bytes[2] == 0x03 || bytes[2] == 0x05 || bytes[2] == 0x07)
                && (bytes[3] == 0x04 || bytes[3] == 0x06 || bytes[3] == 0x08);
    }

    private static boolean isPng(byte[] bytes) {
        return bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89
                && bytes[1] == 0x50
                && bytes[2] == 0x4E
                && bytes[3] == 0x47
                && bytes[4] == 0x0D
                && bytes[5] == 0x0A
                && bytes[6] == 0x1A
                && bytes[7] == 0x0A;
    }

    private static boolean isJpeg(byte[] bytes) {
        return bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xFF) == 0xD8
                && (bytes[2] & 0xFF) == 0xFF;
    }

    private static boolean isWebp(byte[] bytes) {
        return bytes.length >= 12
                && bytes[0] == 'R'
                && bytes[1] == 'I'
                && bytes[2] == 'F'
                && bytes[3] == 'F'
                && bytes[8] == 'W'
                && bytes[9] == 'E'
                && bytes[10] == 'B'
                && bytes[11] == 'P';
    }
}
