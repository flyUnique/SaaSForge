package io.saasforge.sandbox.application.execution;

import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.util.Objects;

public record SandboxInlineInputArtifact(
        SandboxWorkspacePath targetPath,
        byte[] bytes,
        String digest,
        String safeFilename,
        String contentType,
        String classification
) {

    public SandboxInlineInputArtifact {
        Objects.requireNonNull(targetPath, "targetPath must not be null");
        Objects.requireNonNull(bytes, "bytes must not be null");
        if (bytes.length > 64 * 1024 * 1024) {
            throw new IllegalArgumentException("bytes must not exceed 64 MiB");
        }
        bytes = bytes.clone();
        digest = digest(digest, "digest");
        safeFilename = nonBlank(safeFilename, "safeFilename");
        contentType = nonBlank(contentType, "contentType");
        classification = nonBlank(classification, "classification");
    }

    @Override
    public byte[] bytes() {
        return bytes.clone();
    }

    @Override
    public String toString() {
        return "SandboxInlineInputArtifact[targetPath=" + targetPath
                + ", bytes=[REDACTED], digest=" + digest
                + ", safeFilename=" + safeFilename
                + ", contentType=" + contentType
                + ", classification=" + classification + "]";
    }

    private static String digest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return value;
    }

    private static String nonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
