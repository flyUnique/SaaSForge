package io.saasforge.sandbox.opensandbox;

import io.saasforge.sandbox.core.runtime.SandboxProtocolException;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

public final class OpenSandboxSnapshotReferenceCodec {

    private static final String PREFIX = "opensandbox-snapshot-v1.";

    public String encode(String runtimeSnapshotId, String physicalSnapshotId) {
        return PREFIX + encodePart(runtimeSnapshotId, "runtimeSnapshotId")
                + "." + encodePart(physicalSnapshotId, "physicalSnapshotId");
    }

    public SnapshotReference decode(String value) {
        if (value == null || !value.startsWith(PREFIX)) {
            throw new SandboxProtocolException("OpenSandbox snapshot reference format is invalid");
        }
        String[] parts = value.substring(PREFIX.length()).split("\\.", -1);
        if (parts.length != 2) {
            throw new SandboxProtocolException("OpenSandbox snapshot reference format is invalid");
        }
        try {
            return new SnapshotReference(decodePart(parts[0]), decodePart(parts[1]));
        } catch (IllegalArgumentException exception) {
            throw new SandboxProtocolException("OpenSandbox snapshot reference payload is invalid");
        }
    }

    private static String encodePart(String value, String name) {
        String text = requireText(value, name);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String decodePart(String value) {
        return requireText(
                new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8),
                "snapshot reference part");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || value.length() > 1024) {
            throw new IllegalArgumentException(name + " must be nonblank and bounded");
        }
        return value;
    }

    public record SnapshotReference(String runtimeSnapshotId, String physicalSnapshotId) {
        public SnapshotReference {
            runtimeSnapshotId = requireText(runtimeSnapshotId, "runtimeSnapshotId");
            physicalSnapshotId = requireText(physicalSnapshotId, "physicalSnapshotId");
        }
    }
}
