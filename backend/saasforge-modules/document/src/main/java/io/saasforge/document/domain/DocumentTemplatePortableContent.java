package io.saasforge.document.domain;

import io.saasforge.common.json.JsonValues;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Complete native definition without environment-local resource, mapping or file identities. */
public record DocumentTemplatePortableContent(DocumentTemplateIdentity identity, String templateName, DocumentTemplateType templateType,
        String contentType, String checksumSha256, DocumentTemplateStatus status, Map<String, Object> configPayload,
        List<DocumentTemplateDefinition.Mapping> mappings) {
    public DocumentTemplatePortableContent {
        Objects.requireNonNull(identity); Objects.requireNonNull(templateType);
        templateName = DocumentTemplateIdentity.text(templateName, "templateName", 120);
        contentType = DocumentTemplateIdentity.text(contentType, "contentType", 150);
        if (checksumSha256 == null || !checksumSha256.matches("[0-9a-f]{64}")
                || status != DocumentTemplateStatus.ACTIVE && status != DocumentTemplateStatus.RETIRED)
            throw new IllegalArgumentException("Published native document content required");
        configPayload = JsonValues.immutableJsonMap(Objects.requireNonNull(configPayload), "document configuration");
        mappings = List.copyOf(Objects.requireNonNull(mappings));
        var codes = new HashSet<String>();
        for (var mapping : mappings) if (!codes.add(mapping.mappingCode())) throw new IllegalArgumentException("Duplicate mappingCode");
    }
    public static DocumentTemplatePortableContent from(DocumentTemplateContent nativeContent) {
        var template = nativeContent.template();
        if (template.source().type() != DocumentTemplateSourceType.FILE_ASSET) throw new IllegalArgumentException("Managed file source required");
        return new DocumentTemplatePortableContent(new DocumentTemplateIdentity(template.templateCode(), template.templateVersion()), template.templateName(),
                template.templateType(), template.contentType(), template.checksumSha256(), template.status(), template.configPayload(),
                nativeContent.mappings().stream().map(mapping -> new DocumentTemplateDefinition.Mapping(mapping.mappingCode(), mapping.mappingName(),
                        mapping.status(), mapping.definition())).toList());
    }
    public DocumentTemplateDefinition definition(DocumentTemplateSource actualTargetSource) {
        return new DocumentTemplateDefinition(identity, templateName, templateType, actualTargetSource, contentType, checksumSha256, status, configPayload, mappings);
    }
}
