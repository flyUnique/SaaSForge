package io.saasforge.document.adapter.persistence.mybatis;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MybatisPlusDocumentTemplateMappingRepositoryTest {

    @Test
    void findsActiveMappingByTemplateIdAndMappingCode() {
        DocumentTemplateMappingMapper mapper = mock(DocumentTemplateMappingMapper.class);
        DocumentTemplateMappingEntity entity = new DocumentTemplateMappingEntity();
        entity.setId(9101L);
        entity.setAppId(1L);
        entity.setVersionNo(0L);
        entity.setCreatedByType("SYS_USER"); entity.setCreatedById(71L);
        entity.setUpdatedByType("SYS_USER"); entity.setUpdatedById(71L);
        entity.setCreatedAt(java.time.Instant.EPOCH); entity.setUpdatedAt(java.time.Instant.EPOCH);
        entity.setTemplateId(8101L);
        entity.setMappingCode("default");
        entity.setMappingName("Default mapping");
        entity.setStatus("ACTIVE");
        entity.setMappingDefinition("""
                {
                  "fields": [
                    {
                      "targetField": "company_name",
                      "sourcePath": "company.nameEnglish",
                      "type": "TEXT",
                      "required": true,
                      "defaultValue": null,
                      "transforms": ["TRIM"],
                      "onValue": null,
                      "offValue": null,
                      "invertBoolean": false
                    }
                  ]
                }
                """);
        when(mapper.selectOne(any())).thenReturn(entity);
        MybatisPlusDocumentTemplateMappingRepository repository =
                new MybatisPlusDocumentTemplateMappingRepository(mapper, new tools.jackson.databind.json.JsonMapper());

        Optional<io.saasforge.document.domain.DocumentTemplateMapping> result =
                repository.findActive(1L, 8101L, "default");

        assertThat(result).hasValueSatisfying(mapping -> {
            assertThat(mapping.templateId()).isEqualTo(8101L);
            assertThat(mapping.mappingCode()).isEqualTo("default");
            assertThat(mapping.definition().fields()).hasSize(1);
            assertThat(mapping.definition().fields().getFirst().targetField()).isEqualTo("company_name");
        });
    }

    @Test
    void listsActiveMappingsByAppAndTemplate() {
        DocumentTemplateMappingMapper mapper = mock(DocumentTemplateMappingMapper.class);
        DocumentTemplateMappingEntity entity = mappingEntity();
        when(mapper.selectList(any())).thenReturn(List.of(entity));
        MybatisPlusDocumentTemplateMappingRepository repository =
                new MybatisPlusDocumentTemplateMappingRepository(mapper, new tools.jackson.databind.json.JsonMapper());

        assertThat(repository.findActiveByAppIdAndTemplateId(1L, 8101L))
                .extracting(io.saasforge.document.domain.DocumentTemplateMapping::id)
                .containsExactly(9101L);
    }

    @Test
    void rejectsMappingDefinitionThatCarriesTemplateIdentity() {
        DocumentTemplateMappingMapper mapper = mock(DocumentTemplateMappingMapper.class);
        DocumentTemplateMappingEntity entity = mappingEntity();
        entity.setMappingDefinition("{\"templateCode\":\"AGREEMENT\",\"templateVersion\":\"v1\",\"fields\":[]}");
        when(mapper.selectOne(any())).thenReturn(entity);
        var repository = new MybatisPlusDocumentTemplateMappingRepository(mapper, new tools.jackson.databind.json.JsonMapper());

        assertThatThrownBy(() -> repository.findActive(1L, 8101L, "default"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("failed to parse database document template mapping");
    }

    private static DocumentTemplateMappingEntity mappingEntity() {
        DocumentTemplateMappingEntity entity = new DocumentTemplateMappingEntity();
        entity.setId(9101L);
        entity.setAppId(1L);
        entity.setVersionNo(0L); entity.setCreatedAt(java.time.Instant.EPOCH); entity.setUpdatedAt(java.time.Instant.EPOCH);
        entity.setCreatedByType("SYS_USER"); entity.setCreatedById(71L);
        entity.setUpdatedByType("SYS_USER"); entity.setUpdatedById(71L);
        entity.setTemplateId(8101L);
        entity.setMappingCode("default");
        entity.setMappingName("Default mapping");
        entity.setStatus("ACTIVE");
        entity.setMappingDefinition("{\"fields\":[]}");
        return entity;
    }
    @Test void modifiedRowsUseScopedCasPreserveCreationAndNeverInsertMissingUpdates() {
        var mapper = mock(DocumentTemplateMappingMapper.class);
        var repository = new MybatisPlusDocumentTemplateMappingRepository(mapper, new tools.jackson.databind.json.JsonMapper());
        var creator = new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null);
        var editor = new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 72L, null);
        var audit = io.saasforge.document.domain.DocumentTemplateAudit.created(creator, java.time.Instant.EPOCH);
        var original = new io.saasforge.document.domain.DocumentTemplateMapping(9101L, 1L, 8101L, "fixture", "Initial", io.saasforge.document.domain.DocumentTemplateMappingStatus.DRAFT,
                new io.saasforge.document.domain.DocumentTemplateMappingDefinition(java.util.List.of()), 0L, audit);
        var at = java.time.Instant.EPOCH.plusSeconds(30);
        var edited = original.with("fixture", "Edited", original.status(), original.definition(), editor, at);
        when(mapper.updateByAppIdAndVersion(any(), org.mockito.ArgumentMatchers.eq(0L))).thenReturn(1);
        repository.save(edited);
        var captor = org.mockito.ArgumentCaptor.forClass(DocumentTemplateMappingEntity.class);
        org.mockito.Mockito.verify(mapper).updateByAppIdAndVersion(captor.capture(), org.mockito.ArgumentMatchers.eq(0L));
        assertThat(captor.getValue().getCreatedById()).isEqualTo(71L);
        assertThat(captor.getValue().getCreatedAt()).isEqualTo(java.time.Instant.EPOCH);
        assertThat(captor.getValue().getUpdatedById()).isEqualTo(72L);
        assertThat(captor.getValue().getUpdatedAt()).isEqualTo(at);
        assertThat(captor.getValue().getVersionNo()).isEqualTo(1L);
        org.mockito.Mockito.verify(mapper, org.mockito.Mockito.never()).selectById(org.mockito.ArgumentMatchers.any(java.io.Serializable.class));
        when(mapper.updateByAppIdAndVersion(any(), org.mockito.ArgumentMatchers.eq(0L))).thenReturn(0);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> repository.save(edited)).isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
        org.mockito.Mockito.verify(mapper, org.mockito.Mockito.never()).insert(any(DocumentTemplateMappingEntity.class));
    }
}
