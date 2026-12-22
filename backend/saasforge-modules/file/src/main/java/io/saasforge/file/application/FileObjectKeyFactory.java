package io.saasforge.file.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Objects;

public class FileObjectKeyFactory {

    static final ZoneId OBJECT_KEY_ZONE = ZoneId.of("Asia/Shanghai");

    private final FileProperties properties;
    private final Clock clock;

    public FileObjectKeyFactory(FileProperties properties, Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public String objectKey(String tenantCode, String fileCode, String filenameOrExtension) {
        requireText(tenantCode, "tenantCode must not be blank");
        requireText(fileCode, "fileCode must not be blank");
        String extension = extensionOf(filenameOrExtension);
        String filename = fileCode + "." + extension;
        String prefix = properties.getObjectKeyPrefix();
        if (prefix == null || prefix.isBlank()) {
            return filename;
        }
        LocalDate today = LocalDate.now(clock.withZone(OBJECT_KEY_ZONE));
        String resolvedPrefix = prefix
                .replace("{tenantCode}", tenantCode)
                .replace("{yyyy}", String.format(Locale.ROOT, "%04d", today.getYear()))
                .replace("{MM}", String.format(Locale.ROOT, "%02d", today.getMonthValue()))
                .replace("{dd}", String.format(Locale.ROOT, "%02d", today.getDayOfMonth()))
                .replaceAll("^/+", "")
                .replaceAll("/+$", "");
        return resolvedPrefix.isBlank() ? filename : resolvedPrefix + "/" + filename;
    }

    public static String extensionOf(String filenameOrExtension) {
        requireText(filenameOrExtension, "filenameOrExtension must not be blank");
        String value = filenameOrExtension.trim();
        int dotIndex = value.lastIndexOf('.');
        String extension = dotIndex >= 0 ? value.substring(dotIndex + 1) : value;
        if (extension.isBlank() || extension.contains("/") || extension.contains("\\")) {
            throw new IllegalArgumentException("file extension is invalid");
        }
        return extension.toLowerCase(Locale.ROOT);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
