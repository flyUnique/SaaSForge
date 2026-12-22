package io.saasforge.reporting.domain.definition;

import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportCompilationResult;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportValidationIssue;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record ReportVersion(Long id, Long appId, Long reportDefinitionId, int revisionNo, ReportVersionStatus status,
                            ReportDefinitionPayload payload, String currentDefinitionContentDigest,
                            ReportValidationResult validation, ReportVersionAudit audit, long versionNo,
                            String installedDigest) {

    public ReportVersion(
            Long id,
            Long appId,
            Long reportDefinitionId,
            int revisionNo,
            ReportVersionStatus status,
            ReportDefinitionPayload payload,
            String currentDefinitionContentDigest,
            ReportValidationResult validation,
            ReportVersionAudit audit,
            long versionNo
    ) {
        this(id, appId, reportDefinitionId, revisionNo, status, payload,
                currentDefinitionContentDigest, validation, audit, versionNo, null);
    }

    public ReportVersion(
            Long id,
            Long appId,
            Long reportDefinitionId,
            int revisionNo,
            ReportVersionStatus status,
            ReportDefinitionPayload payload,
            String currentDefinitionContentDigest,
            ReportValidationResult validation,
            ReportVersionAudit audit
    ) {
        this(id, appId, reportDefinitionId, revisionNo, status, payload,
                currentDefinitionContentDigest, validation, audit, 0, null);
    }

    public ReportVersion {
        requireId(id, "id");
        requireId(appId, "appId");
        requireId(reportDefinitionId, "reportDefinitionId");
        if (revisionNo < 1) throw new IllegalArgumentException("revisionNo must be positive");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(payload, "payload");
        requireDigest(currentDefinitionContentDigest, "currentDefinitionContentDigest");
        Objects.requireNonNull(audit, "audit");
        if (versionNo < 0) throw new IllegalArgumentException("versionNo must not be negative");
        if ((status == ReportVersionStatus.PUBLISHED || status == ReportVersionStatus.SEALED)
                && !hasCurrentSuccessfulValidation(validation, currentDefinitionContentDigest)) {
            throw new IllegalArgumentException(status + " report version requires successful validation");
        }
        if (status == ReportVersionStatus.SEALED) {
            requireSha256(installedDigest, "installedDigest");
            if (audit.sealedAt() == null) {
                throw new IllegalArgumentException("SEALED report version requires seal audit");
            }
        } else if (installedDigest != null || audit.sealedAt() != null) {
            throw new IllegalArgumentException("Only SEALED report version may have installation facts");
        }
    }

    public static ReportVersion draft(Long id, Long appId, Long reportDefinitionId, int revisionNo,
                                      ReportDefinitionPayload payload, String currentDefinitionContentDigest,
                                      Long actorId, Instant now) {
        return new ReportVersion(id, appId, reportDefinitionId, revisionNo, ReportVersionStatus.DRAFT, payload,
                currentDefinitionContentDigest, null,
                ReportVersionAudit.created(actorId, now), 0, null);
    }

    public static ReportVersion sealed(
            Long id,
            Long appId,
            Long reportDefinitionId,
            int revisionNo,
            ReportDefinitionPayload payload,
            String currentDefinitionContentDigest,
            ReportCompilationResult compilation,
            String installedDigest,
            Long actorId,
            Instant now
    ) {
        Objects.requireNonNull(compilation, "compilation");
        return new ReportVersion(id, appId, reportDefinitionId, revisionNo,
                ReportVersionStatus.SEALED, payload, currentDefinitionContentDigest,
                ReportValidationResult.from(compilation, now), ReportVersionAudit.sealed(actorId, now),
                0, installedDigest);
    }

    public ReportVersion replaceDraft(
            ReportDefinitionPayload replacement,
            String definitionContentDigest,
            Long actorId,
            Instant now
    ) {
        requireDraft();
        Objects.requireNonNull(replacement, "replacement");
        requireDigest(definitionContentDigest, "definitionContentDigest");
        return new ReportVersion(id, appId, reportDefinitionId, revisionNo, status, replacement,
                definitionContentDigest, null, audit.updated(actorId, now), versionNo + 1, null);
    }

    public ReportVersion withValidation(ReportCompilationResult compilation, Long actorId, Instant now) {
        requireDraft();
        Objects.requireNonNull(actorId, "actorId");
        ReportVersionAudit.requireMonotonic(audit.updatedAt(), now);
        if (!currentDefinitionContentDigest.equals(compilation.definitionContentDigest())) {
            throw new IllegalArgumentException("Report validation does not match current definition content");
        }
        return new ReportVersion(id, appId, reportDefinitionId, revisionNo, status, payload,
                currentDefinitionContentDigest, ReportValidationResult.from(compilation, now),
                audit.updated(actorId, now), versionNo + 1, null);
    }

    public ReportVersion publish(Long actorId, Instant now) {
        requireDraft();
        if (!hasCurrentSuccessfulValidation()) {
            throw new IllegalStateException("Report publication requires successful current validation");
        }
        return new ReportVersion(id, appId, reportDefinitionId, revisionNo, ReportVersionStatus.PUBLISHED, payload,
                currentDefinitionContentDigest, validation,
                audit.published(actorId, now), versionNo + 1, null);
    }

    public ReportVersion archive(Long actorId, Instant now) {
        if (status != ReportVersionStatus.PUBLISHED) {
            throw new IllegalStateException(status + " ReportVersion cannot be archived");
        }
        return new ReportVersion(id, appId, reportDefinitionId, revisionNo, ReportVersionStatus.ARCHIVED, payload,
                currentDefinitionContentDigest, validation,
                audit.archived(actorId, now), versionNo + 1, null);
    }

    public ReportVersion withdraw(Long actorId, Instant now) {
        if (status != ReportVersionStatus.ARCHIVED || !hasCurrentSuccessfulValidation()) {
            throw new IllegalStateException("Only an executable archived report version can be withdrawn");
        }
        requireId(actorId, "actorId");
        return new ReportVersion(id, appId, reportDefinitionId, revisionNo, ReportVersionStatus.WITHDRAWN,
                payload, currentDefinitionContentDigest, validation, audit.updated(actorId, now), versionNo + 1, null);
    }

    public ReportVersion restorePublished(Long actorId, Instant now) {
        if (status != ReportVersionStatus.ARCHIVED || !hasCurrentSuccessfulValidation()) {
            throw new IllegalStateException("Only a validated archived version can be restored");
        }
        return new ReportVersion(id, appId, reportDefinitionId, revisionNo, ReportVersionStatus.PUBLISHED, payload,
                currentDefinitionContentDigest, validation, audit.updated(actorId, now), versionNo + 1, null);
    }

    public ReportVersion cloneToDraft(Long newId, int newRevisionNo, Long actorId, Instant now) {
        if (status != ReportVersionStatus.PUBLISHED) {
            throw new IllegalStateException("Only PUBLISHED ReportVersion can be cloned");
        }
        if (newRevisionNo <= revisionNo) {
            throw new IllegalArgumentException("newRevisionNo must be greater than the published revision");
        }
        return new ReportVersion(newId, appId, reportDefinitionId, newRevisionNo, ReportVersionStatus.DRAFT, payload,
                currentDefinitionContentDigest, null,
                ReportVersionAudit.created(actorId, now), 0, null);
    }

    public CompiledReportPlan compiledPlan() { return validation == null ? null : validation.compiledPlan(); }
    public String definitionContentDigest() { return validation == null ? null : validation.definitionContentDigest(); }
    public String compiledPlanDigest() { return validation == null ? null : validation.compiledPlanDigest(); }
    public List<ReportDependency> dependencies() { return validation == null ? List.of() : validation.dependencies(); }
    public List<ReportValidationIssue> issues() { return validation == null ? List.of() : validation.issues(); }
    public Instant validatedAt() { return validation == null ? null : validation.validatedAt(); }

    private void requireDraft() {
        if (status != ReportVersionStatus.DRAFT) throw new IllegalStateException(status + " ReportVersion is not a draft");
    }

    private boolean hasCurrentSuccessfulValidation() {
        return hasCurrentSuccessfulValidation(validation, currentDefinitionContentDigest);
    }

    private static boolean hasCurrentSuccessfulValidation(ReportValidationResult validation, String currentDefinitionContentDigest) {
        return validation != null && validation.successful()
                && currentDefinitionContentDigest.equals(validation.definitionContentDigest());
    }

    private static void requireId(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " is required");
    }

    private static void requireDigest(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
    }

    private static void requireSha256(String value, String name) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(name + " must be a SHA-256 digest");
        }
    }
}
