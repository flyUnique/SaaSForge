package io.saasforge.bi.application.release;

import io.saasforge.bi.domain.version.BiContractSupport;
import io.saasforge.metadata.installation.NativeInstallationReference;

import java.time.Instant;
import java.util.Objects;

/** Immutable native publication action; reuse does not create an ownership claim. */
public record BiNativePublication(Long appId, Long installationId, long planRevision,
        String materialDigest, BiPublicationKind kind, Long resourceId, Long versionId,
        Long candidateVersionId, String contentDigest, BiPublicationDisposition disposition,
        Long publishedBy, Instant publishedAt) {
    public BiNativePublication {
        BiContractSupport.requirePositive(appId, "appId");
        new NativeInstallationReference(installationId, planRevision, materialDigest);
        Objects.requireNonNull(kind, "kind");
        BiContractSupport.requirePositive(resourceId, "resourceId");
        BiContractSupport.requirePositive(versionId, "versionId");
        BiContractSupport.requirePositive(candidateVersionId, "candidateVersionId");
        if (versionId.equals(candidateVersionId)) throw new IllegalArgumentException("publication must allocate a native version");
        BiContractSupport.requireDigest(contentDigest, "contentDigest");
        Objects.requireNonNull(disposition, "disposition");
        BiContractSupport.requirePositive(publishedBy, "publishedBy");
        Objects.requireNonNull(publishedAt, "publishedAt");
    }

    public boolean belongsTo(NativeInstallationReference reference) {
        return installationId.equals(reference.installationId()) && planRevision == reference.planRevision()
                && materialDigest.equals(reference.materialDigest());
    }
}
