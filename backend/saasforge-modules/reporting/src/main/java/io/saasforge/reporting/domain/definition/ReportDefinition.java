package io.saasforge.reporting.domain.definition;

import java.time.Instant;
import java.util.Objects;

public record ReportDefinition(Long id, Long appId, String code, String name, String description, boolean enabled,
                               Long currentDraftVersionId, Long currentPublishedVersionId, Long createdBy, Long updatedBy,
                               long versionNo, Instant createdAt, Instant updatedAt, Instant archivedAt) {

    public ReportDefinition {
        requireId(id, "id");
        requireId(appId, "appId");
        if (code == null || code.isBlank()) throw new IllegalArgumentException("code is required");
        if (name == null || name.isBlank()) throw new IllegalArgumentException("name is required");
        requireId(createdBy, "createdBy");
        requireId(updatedBy, "updatedBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        ReportVersionAudit.requireMonotonic(createdAt, updatedAt);
        if (!enabled && archivedAt == null) throw new IllegalArgumentException("archived report definition requires archivedAt");
        if (archivedAt != null) {
            ReportVersionAudit.requireMonotonic(createdAt, archivedAt);
            ReportVersionAudit.requireMonotonic(archivedAt, updatedAt);
        }
    }

    public static ReportDefinition create(Long id, Long appId, String code, String name, String description,
                                          Long initialDraftVersionId, Long actorId, Instant now) {
        requireId(initialDraftVersionId, "initialDraftVersionId");
        return new ReportDefinition(id, appId, code, name, description, true, initialDraftVersionId, null,
                actorId, actorId, 0, now, now, null);
    }

    public static ReportDefinition sealedTarget(
            Long id,
            Long appId,
            String code,
            String name,
            String description,
            Long actorId,
            Instant now
    ) {
        return new ReportDefinition(id, appId, code, name, description, false, null, null,
                actorId, actorId, 0, now, now, now);
    }

    public boolean canExecute() {
        return enabled && currentPublishedVersionId != null;
    }

    public ReportDefinition createDraft(Long draftVersionId, Long actorId, Instant now) {
        requireActive("create drafts");
        requireId(draftVersionId, "draftVersionId");
        if (currentDraftVersionId != null) throw new IllegalStateException("Report definition already has a current draft");
        return updated(draftVersionId, currentPublishedVersionId, actorId, now, true, null);
    }

    public ReportDefinition publish(Long versionId, Long actorId, Instant now) {
        requireActive("publish");
        if (!Objects.equals(currentDraftVersionId, versionId)) {
            throw new IllegalArgumentException("Report definition can publish only its current draft");
        }
        return updated(null, versionId, actorId, now, true, null);
    }

    public ReportDefinition withInstalledState(String newName, String newDescription, Long versionId,
            boolean newEnabled, Instant newArchivedAt, Long actorId, Instant now) {
        ReportVersionAudit.requireMonotonic(updatedAt, now);
        return new ReportDefinition(id, appId, code, newName, newDescription, newEnabled, currentDraftVersionId, versionId,
                createdBy, actorId, versionNo + 1, createdAt, now, newArchivedAt);
    }

    public ReportDefinition archive(Long actorId, Instant now) {
        if (!enabled) return this;
        ReportVersionAudit.requireMonotonic(updatedAt, now);
        return new ReportDefinition(id, appId, code, name, description, false, currentDraftVersionId, currentPublishedVersionId,
                createdBy, actorId, versionNo + 1, createdAt, now, now);
    }

    public ReportDefinition enable(Long actorId, Instant now) {
        if (enabled) throw new IllegalStateException("Active report definition cannot be enabled");
        return updated(currentDraftVersionId, currentPublishedVersionId, actorId, now, true, null);
    }

    private ReportDefinition updated(Long draftId, Long publishedId, Long actorId, Instant now, boolean newEnabled, Instant newArchivedAt) {
        ReportVersionAudit.requireMonotonic(updatedAt, now);
        return new ReportDefinition(id, appId, code, name, description, newEnabled, draftId, publishedId,
                createdBy, actorId, versionNo + 1, createdAt, now, newArchivedAt);
    }

    private void requireActive(String action) {
        if (!enabled) throw new IllegalStateException("Archived report definition cannot " + action);
    }

    private static void requireId(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " is required");
    }
}
