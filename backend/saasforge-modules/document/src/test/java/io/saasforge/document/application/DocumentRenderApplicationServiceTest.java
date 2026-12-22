package io.saasforge.document.application;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.document.domain.DocumentFieldMappingRule;
import io.saasforge.document.domain.DocumentFieldMappingType;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.domain.DocumentValueTransform;
import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.document.port.DocumentTemplateSourcePort;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentRenderApplicationServiceTest {

    @Test
    void rendersConfiguredDocxTemplateFromBusinessData() {
        byte[] templateBytes = "template".getBytes(StandardCharsets.UTF_8);
        RecordingTemplateSource source = new RecordingTemplateSource(templateBytes);
        RecordingRenderer renderer = new RecordingRenderer(DocumentTemplateType.DOCX_TEXT);
        DocumentRenderApplicationService service = new DocumentRenderApplicationService(
                new StaticResolver(template(), mapping()),
                new DocumentFieldMappingService(),
                source,
                List.of(renderer)
        );

        GeneratedDocument generated = service.render(new GenerateDocumentCommand(
                1L,
                "AGREEMENT",
                "v1",
                "default",
                Map.of(),
                Map.of("company", Map.of("nameEnglish", "  Sample Ltd ")),
                Set.of()
        ));

        assertThat(source.loadedTemplate).isEqualTo(template());
        assertThat(renderer.renderedTemplate).isEqualTo(template());
        assertThat(renderer.renderedTemplateBytes).containsExactly(templateBytes);
        assertThat(renderer.renderedFields).containsEntry("company_name", "SAMPLE LTD");
        assertThat(generated.filename()).isEqualTo("AGREEMENT-v1.docx");
        assertThat(generated.contentType())
                .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        assertThat(new String(generated.content(), StandardCharsets.UTF_8)).isEqualTo("rendered:SAMPLE LTD");
    }

    @Test
    void rendersDirectFieldsWithoutMappingWhenBusinessDataIsEmpty() {
        RecordingRenderer renderer = new RecordingRenderer(DocumentTemplateType.DOCX_TEXT);
        DocumentRenderApplicationService service = new DocumentRenderApplicationService(
                new StaticResolver(template(), mapping()),
                new DocumentFieldMappingService(),
                new RecordingTemplateSource("template".getBytes(StandardCharsets.UTF_8)),
                List.of(renderer)
        );

        GeneratedDocument generated = service.render(new GenerateDocumentCommand(
                1L,
                "AGREEMENT",
                "v1",
                null,
                Map.of("company_name", "Sample Ltd"),
                Map.of(),
                Set.of("company_name")
        ));

        assertThat(renderer.renderedFields).containsEntry("company_name", "Sample Ltd");
        assertThat(generated.filename()).isEqualTo("AGREEMENT-v1.docx");
    }

    @Test
    void rejectsMissingRequiredDirectField() {
        DocumentRenderApplicationService service = new DocumentRenderApplicationService(
                new StaticResolver(template(), mapping()),
                new DocumentFieldMappingService(),
                new RecordingTemplateSource("template".getBytes(StandardCharsets.UTF_8)),
                List.of(new RecordingRenderer(DocumentTemplateType.DOCX_TEXT))
        );

        assertThatThrownBy(() -> service.render(new GenerateDocumentCommand(
                1L,
                "AGREEMENT",
                "v1",
                null,
                Map.of(),
                Map.of(),
                Set.of("company_name")
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("missing required document fields: company_name");
    }

    @Test
    void rejectsTemplateTypeWithoutRenderer() {
        DocumentRenderApplicationService service = new DocumentRenderApplicationService(
                new StaticResolver(template(), mapping()),
                new DocumentFieldMappingService(),
                new RecordingTemplateSource("template".getBytes(StandardCharsets.UTF_8)),
                List.of()
        );

        assertThatThrownBy(() -> service.render(new GenerateDocumentCommand(
                1L,
                "AGREEMENT",
                "v1",
                "default",
                Map.of(),
                Map.of("company", Map.of("nameEnglish", "Sample Ltd")),
                Set.of()
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("document renderer not configured: DOCX_TEXT");
    }

    @Test
    void rendersResolvedTemplateWithJsonNullBusinessData() {
        RecordingRenderer renderer = new RecordingRenderer(DocumentTemplateType.DOCX_TEXT);
        DocumentRenderApplicationService service = new DocumentRenderApplicationService(
                new StaticResolver(template(), mapping()),
                new DocumentFieldMappingService(),
                new RecordingTemplateSource("template".getBytes(StandardCharsets.UTF_8)),
                List.of(renderer)
        );
        Map<String, Object> businessData = new java.util.LinkedHashMap<>();
        businessData.put("company", Map.of("nameEnglish", "Sample Ltd"));
        businessData.put("optionalRemark", null);

        GeneratedDocument generated = service.renderResolved(template(), mapping(), businessData);

        assertThat(renderer.renderedFields).containsEntry("company_name", "SAMPLE LTD");
        assertThat(generated.filename()).isEqualTo("AGREEMENT-v1.docx");
    }

    @Test
    void rendersResolvedTemplateWithDirectFieldsMapping() {
        RecordingRenderer renderer = new RecordingRenderer(DocumentTemplateType.DOCX_TEXT);
        DocumentRenderApplicationService service = new DocumentRenderApplicationService(
                new StaticResolver(template(), directFieldsMapping()),
                new DocumentFieldMappingService(),
                new RecordingTemplateSource("template".getBytes(StandardCharsets.UTF_8)),
                List.of(renderer)
        );

        GeneratedDocument generated = service.renderResolved(
                template(),
                directFieldsMapping(),
                Map.of(
                        "contractNo", "CTR-001",
                        "partyBName", "示例外部成员",
                        "metadata", Map.of("ignored", true)
                )
        );

        assertThat(renderer.renderedFields)
                .containsEntry("contractNo", "CTR-001")
                .containsEntry("partyBName", "示例外部成员")
                .doesNotContainKey("metadata");
        assertThat(generated.filename()).isEqualTo("AGREEMENT-v1.docx");
    }

    private static DocumentTemplate template() {
        return new DocumentTemplate(
                8101L,
                1L,
                "AGREEMENT",
                "v1",
                "Agreement v1",
                DocumentTemplateType.DOCX_TEXT,
                DocumentTemplateSource.localPath("/tmp/agreement.docx"),
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                null,
                DocumentTemplateStatus.ACTIVE,
                Map.of()
        , 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }

    private static DocumentTemplateMapping mapping() {
        return new DocumentTemplateMapping(
                9101L,
                1L,
                8101L,
                "default",
                "Default mapping",
                DocumentTemplateMappingStatus.ACTIVE,
                new DocumentTemplateMappingDefinition(List.of(
                        new DocumentFieldMappingRule(
                                "company_name",
                                "company.nameEnglish",
                                DocumentFieldMappingType.TEXT,
                                true,
                                null,
                                List.of(DocumentValueTransform.TRIM, DocumentValueTransform.UPPERCASE),
                                null,
                                null,
                                false
                        )
                ))
        , 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }

    private static DocumentTemplateMapping directFieldsMapping() {
        return new DocumentTemplateMapping(
                9201L,
                1L,
                8101L,
                "direct-fields",
                "Direct fields",
                DocumentTemplateMappingStatus.ACTIVE,
                new DocumentTemplateMappingDefinition(List.of())
        , 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }

    private static final class StaticResolver implements DocumentTemplateMappingResolver {

        private final DocumentTemplate template;
        private final DocumentTemplateMapping mapping;

        private StaticResolver(DocumentTemplate template, DocumentTemplateMapping mapping) {
            this.template = template;
            this.mapping = mapping;
        }

        @Override
        public io.saasforge.document.domain.DocumentTemplateView resolveTemplate(Long appId, String templateCode, String templateVersion) {
            return template;
        }

        @Override
        public DocumentTemplateMappingSelection resolve(
                Long appId,
                String templateCode,
                String templateVersion,
                String mappingCode
        ) {
            return new DocumentTemplateMappingSelection(template, mapping);
        }
    }

    private static final class RecordingTemplateSource implements DocumentTemplateSourcePort {

        private final byte[] templateBytes;
        private io.saasforge.document.domain.DocumentTemplateView loadedTemplate;

        private RecordingTemplateSource(byte[] templateBytes) {
            this.templateBytes = templateBytes.clone();
        }

        @Override
        public byte[] load(io.saasforge.document.domain.DocumentTemplateView template) {
            this.loadedTemplate = template;
            return templateBytes.clone();
        }
    }

    private static final class RecordingRenderer implements DocumentTemplateRenderer {

        private final DocumentTemplateType templateType;
        private io.saasforge.document.domain.DocumentTemplateView renderedTemplate;
        private byte[] renderedTemplateBytes;
        private Map<String, String> renderedFields;

        private RecordingRenderer(DocumentTemplateType templateType) {
            this.templateType = templateType;
        }

        @Override
        public DocumentTemplateType templateType() {
            return templateType;
        }

        @Override
        public byte[] render(io.saasforge.document.domain.DocumentTemplateView template, byte[] templateBytes, Map<String, String> fields) {
            this.renderedTemplate = template;
            this.renderedTemplateBytes = templateBytes.clone();
            this.renderedFields = Map.copyOf(fields);
            return ("rendered:" + fields.get("company_name")).getBytes(StandardCharsets.UTF_8);
        }
    }
}
