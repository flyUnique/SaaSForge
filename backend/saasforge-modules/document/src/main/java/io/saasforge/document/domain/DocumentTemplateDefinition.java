package io.saasforge.document.domain;

import io.saasforge.common.json.JsonValues;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Complete intended native content; file scope is resolved by the owning service before construction. */
public record DocumentTemplateDefinition(DocumentTemplateIdentity identity, String templateName, DocumentTemplateType templateType,
        DocumentTemplateSource source, String contentType, String checksumSha256, DocumentTemplateStatus status,
        Map<String, Object> configPayload, List<Mapping> mappings) {
    public record Mapping(String mappingCode, String mappingName, DocumentTemplateMappingStatus status, DocumentTemplateMappingDefinition definition) {
        public Mapping {
            if (mappingCode == null || !mappingCode.matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalArgumentException("Invalid mappingCode");
            mappingName = DocumentTemplateIdentity.text(mappingName, "mappingName", 120);
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(definition, "definition");
        }
    }

    public DocumentTemplateDefinition {
        Objects.requireNonNull(identity, "identity");
        templateName = DocumentTemplateIdentity.text(templateName, "templateName", 120);
        Objects.requireNonNull(templateType, "templateType");
        Objects.requireNonNull(source, "source");
        if (source.type() != DocumentTemplateSourceType.FILE_ASSET || source.fileTenantId() <= 0)
            throw new IllegalArgumentException("A qualified managed source file is required");
        contentType = DocumentTemplateIdentity.text(contentType, "contentType", 150);
        if (checksumSha256 == null || !checksumSha256.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Exact source checksum required");
        if (status != DocumentTemplateStatus.ACTIVE && status != DocumentTemplateStatus.RETIRED)
            throw new IllegalArgumentException("Intended document publication must be ACTIVE or RETIRED");
        configPayload = JsonValues.immutableJsonMap(Objects.requireNonNull(configPayload, "configPayload"), "document configuration");
        mappings = List.copyOf(Objects.requireNonNull(mappings, "mappings"));
        Set<String> codes = new HashSet<>();
        for (var mapping : mappings) if (!codes.add(mapping.mappingCode())) throw new IllegalArgumentException("Duplicate mappingCode");
    }

    /** This value rewrite is not publication or identity qualification; the native repository must persist and verify it. */
    public DocumentTemplateContent withNativeIdentities(Long appId, Long templateId, long rowVersionNo, Map<String, Long> mappingIds) {
        if (appId == null || appId <= 0 || templateId == null || templateId <= 0 || rowVersionNo < 0)
            throw new IllegalArgumentException("Actual native scope, template identity and row revision required");
        var codes = mappings.stream().map(Mapping::mappingCode).collect(java.util.stream.Collectors.toSet());
        if (mappingIds == null || !mappingIds.keySet().equals(codes) || mappingIds.values().stream().anyMatch(id -> id == null || id <= 0)
                || new HashSet<>(mappingIds.values()).size() != mappingIds.size()) throw new IllegalArgumentException("Exact unique native mapping identities required");
        var template = new DocumentTemplateSnapshot(templateId, appId, identity.templateCode(), identity.templateVersion(), templateName, templateType,
                source, contentType, checksumSha256, status, configPayload, rowVersionNo);
        return new DocumentTemplateContent(template, mappings.stream().map(mapping -> new DocumentTemplateMappingSnapshot(mappingIds.get(mapping.mappingCode()),
                appId, templateId, mapping.mappingCode(), mapping.mappingName(), mapping.status(), mapping.definition(), 0L)).toList());
    }
}
