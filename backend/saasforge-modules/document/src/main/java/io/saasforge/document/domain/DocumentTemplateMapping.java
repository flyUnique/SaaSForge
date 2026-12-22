package io.saasforge.document.domain;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.util.Objects;

public record DocumentTemplateMapping(
        Long id,
        Long appId,
        Long templateId,
        String mappingCode,
        String mappingName,
        DocumentTemplateMappingStatus status,
        DocumentTemplateMappingDefinition definition,
        Long versionNo,
        DocumentTemplateAudit audit
) implements DocumentTemplateMappingView {

    public DocumentTemplateMapping {
        Objects.requireNonNull(audit, "audit");
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(templateId, "templateId must not be null");
        if (id <= 0 || appId <= 0 || templateId <= 0) throw new IllegalArgumentException("Actual positive document owner and identities required");
        requireText(mappingCode, "mappingCode must not be blank");
        requireText(mappingName, "mappingName must not be blank");
        status = Objects.requireNonNull(status, "status must not be null");
        definition = Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(versionNo, "versionNo must not be null");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
    }

    public DocumentTemplateMapping with(
            String mappingCode,
            String mappingName,
            DocumentTemplateMappingStatus status,
            DocumentTemplateMappingDefinition definition,
            MetadataMaintenanceActor actor, java.time.Instant at
    ) {
        if (this.mappingCode.equals(mappingCode) && this.mappingName.equals(mappingName) && this.status == status
                && this.definition.equals(definition)) return this;
        return new DocumentTemplateMapping(
                id,
                appId,
                templateId,
                mappingCode,
                mappingName,
                status,
                definition,
                Math.incrementExact(versionNo),
                audit.changed(actor, at)
        );
    }

    public Long createdBy() { return audit.createdBy().id(); }
    public Long updatedBy() { return audit.updatedBy().id(); }
    public java.time.Instant createdAt() { return audit.createdAt(); }
    public java.time.Instant updatedAt() { return audit.updatedAt(); }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
