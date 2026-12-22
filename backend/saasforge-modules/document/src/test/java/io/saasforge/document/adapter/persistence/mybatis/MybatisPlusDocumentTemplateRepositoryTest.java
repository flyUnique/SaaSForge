package io.saasforge.document.adapter.persistence.mybatis;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.document.domain.DocumentTemplateSourceType;
import io.saasforge.document.domain.DocumentTemplateType;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MybatisPlusDocumentTemplateRepositoryTest {

    @Test
    void findsActiveTemplateByAppCodeAndVersion() {
        DocumentTemplateMapper mapper = mock(DocumentTemplateMapper.class);
        DocumentTemplateEntity entity = new DocumentTemplateEntity();
        entity.setId(8101L);
        entity.setAppId(1L);
        entity.setVersionNo(0L);
        entity.setCreatedByType("SYS_USER"); entity.setCreatedById(71L);
        entity.setUpdatedByType("SYS_USER"); entity.setUpdatedById(71L);
        entity.setCreatedAt(java.time.Instant.EPOCH); entity.setUpdatedAt(java.time.Instant.EPOCH);
        entity.setTemplateCode("AGREEMENT");
        entity.setTemplateVersion("v1");
        entity.setTemplateName("Agreement v1");
        entity.setTemplateType("DOCX_TEXT");
        entity.setSourceType("FILE_ASSET");
        entity.setFileTenantId(1L);
        entity.setFileCode("file_template_docx");
        entity.setContentType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        entity.setStatus("ACTIVE");
        entity.setConfigPayload("""
                {"placeholderSyntax":"${name}"}
                """);
        when(mapper.selectOne(any())).thenReturn(entity);
        MybatisPlusDocumentTemplateRepository repository =
                new MybatisPlusDocumentTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper());

        Optional<io.saasforge.document.domain.DocumentTemplate> result =
                repository.findActive(1L, "AGREEMENT", "v1");

        assertThat(result).hasValueSatisfying(template -> {
            assertThat(template.templateType()).isEqualTo(DocumentTemplateType.DOCX_TEXT);
            assertThat(template.source().type()).isEqualTo(DocumentTemplateSourceType.FILE_ASSET);
            assertThat(template.source().fileCode()).isEqualTo("file_template_docx");
            assertThat(template.configPayload()).containsEntry("placeholderSyntax", "${name}");
        });
    }

    @Test
    void listsActiveTemplatesForOneApp() {
        DocumentTemplateMapper mapper = mock(DocumentTemplateMapper.class);
        DocumentTemplateEntity entity = activeTemplate();
        when(mapper.selectList(any())).thenReturn(List.of(entity));
        MybatisPlusDocumentTemplateRepository repository =
                new MybatisPlusDocumentTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper());

        assertThat(repository.findActiveByAppId(1L))
                .extracting(io.saasforge.document.domain.DocumentTemplate::id)
                .containsExactly(8101L);
    }

    private static DocumentTemplateEntity activeTemplate() {
        DocumentTemplateEntity entity = new DocumentTemplateEntity();
        entity.setId(8101L);
        entity.setAppId(1L);
        entity.setVersionNo(0L); entity.setCreatedAt(java.time.Instant.EPOCH); entity.setUpdatedAt(java.time.Instant.EPOCH);
        entity.setCreatedByType("SYS_USER"); entity.setCreatedById(71L);
        entity.setUpdatedByType("SYS_USER"); entity.setUpdatedById(71L);
        entity.setTemplateCode("AGREEMENT");
        entity.setTemplateVersion("v1");
        entity.setTemplateName("Agreement v1");
        entity.setTemplateType("DOCX_TEXT");
        entity.setSourceType("FILE_ASSET");
        entity.setFileTenantId(1L);
        entity.setFileCode("file_template_docx");
        entity.setContentType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        entity.setStatus("ACTIVE");
        entity.setConfigPayload("{}");
        return entity;
    }
    @Test void modifiedRowsUseScopedCasPreserveCreationAndNeverInsertMissingUpdates() {
        var mapper = mock(DocumentTemplateMapper.class);
        var repository = new MybatisPlusDocumentTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper());
        var creator = new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null);
        var editor = new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 72L, null);
        var audit = io.saasforge.document.domain.DocumentTemplateAudit.created(creator, java.time.Instant.EPOCH);
        var original = new io.saasforge.document.domain.DocumentTemplate(8101L, 1L, "fixture", "v1", "Initial", io.saasforge.document.domain.DocumentTemplateType.DOCX_TEXT,
                io.saasforge.document.domain.DocumentTemplateSource.localPath("/fixture.docx"), "application/docx", null,
                io.saasforge.document.domain.DocumentTemplateStatus.DRAFT, java.util.Map.of(), 0L, audit);
        var at = java.time.Instant.EPOCH.plusSeconds(30);
        var edited = original.withMetadata("fixture", "v1", "Edited", original.status(), original.configPayload(), editor, at);
        when(mapper.updateByAppIdAndVersion(any(), org.mockito.ArgumentMatchers.eq(0L))).thenReturn(1);
        repository.save(edited);
        var captor = org.mockito.ArgumentCaptor.forClass(DocumentTemplateEntity.class);
        org.mockito.Mockito.verify(mapper).updateByAppIdAndVersion(captor.capture(), org.mockito.ArgumentMatchers.eq(0L));
        assertThat(captor.getValue().getCreatedById()).isEqualTo(71L);
        assertThat(captor.getValue().getCreatedAt()).isEqualTo(java.time.Instant.EPOCH);
        assertThat(captor.getValue().getUpdatedById()).isEqualTo(72L);
        assertThat(captor.getValue().getUpdatedAt()).isEqualTo(at);
        assertThat(captor.getValue().getVersionNo()).isEqualTo(1L);
        org.mockito.Mockito.verify(mapper, org.mockito.Mockito.never()).selectById(org.mockito.ArgumentMatchers.any(java.io.Serializable.class));
        when(mapper.updateByAppIdAndVersion(any(), org.mockito.ArgumentMatchers.eq(0L))).thenReturn(0);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> repository.save(edited)).isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
        org.mockito.Mockito.verify(mapper, org.mockito.Mockito.never()).insert(any(DocumentTemplateEntity.class));
    }
}
