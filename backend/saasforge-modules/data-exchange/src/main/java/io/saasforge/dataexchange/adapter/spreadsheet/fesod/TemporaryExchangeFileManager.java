package io.saasforge.dataexchange.adapter.spreadsheet.fesod;

import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;

public class TemporaryExchangeFileManager {

    private static final long DEFAULT_MAX_BYTES = 512L * 1024L * 1024L;
    private static final int DEFAULT_MAX_FILES = 1_000;
    private static final Set<PosixFilePermission> OWNER_ONLY_FILE = Set.of(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE
    );
    private static final Set<PosixFilePermission> OWNER_ONLY_DIRECTORY = Set.of(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE
    );

    private final Path root;
    private final long maxBytes;
    private final int maxFiles;

    public TemporaryExchangeFileManager(Path root) {
        this(root, DEFAULT_MAX_BYTES, DEFAULT_MAX_FILES);
    }

    public TemporaryExchangeFileManager(Path root, long maxBytes, int maxFiles) {
        if (root == null) {
            throw new IllegalArgumentException("root must not be null");
        }
        if (maxBytes < 1) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }
        if (maxFiles < 1) {
            throw new IllegalArgumentException("maxFiles must be positive");
        }
        this.root = root;
        this.maxBytes = maxBytes;
        this.maxFiles = maxFiles;
    }

    public Path create(String prefix, SpreadsheetFormat format) {
        try {
            createPrivateRoot();
            verifyQuota(quotaSnapshot().withAdditionalFile());
            Path file = Files.createTempFile(root, sanitize(prefix) + "-", format.extension());
            setOwnerOnlyFilePermissions(file);
            return file;
        } catch (IOException ex) {
            throw new SpreadsheetProcessingException("EXCHANGE_TEMP_FILE_CREATE_FAILED", ex);
        }
    }

    public void verifyWithinQuota(Path file) {
        try {
            if (!Files.isRegularFile(file)) {
                throw new SpreadsheetProcessingException("EXCHANGE_TEMP_FILE_QUOTA_EXCEEDED");
            }
            verifyQuota(quotaSnapshot());
        } catch (IOException ex) {
            throw new SpreadsheetProcessingException("EXCHANGE_TEMP_FILE_QUOTA_CHECK_FAILED", ex);
        }
    }

    public String checksumSha256(Path file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (java.io.InputStream input = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int read = input.read(buffer);
                while (read >= 0) {
                    digest.update(buffer, 0, read);
                    read = input.read(buffer);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException ex) {
            throw new SpreadsheetProcessingException("EXCHANGE_TEMP_FILE_CHECKSUM_FAILED", ex);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    public void deleteQuietly(Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // Best-effort cleanup; callers still return the original failure.
        }
    }

    private static String sanitize(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return "data-exchange";
        }
        String sanitized = prefix.replaceAll("[^A-Za-z0-9._-]", "-");
        return sanitized.isBlank() ? "data-exchange" : sanitized;
    }

    private void createPrivateRoot() throws IOException {
        Files.createDirectories(root);
        setOwnerOnlyDirectoryPermissions(root);
    }

    private QuotaSnapshot quotaSnapshot() throws IOException {
        if (!Files.exists(root)) {
            return new QuotaSnapshot(0, 0);
        }
        try (java.util.stream.Stream<Path> files = Files.list(root)) {
            QuotaAccumulator accumulator = new QuotaAccumulator();
            files.filter(Files::isRegularFile).forEach(accumulator::add);
            return new QuotaSnapshot(accumulator.bytes, accumulator.files);
        }
    }

    private void verifyQuota(QuotaSnapshot quota) {
        if (quota.bytes > maxBytes || quota.files > maxFiles) {
            throw new SpreadsheetProcessingException("EXCHANGE_TEMP_FILE_QUOTA_EXCEEDED");
        }
    }

    private static void setOwnerOnlyFilePermissions(Path file) {
        setPosixPermissions(file, OWNER_ONLY_FILE);
    }

    private static void setOwnerOnlyDirectoryPermissions(Path directory) {
        setPosixPermissions(directory, OWNER_ONLY_DIRECTORY);
    }

    private static void setPosixPermissions(Path path, Set<PosixFilePermission> permissions) {
        try {
            Files.setPosixFilePermissions(path, permissions);
        } catch (UnsupportedOperationException | IOException ignored) {
            // Non-POSIX filesystems are acceptable in local tests; object storage auth is enforced elsewhere.
        }
    }

    private record QuotaSnapshot(long bytes, int files) {

        QuotaSnapshot withAdditionalFile() {
            return new QuotaSnapshot(bytes, files + 1);
        }
    }

    private static final class QuotaAccumulator {
        private long bytes;
        private int files;

        private void add(Path file) {
            try {
                bytes += Files.size(file);
                files++;
            } catch (IOException ex) {
                throw new SpreadsheetProcessingException("EXCHANGE_TEMP_FILE_QUOTA_CHECK_FAILED", ex);
            }
        }
    }
}
