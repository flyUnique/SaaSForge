package io.saasforge.reporting.application.release;

import io.saasforge.metadata.installation.NativeInstallationReference;
import java.time.Instant;
import java.util.Objects;

public record ReportNativePublication(Long appId, Long installationId, long planRevision, String materialDigest,
        Long definitionId, Long versionId, Long candidateVersionId, String contentDigest, String compiledPlanDigest,
        ReportPublicationDisposition disposition, Long publishedBy, Instant publishedAt) {
    public ReportNativePublication {
        ReportNativeActionRules.positive(appId, "appId");
        new NativeInstallationReference(installationId, planRevision, materialDigest);
        ReportNativeActionRules.positive(definitionId, "definitionId");
        ReportNativeActionRules.positive(versionId, "versionId");
        ReportNativeActionRules.positive(candidateVersionId, "candidateVersionId");
        if (versionId.equals(candidateVersionId)) throw new IllegalArgumentException("native publication must allocate its own version");
        ReportNativeActionRules.digest(contentDigest);
        ReportNativeActionRules.digest(compiledPlanDigest);
        Objects.requireNonNull(disposition, "disposition");
        ReportNativeActionRules.positive(publishedBy, "publishedBy");
        Objects.requireNonNull(publishedAt, "publishedAt");
    }
    public boolean belongsTo(NativeInstallationReference reference) {
        return installationId.equals(reference.installationId()) && planRevision == reference.planRevision()
                && materialDigest.equals(reference.materialDigest());
    }
}
