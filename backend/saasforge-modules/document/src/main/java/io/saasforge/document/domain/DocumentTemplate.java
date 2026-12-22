package io.saasforge.document.domain;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.util.Map;
import java.util.Objects;

public record DocumentTemplate(
        Long id,
        Long appId,
        String templateCode,
        String templateVersion,
        String templateName,
        DocumentTemplateType templateType,
        DocumentTemplateSource source,
        String contentType,
        String checksumSha256,
        DocumentTemplateStatus status,
        Map<String, Object> configPayload,
        Long versionNo,
        DocumentTemplateAudit audit
) implements DocumentTemplateView {

    public DocumentTemplate {
        Objects.requireNonNull(audit, "audit");
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        if (id <= 0 || appId <= 0) throw new IllegalArgumentException("Actual positive document owner and identities required");
        requireText(templateCode, "templateCode must not be blank");
        requireText(templateVersion, "templateVersion must not be blank");
        requireText(templateName, "templateName must not be blank");
        templateType = Objects.requireNonNull(templateType, "templateType must not be null");
        source = Objects.requireNonNull(source, "source must not be null");
        requireText(contentType, "contentType must not be blank");
        status = Objects.requireNonNull(status, "status must not be null");
        configPayload = configPayload == null ? Map.of() : io.saasforge.common.json.JsonValues.immutableJsonMap(configPayload, "document configuration");
        Objects.requireNonNull(versionNo, "versionNo must not be null");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
    }

    public DocumentTemplate withMetadata(
            String templateCode,
            String templateVersion,
            String templateName,
            DocumentTemplateStatus status,
            Map<String, Object> configPayload,
            MetadataMaintenanceActor actor, java.time.Instant at
    ) {
        if (this.templateCode.equals(templateCode) && this.templateVersion.equals(templateVersion)
                && this.templateName.equals(templateName) && this.status == status && this.configPayload.equals(configPayload)) return this;
        return new DocumentTemplate(
                id,
                appId,
                templateCode,
                templateVersion,
                templateName,
                templateType,
                source,
                contentType,
                checksumSha256,
                status,
                configPayload,
                Math.incrementExact(versionNo),
                audit.changed(actor, at)
        );
    }

    public DocumentTemplate withSource(
            DocumentTemplateType templateType,
            DocumentTemplateSource source,
            String contentType,
            String checksumSha256,
            MetadataMaintenanceActor actor, java.time.Instant at
    ) {
        if (this.templateType == templateType && this.source.equals(source) && this.contentType.equals(contentType)
                && Objects.equals(this.checksumSha256, checksumSha256)) return this;
        return new DocumentTemplate(
                id,
                appId,
                templateCode,
                templateVersion,
                templateName,
                templateType,
                source,
                contentType,
                checksumSha256,
                status,
                configPayload,
                Math.incrementExact(versionNo),
                audit.changed(actor, at)
        );
    }

    public DocumentTemplate withStatus(DocumentTemplateStatus status, MetadataMaintenanceActor actor, java.time.Instant at) {
        if (this.status == status) return this;
        return new DocumentTemplate(
                id,
                appId,
                templateCode,
                templateVersion,
                templateName,
                templateType,
                source,
                contentType,
                checksumSha256,
                status,
                configPayload,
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
