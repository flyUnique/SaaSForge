package io.saasforge.metadata.installation;

import io.saasforge.common.crypto.Sha256Digests;

/** Bounded native history facts; content remains behind exact owning-module selectors. */
public record NativePublicationHistory(long retainedCount, int maxOrdinal, Long selectedId, String stateDigest) {
    public NativePublicationHistory {
        if (retainedCount < 0 || maxOrdinal < 0 || retainedCount == 0 && (maxOrdinal != 0 || selectedId != null)
                || retainedCount > 0 && maxOrdinal == 0 || selectedId != null && selectedId <= 0
                || stateDigest == null || !stateDigest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid native publication history");
    }
    public static NativePublicationHistory empty() { return new NativePublicationHistory(0, 0, null, Sha256Digests.bytes(new byte[0])); }
}
