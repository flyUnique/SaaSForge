package io.saasforge.document.domain;

/** Rendering consumes mapping content, without inventing row maintenance evidence for a snapshot. */
public interface DocumentTemplateMappingView {
    Long id();
    Long appId();
    Long templateId();
    String mappingCode();
    String mappingName();
    DocumentTemplateMappingStatus status();
    DocumentTemplateMappingDefinition definition();
    Long versionNo();
}
