package io.saasforge.document.domain;

/** Exact immutable content and parent revision validated before external file access. */
public record PreparedDocumentTemplatePublication(Long appId, Long templateId, Long revisionId,
        long expectedRowVersionNo, String digest) {
    public PreparedDocumentTemplatePublication {
        if (appId == null || appId <= 0 || templateId == null || templateId <= 0 || revisionId == null || revisionId <= 0
                || expectedRowVersionNo < 0 || digest == null || !digest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Exact document publication preparation required");
        }
    }
}
