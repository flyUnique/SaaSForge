package io.saasforge.contract.adapter.document;

import io.saasforge.contract.port.ContractDocumentRenderPort.ContractRenderRequest;
import io.saasforge.contract.port.ContractDocumentRenderPort.RenderedContractDocument;
import io.saasforge.document.application.DocumentRenderApplicationService;
import io.saasforge.document.application.GeneratedDocument;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateSnapshot;
import io.saasforge.document.domain.DocumentTemplateMappingSnapshot;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.application.DocumentPublishedContentReader;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentModuleContractRenderPortTest {

    @Test
    void validatesActiveDocumentReferenceInAppAndMappingOwnership() {
        DocumentPublishedContentReader published = mock(DocumentPublishedContentReader.class);
        DocumentTemplate template = template(8101L, 1L);
        when(published.exactPublished(1L, 8101L, 7101L)).thenReturn(Optional.of(DocumentTemplateContent.from(template, List.of(mapping(9101L, 1L, 8101L)))));
        DocumentModuleContractRenderPort port = new DocumentModuleContractRenderPort(
                published, mock(DocumentRenderApplicationService.class)
        );

        port.validateReference(1L, 8101L, 7101L, 9101L);

        verify(published).exactPublished(1L, 8101L, 7101L);
    }

    @Test
    void rejectsInactiveCrossAppOrMappingFromAnotherTemplate() {
        DocumentPublishedContentReader published = mock(DocumentPublishedContentReader.class);
        when(published.exactPublished(1L, 8101L, 7101L)).thenReturn(Optional.of(DocumentTemplateContent.from(template(8101L, 1L), List.of())));
        DocumentModuleContractRenderPort port = new DocumentModuleContractRenderPort(
                published, mock(DocumentRenderApplicationService.class)
        );

        assertThatThrownBy(() -> port.validateReference(2L, 8101L, 7101L, 9101L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("pinned document revision not found");
        assertThatThrownBy(() -> port.validateReference(1L, 8101L, 7101L, 9201L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("document mapping not found in pinned revision");
    }

    @Test
    void preservesJsonNullInBusinessData() {
        Map<String, Object> businessData = new LinkedHashMap<>();
        businessData.put("optionalAddress", null);

        ContractRenderRequest request = new ContractRenderRequest(1L, 8101L, 7101L, 9101L, businessData);

        assertThat(request.businessData()).containsEntry("optionalAddress", null);
    }

    @Test
    void resolvesDocumentNamesFromImmutableIdsAndRendersBusinessData() {
        DocumentPublishedContentReader published = mock(DocumentPublishedContentReader.class);
        DocumentRenderApplicationService renderer = mock(DocumentRenderApplicationService.class);
        DocumentTemplate template = template(8101L, 1L);
        DocumentTemplateMapping mapping = mapping(9101L, 1L, 8101L);
        when(published.exactPublished(1L, 8101L, 7101L)).thenReturn(Optional.of(DocumentTemplateContent.from(template, List.of(mapping))));
        when(renderer.renderResolved(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(new GeneratedDocument(
                "SERVICE_DOC-v1.docx", template.contentType(), DocumentTemplateType.DOCX_TEXT,
                "SERVICE_DOC", "v1", "ORDER_MAPPING", new byte[] {1, 2, 3}
        ));
        DocumentModuleContractRenderPort port = new DocumentModuleContractRenderPort(published, renderer);

        RenderedContractDocument result = port.render(new ContractRenderRequest(
                1L, 8101L, 7101L, 9101L, Map.of("customerName", "Acme Limited")
        ));

        verify(renderer).renderResolved(DocumentTemplateSnapshot.from(template), DocumentTemplateMappingSnapshot.from(mapping),
                Map.of("customerName", "Acme Limited"));
        assertThat(result.content()).containsExactly(1, 2, 3);
    }

    @Test
    void rendersPreviouslyConfiguredRetiredDocumentReferencesByImmutableIds() {
        DocumentPublishedContentReader published = mock(DocumentPublishedContentReader.class);
        DocumentRenderApplicationService renderer = mock(DocumentRenderApplicationService.class);
        DocumentTemplate template = template(8101L, 1L, DocumentTemplateStatus.RETIRED);
        DocumentTemplateMapping mapping = mapping(9101L, 1L, 8101L, DocumentTemplateMappingStatus.RETIRED);
        when(published.exactPublished(1L, 8101L, 7101L)).thenReturn(Optional.of(DocumentTemplateContent.from(template, List.of(mapping))));
        when(renderer.renderResolved(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new GeneratedDocument(
                        "SERVICE_DOC-v1.docx", template.contentType(), DocumentTemplateType.DOCX_TEXT,
                        "SERVICE_DOC", "v1", "ORDER_MAPPING", new byte[] {4, 5, 6}
                ));
        DocumentModuleContractRenderPort port = new DocumentModuleContractRenderPort(published, renderer);

        RenderedContractDocument result = port.render(new ContractRenderRequest(
                1L, 8101L, 7101L, 9101L, Map.of("customerName", "Acme Limited")
        ));

        verify(published).exactPublished(1L, 8101L, 7101L);
        verify(renderer).renderResolved(DocumentTemplateSnapshot.from(template), DocumentTemplateMappingSnapshot.from(mapping),
                Map.of("customerName", "Acme Limited"));
        assertThat(result.content()).containsExactly(4, 5, 6);
    }

    @Test
    void newPreviewRejectsRetiredSnapshotOrMappingWithoutConsultingTheCurrentHead() {
        var reader = mock(DocumentPublishedContentReader.class);
        var port = new DocumentModuleContractRenderPort(reader, mock(DocumentRenderApplicationService.class));
        when(reader.exactPublished(1L, 8101L, 7101L)).thenReturn(Optional.of(DocumentTemplateContent.from(
                template(8101L, 1L, DocumentTemplateStatus.RETIRED), List.of(mapping(9101L, 1L, 8101L)))));
        assertThatThrownBy(() -> port.validateReference(1L, 8101L, 7101L, 9101L))
                .hasMessage("pinned document template is not active");
        when(reader.exactPublished(1L, 8101L, 7101L)).thenReturn(Optional.of(DocumentTemplateContent.from(
                template(8101L, 1L), List.of(mapping(9101L, 1L, 8101L, DocumentTemplateMappingStatus.RETIRED)))));
        assertThatThrownBy(() -> port.validateReference(1L, 8101L, 7101L, 9101L))
                .hasMessage("pinned document mapping is not active");
    }

    private static DocumentTemplate template(Long id, Long appId) {
        return template(id, appId, DocumentTemplateStatus.ACTIVE);
    }

    private static DocumentTemplate template(Long id, Long appId, DocumentTemplateStatus status) {
        return new DocumentTemplate(
                id, appId, "SERVICE_DOC", "v1", "Service", DocumentTemplateType.DOCX_TEXT,
                DocumentTemplateSource.localPath("templates/service.docx"),
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", null,
                status, Map.of()
        , 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new io.saasforge.metadata.installation.MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }

    private static DocumentTemplateMapping mapping(Long id, Long appId, Long templateId) {
        return mapping(id, appId, templateId, DocumentTemplateMappingStatus.ACTIVE);
    }

    private static DocumentTemplateMapping mapping(
            Long id,
            Long appId,
            Long templateId,
            DocumentTemplateMappingStatus status
    ) {
        return new DocumentTemplateMapping(
                id, appId, templateId, "ORDER_MAPPING", "Order mapping", status,
                new DocumentTemplateMappingDefinition(List.of())
        , 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new io.saasforge.metadata.installation.MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }
}
