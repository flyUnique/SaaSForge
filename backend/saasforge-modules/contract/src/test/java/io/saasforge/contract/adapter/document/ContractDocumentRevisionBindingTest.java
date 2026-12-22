package io.saasforge.contract.adapter.document;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.application.ContractTemplatePreviewDigest;
import io.saasforge.contract.port.ContractDocumentRenderPort.ContractRenderRequest;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.document.application.DocumentRenderApplicationService;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.GeneratedDocument;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateView;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContractDocumentRevisionBindingTest {
    @Test void publishingNewDocumentContentCannotChangeThePinnedContractOrPreviewInput() {
        var repository = mock(DocumentTemplateRevisionRepository.class);
        var codec = new DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper());
        var old = revision(codec, 100L, "Old source");
        var latest = revision(codec, 101L, "New source");
        when(repository.findPublishedRevision(1L, 10L, 100L)).thenReturn(Optional.of(old));
        when(repository.findPublishedRevision(1L, 10L, 101L)).thenReturn(Optional.of(latest));
        when(repository.published(1L, 10L)).thenReturn(Optional.of(latest));
        var reader = new DocumentPublishedContentReader(repository, codec);
        var renderer = mock(DocumentRenderApplicationService.class);
        when(renderer.renderResolved(any(), any(), any())).thenAnswer(call -> {
            DocumentTemplateView template = call.getArgument(0);
            return new GeneratedDocument("contract.docx", template.contentType(), template.templateType(),
                    template.templateCode(), template.templateVersion(), "mapping", template.templateName().getBytes(StandardCharsets.UTF_8));
        });
        var port = new DocumentModuleContractRenderPort(reader, renderer);
        assertThat(reader.find(1L, 10L).orElseThrow().template().templateName()).isEqualTo("New source");
        assertThat(new String(port.render(new ContractRenderRequest(1L, 10L, 100L, 20L, Map.of())).content(), StandardCharsets.UTF_8)).isEqualTo("Old source");
        assertThat(new String(port.render(new ContractRenderRequest(1L, 10L, 101L, 20L, Map.of())).content(), StandardCharsets.UTF_8)).isEqualTo("New source");
        assertThatThrownBy(() -> port.render(new ContractRenderRequest(2L, 10L, 100L, 20L, Map.of()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> port.render(new ContractRenderRequest(1L, 10L, 102L, 20L, Map.of()))).isInstanceOf(IllegalArgumentException.class);
        assertThat(ContractTemplatePreviewDigest.calculate(1L, 30L, 40L, 10L, 100L, 20L, Map.of(), List.of()))
                .isNotEqualTo(ContractTemplatePreviewDigest.calculate(1L, 30L, 40L, 10L, 101L, 20L, Map.of(), List.of()));
    }
    private static DocumentTemplateRevision revision(DocumentTemplateContentCodec codec, Long id, String name) {
        var template = new DocumentTemplate(10L, 1L, "doc", "1", name, DocumentTemplateType.DOCX_TEXT,
                DocumentTemplateSource.localPath("templates/source.docx"), "application/docx", null, DocumentTemplateStatus.ACTIVE, Map.of(), 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new io.saasforge.metadata.installation.MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
        var mapping = new DocumentTemplateMapping(20L, 1L, 10L, "mapping", "Mapping", DocumentTemplateMappingStatus.ACTIVE,
                new DocumentTemplateMappingDefinition(List.of()), 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new io.saasforge.metadata.installation.MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
        String snapshot = codec.encode(DocumentTemplateContent.from(template, List.of(mapping)));
        return new DocumentTemplateRevision(id, 1L, 10L, id, snapshot, codec.digest(snapshot), "SYS_USER", 1L, null, Instant.EPOCH);
    }
}
