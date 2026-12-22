package io.saasforge.ai.port;

import io.saasforge.common.crypto.Sha256Digests;
import java.net.URI;

/** Verified immutable media facts, with ownership distinct from the current expiring transport URI. */
public record AiVerifiedMediaIdentity(Long sourceAppId, Long tenantId, Long mediaId, String checksumSha256,
        String contentType, Integer width, Integer height) {
    public AiVerifiedMediaIdentity {
        if (sourceAppId == null || sourceAppId < 1 || tenantId == null || tenantId < 1 || mediaId == null || mediaId < 1
                || checksumSha256 == null || !checksumSha256.matches("[a-f0-9]{64}")
                || contentType == null || !contentType.matches("image/[a-z0-9.+-]+")
                || width != null && width < 1 || height != null && height < 1) throw new IllegalArgumentException("invalid verified media identity");
    }
    public URI semanticReference() {
        return URI.create("urn:ai-media:" + sourceAppId + ":" + tenantId + ":" + mediaId + ":" + Sha256Digests.framed(
                checksumSha256, contentType, String.valueOf(width), String.valueOf(height)));
    }
}
