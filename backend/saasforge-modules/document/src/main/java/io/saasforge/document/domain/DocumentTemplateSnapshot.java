package io.saasforge.document.domain;

import io.saasforge.common.json.JsonValues;
import java.util.Map;
import java.util.Objects;

/** Immutable publication content: destination row actors and timestamps are deliberately absent. */
public record DocumentTemplateSnapshot(Long id, Long appId, String templateCode, String templateVersion, String templateName,
        DocumentTemplateType templateType, DocumentTemplateSource source, String contentType, String checksumSha256,
        DocumentTemplateStatus status, Map<String, Object> configPayload, Long versionNo) implements DocumentTemplateView {
    public DocumentTemplateSnapshot {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(appId, "appId");
        if (id <= 0 || appId <= 0 || templateCode == null || templateCode.isBlank()
                || templateVersion == null || templateVersion.isBlank() || templateName == null || templateName.isBlank()
                || contentType == null || contentType.isBlank() || versionNo == null || versionNo < 0)
            throw new IllegalArgumentException("Document snapshot requires actual identity and complete content");
        Objects.requireNonNull(templateType, "templateType");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(status, "status");
        configPayload = JsonValues.immutableJsonMap(Objects.requireNonNull(configPayload, "configPayload"), "document configuration");
    }
    public static DocumentTemplateSnapshot from(DocumentTemplateView template) {
        Objects.requireNonNull(template, "template");
        return new DocumentTemplateSnapshot(template.id(), template.appId(), template.templateCode(), template.templateVersion(), template.templateName(),
                template.templateType(), template.source(), template.contentType(), template.checksumSha256(), template.status(), template.configPayload(), template.versionNo());
    }
    public DocumentTemplateSnapshot withStatus(DocumentTemplateStatus status) {
        return new DocumentTemplateSnapshot(id, appId, templateCode, templateVersion, templateName, templateType, source,
                contentType, checksumSha256, status, configPayload, versionNo);
    }
}
