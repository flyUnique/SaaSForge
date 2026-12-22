package io.saasforge.document.application;

import io.saasforge.document.domain.DocumentTemplateContent;

import io.saasforge.document.domain.DocumentTemplateView;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateStatus;
import java.util.Objects;

public class CompositeDocumentTemplateMappingResolver implements DocumentTemplateMappingResolver {
    private final DocumentPublishedContentReader published;
    public CompositeDocumentTemplateMappingResolver(DocumentPublishedContentReader published) {
        this.published = Objects.requireNonNull(published, "published");
    }
    @Override public DocumentTemplateView resolveTemplate(Long appId, String code, String version) {
        return content(appId, code, version).template();
    }
    @Override public DocumentTemplateMappingSelection resolve(Long appId, String code, String version, String mappingCode) {
        var content = content(appId, code, version);
        var mapping = content.mappings().stream().filter(item -> item.status() == DocumentTemplateMappingStatus.ACTIVE
                && item.mappingCode().equals(mappingCode)).findFirst().orElseThrow(() -> new IllegalArgumentException("Published document mapping not found"));
        return new DocumentTemplateMappingSelection(content.template(), mapping);
    }
    private DocumentTemplateContent content(Long appId, String code, String version) {
        if (code == null || code.isBlank() || version == null || version.isBlank()) throw new IllegalArgumentException("Template code and version required");
        return published.findByKey(appId, code, version).filter(item -> item.template().status() == DocumentTemplateStatus.ACTIVE)
                .orElseThrow(() -> new IllegalArgumentException("Published document template not found"));
    }
}
