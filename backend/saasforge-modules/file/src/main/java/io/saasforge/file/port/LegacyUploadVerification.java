package io.saasforge.file.port;

import java.util.Objects;

/** Local result of verifying the bytes of one immutable predecessor object version. */
public record LegacyUploadVerification(String nativeVersion, Admission admission) {
    public LegacyUploadVerification {
        Objects.requireNonNull(nativeVersion, "nativeVersion");
        Objects.requireNonNull(admission, "admission");
    }

    /** Opaque File-specific admission recognized only by the owning credential bridge. */
    public interface Admission { }
}
