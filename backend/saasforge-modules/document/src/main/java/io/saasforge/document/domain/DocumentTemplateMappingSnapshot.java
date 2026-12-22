package io.saasforge.document.domain;

import java.util.Objects;

/** Mapping content has no destination row creation or editing facts. */
public record DocumentTemplateMappingSnapshot(Long id, Long appId, Long templateId, String mappingCode, String mappingName,
        DocumentTemplateMappingStatus status, DocumentTemplateMappingDefinition definition, Long versionNo) implements DocumentTemplateMappingView {
    public DocumentTemplateMappingSnapshot {
        if (id == null || id <= 0 || appId == null || appId <= 0 || templateId == null || templateId <= 0
                || mappingCode == null || mappingCode.isBlank() || mappingName == null || mappingName.isBlank() || versionNo == null || versionNo < 0)
            throw new IllegalArgumentException("Mapping snapshot requires actual identity and complete content");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(definition, "definition");
    }
    public static DocumentTemplateMappingSnapshot from(DocumentTemplateMappingView mapping) {
        Objects.requireNonNull(mapping, "mapping");
        return new DocumentTemplateMappingSnapshot(mapping.id(), mapping.appId(), mapping.templateId(), mapping.mappingCode(), mapping.mappingName(),
                mapping.status(), mapping.definition(), mapping.versionNo());
    }
}
