package io.saasforge.document;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.domain.DocumentTemplateIdentity;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplatePortableContent;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentTemplatePortableContentTest {
    @Test void retainsAllNativeContentAndMappingStatesWithoutSourceIdentities() throws Exception {
        var template = new DocumentTemplate(9007199254740993L, 83L, "doc", "business-v2", "Document", DocumentTemplateType.DOCX_TEXT,
                DocumentTemplateSource.fileAsset(970754L, "source-private"), "application/docx", "a".repeat(64),
                DocumentTemplateStatus.ACTIVE, Map.of("nested", Map.of("options", List.of("a", "b"))), 9L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
        var mappings = java.util.Arrays.stream(DocumentTemplateMappingStatus.values()).map(status -> new DocumentTemplateMapping(
                9007199254741000L + status.ordinal(), 83L, template.id(), status.name(), status.name(), status,
                new DocumentTemplateMappingDefinition(List.of()), 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH))).toList();
        var portable = DocumentTemplatePortableContent.from(DocumentTemplateContent.from(template, mappings));
        ObjectMapper json = JsonContractSupport.strictMapper();
        String payload = json.writeValueAsString(portable);
        assertThat(payload).doesNotContain("source-private", "970754", "9007199254740993", "mappingId", "templateId", "appId", "versionNo");
        var parsed = json.readValue(payload, DocumentTemplatePortableContent.class);
        var definition = parsed.definition(DocumentTemplateSource.fileAsset(22L, "actual-target"));
        assertThat(definition.identity()).isEqualTo(new DocumentTemplateIdentity("doc", "business-v2"));
        assertThat(definition.mappings()).hasSize(mappings.size());
        assertThat(definition.configPayload()).isEqualTo(template.configPayload());
        assertThat(definition.source().fileCode()).isEqualTo("actual-target");
        assertThatThrownBy(() -> json.readValue(payload.substring(0, payload.length()-1) + ",\"templateId\":\"123\"}", DocumentTemplatePortableContent.class))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> parsed.definition(DocumentTemplateSource.localPath("/tmp/source"))).isInstanceOf(IllegalArgumentException.class);
    }
}
