package io.saasforge.document.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** One atomic template and mapping snapshot, used by both publication and rendering. */
public record DocumentTemplateContent(DocumentTemplateSnapshot template, List<DocumentTemplateMappingSnapshot> mappings) {
    public static DocumentTemplateContent from(DocumentTemplateView template, List<? extends DocumentTemplateMappingView> mappings) {
        return new DocumentTemplateContent(DocumentTemplateSnapshot.from(template), mappings.stream().map(DocumentTemplateMappingSnapshot::from).toList());
    }
    public DocumentTemplateContent {
        Objects.requireNonNull(template, "template");
        mappings = List.copyOf(mappings);
        var ids = new HashSet<Long>();
        var codes = new HashSet<String>();
        for (var mapping : mappings) {
            if (!mapping.appId().equals(template.appId()) || !mapping.templateId().equals(template.id())
                    || !ids.add(mapping.id()) || !codes.add(mapping.mappingCode())) {
                throw new IllegalArgumentException("Document mappings must belong to one template and have unique identities");
            }
        }
    }
}
