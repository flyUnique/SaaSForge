package io.saasforge.document.application;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.document.domain.DocumentTemplateContent;

import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class CompositeDocumentTemplateMappingResolverTest {

    @Test void resolvesOnePublishedSnapshotForTemplateAndMapping() {
        var reader = mock(DocumentPublishedContentReader.class);
        var template = template();
        var mapping = mapping("default");
        when(reader.findByKey(1L, "AGREEMENT", "v1")).thenReturn(Optional.of(DocumentTemplateContent.from(template, List.of(mapping))));
        var resolver = new CompositeDocumentTemplateMappingResolver(reader);
        var selected = resolver.resolve(1L, "AGREEMENT", "v1", "default");
        assertThat(selected.template()).isEqualTo(io.saasforge.document.domain.DocumentTemplateSnapshot.from(template));
        assertThat(selected.mapping()).isEqualTo(io.saasforge.document.domain.DocumentTemplateMappingSnapshot.from(mapping));
        verify(reader).findByKey(1L, "AGREEMENT", "v1");
        assertThatThrownBy(() -> resolver.resolve(2L, "AGREEMENT", "v1", "default")).isInstanceOf(IllegalArgumentException.class);
        verify(reader).findByKey(2L, "AGREEMENT", "v1");
        verifyNoMoreInteractions(reader);
    }

    @Test void authoringOrMissingMappingNeverFallsBackToOtherContent() {
        var reader = mock(DocumentPublishedContentReader.class);
        var resolver = new CompositeDocumentTemplateMappingResolver(reader);
        when(reader.findByKey(1L, "AGREEMENT", "v1")).thenReturn(Optional.of(DocumentTemplateContent.from(template(), List.of())));
        assertThat(resolver.resolveTemplate(1L, "AGREEMENT", "v1")).isEqualTo(io.saasforge.document.domain.DocumentTemplateSnapshot.from(template()));
        assertThatThrownBy(() -> resolver.resolve(1L, "AGREEMENT", "v1", "missing")).isInstanceOf(IllegalArgumentException.class);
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

    private static DocumentTemplateMapping mapping(String mappingCode) {
        return new DocumentTemplateMapping(
                9101L,
                1L,
                8101L,
                mappingCode,
                mappingCode,
                DocumentTemplateMappingStatus.ACTIVE,
                new DocumentTemplateMappingDefinition(List.of())
        , 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }
}
