package io.saasforge.document.domain;

import java.time.Instant;
import java.util.Objects;

/** Immutable content. SYSTEM is allowed only for an explicit migration capture with no invented person. */
public record DocumentTemplateRevision(Long id, Long appId, Long templateId, long revisionNo, String snapshotJson,
        String digest, String changedByType, Long changedBy, String executionReference, Instant changedAt) {
    public DocumentTemplateRevision {
        if (id == null || id <= 0 || appId == null || appId <= 0 || templateId == null || templateId <= 0 || revisionNo <= 0) {
            throw new IllegalArgumentException("Positive document revision identity required");
        }
        Objects.requireNonNull(snapshotJson, "snapshotJson");
        if (digest == null || !digest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("SHA-256 digest required");
        boolean user = "SYS_USER".equals(changedByType) && changedBy != null && changedBy > 0 && executionReference == null;
        boolean system = "SYSTEM".equals(changedByType) && changedBy == null && executionReference != null && !executionReference.isBlank();
        if (!user && !system) throw new IllegalArgumentException("Trusted document content actor required");
        Objects.requireNonNull(changedAt, "changedAt");
    }
}
