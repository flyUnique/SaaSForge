package io.saasforge.contract.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractSignFieldDefinition.CoordinateOrigin;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContractTemplateRepositoryTest {

    @Test void cachedDefinitionKeepsCurrentMaintainerAndReloadsChangedContent() {
        var clock = java.time.Clock.systemUTC();
        try (var loads = new io.saasforge.cache.core.CacheLoadCoordinator(4, java.time.Duration.ofSeconds(2))) {
            var gateway = new io.saasforge.cache.core.DefaultCacheGateway("contract-test",
                    (scene, scope) -> new io.saasforge.cache.core.ResolvedCachePolicy(ContractTemplateContent.DEFINITION.scene().defaultPolicy(), "one"),
                    new io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer(clock, 1048576), null, loads,
                    new io.saasforge.cache.adapter.transaction.SpringCacheReadGuard(), clock);
            var versions = mock(ContractTemplateVersionMapper.class); var options = mock(ContractTemplateOptionMapper.class);
            var revision = new java.util.concurrent.atomic.AtomicLong(); var editor = new java.util.concurrent.atomic.AtomicLong(7001);
            when(versions.selectDescriptorById(1L, 2101L)).thenAnswer(call -> {
                var row = currentVersion(); row.setRowVersionNo(revision.get()); row.setUpdatedBy(editor.get());
                row.setVariableSchema(null); row.setSignerSchema(null); row.setSignFieldSchema(null); row.setSampleData(null); return row;
            });
            when(versions.selectExactContent(any())).thenAnswer(call -> {
                var row = currentVersion(); row.setRowVersionNo(revision.get()); row.setSampleData("{\"revision\":\"" + revision.get() + "\"}");
                return List.of(row);
            });
            var repository = new MybatisPlusContractTemplateRepositories(mock(ContractTemplateMapper.class), versions, options,
                    new tools.jackson.databind.json.JsonMapper(), new io.saasforge.cache.adapter.metadata.NativeMetadataContentCache(gateway)).versions();
            assertThat(repository.findById(1L, 2101L).orElseThrow().sampleData()).containsEntry("revision", "0");
            editor.set(7002);
            assertThat(repository.findById(1L, 2101L).orElseThrow().updatedBy()).isEqualTo(7002L);
            org.mockito.Mockito.verify(versions, org.mockito.Mockito.times(1)).selectExactContent(any());
            revision.incrementAndGet();
            assertThat(repository.findById(1L, 2101L).orElseThrow().sampleData()).containsEntry("revision", "1");
            org.mockito.Mockito.verify(versions, org.mockito.Mockito.times(2)).selectExactContent(any());
        }
    }

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    @Test
    void templateReadsAndOptimisticUpdatesAreAlwaysScopedByApp() {
        ContractTemplateMapper templateMapper = mock(ContractTemplateMapper.class);
        ContractTemplateVersionMapper versionMapper = mock(ContractTemplateVersionMapper.class);
        ContractTemplateOptionMapper optionMapper = mock(ContractTemplateOptionMapper.class);
        ContractTemplateEntity stored = ContractEntityConverter.toEntity(template());
        when(templateMapper.selectByAppIdAndId(1L, 2001L)).thenReturn(stored);
        when(templateMapper.updateByAppIdAndVersion(any(), eq(0L))).thenReturn(1);
        MybatisPlusContractTemplateRepositories repositories = new MybatisPlusContractTemplateRepositories(
                templateMapper,
                versionMapper,
                optionMapper,
                new tools.jackson.databind.json.JsonMapper()
        );
        ContractTemplateRepository repository = repositories.templates();

        ContractTemplate loaded = repository.findById(1L, 2001L).orElseThrow();
        ContractTemplate published = loaded.publish(2101L, 7001L, NOW.plusSeconds(1));

        assertThat(repository.update(published, 0L)).isTrue();
        verify(templateMapper).selectByAppIdAndId(1L, 2001L);
        ArgumentCaptor<ContractTemplateEntity> captor = ArgumentCaptor.forClass(ContractTemplateEntity.class);
        verify(templateMapper).updateByAppIdAndVersion(captor.capture(), eq(0L));
        assertThat(captor.getValue().getAppId()).isEqualTo(1L);
        assertThat(captor.getValue().getCurrentPublishedVersionId()).isEqualTo(2101L);
        assertThat(captor.getValue().getVersionNo()).isEqualTo(1L);
    }

    @Test
    void rejectsPersistedSignFieldsWithoutExplicitPositionContracts() {
        ContractTemplateMapper templateMapper = mock(ContractTemplateMapper.class);
        ContractTemplateVersionMapper versionMapper = mock(ContractTemplateVersionMapper.class);
        ContractTemplateOptionMapper optionMapper = mock(ContractTemplateOptionMapper.class);
        when(versionMapper.selectByAppIdAndId(1L, 2101L)).thenReturn(historicalVersion());
        when(optionMapper.selectEntityOptions(1L, 2101L)).thenReturn(List.of());
        when(optionMapper.selectSignerOptions(1L, 2101L)).thenReturn(List.of());
        when(optionMapper.selectSealOptions(1L, 2101L)).thenReturn(List.of());
        when(versionMapper.updateByAppIdAndVersion(any(), eq(0L))).thenReturn(1);
        ContractTemplateVersionRepository repository = new MybatisPlusContractTemplateRepositories(
                templateMapper, versionMapper, optionMapper, new tools.jackson.databind.json.JsonMapper()
        ).versions();

        assertThatThrownBy(() -> repository.findById(1L, 2101L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("failed to parse contract template data");
    }

    @Test
    void previewBaselineRoundTripsAndOptimisticUpdateWritesEveryColumn() {
        ContractTemplateMapper templateMapper = mock(ContractTemplateMapper.class);
        ContractTemplateVersionMapper versionMapper = mock(ContractTemplateVersionMapper.class);
        ContractTemplateOptionMapper optionMapper = mock(ContractTemplateOptionMapper.class);
        ContractTemplateVersionEntity stored = currentVersion();
        stored.setPreviewInputHash("a".repeat(64));
        stored.setPreviewPdfChecksum("b".repeat(64));
        stored.setPreviewPageCount(3);
        stored.setPreviewedAt(NOW.plusSeconds(5));
        when(versionMapper.selectByAppIdAndId(1L, 2101L)).thenReturn(stored);
        when(optionMapper.selectPolicy(1L, 2101L)).thenReturn(policy());
        when(optionMapper.selectEntityOptions(1L, 2101L)).thenReturn(List.of(option(3101L, 1101L)));
        when(optionMapper.selectSignerOptions(1L, 2101L)).thenReturn(List.of(option(3201L, 1301L)));
        when(optionMapper.selectSealOptions(1L, 2101L)).thenReturn(List.of(option(3301L, 1401L)));
        when(versionMapper.updateByAppIdAndVersion(any(), eq(0L))).thenReturn(1, 0);
        ContractTemplateVersionRepository repository = new MybatisPlusContractTemplateRepositories(
                templateMapper, versionMapper, optionMapper, new tools.jackson.databind.json.JsonMapper()
        ).versions();

        ContractTemplateVersion loaded = repository.findById(1L, 2101L).orElseThrow();
        assertThat(loaded.documentRevisionId()).isEqualTo(7101L);
        assertThat(loaded.previewInputHash()).isEqualTo("a".repeat(64));
        assertThat(loaded.previewPdfChecksum()).isEqualTo("b".repeat(64));
        assertThat(loaded.previewPageCount()).isEqualTo(3);
        assertThat(loaded.previewedAt()).isEqualTo(NOW.plusSeconds(5));
        assertThat(loaded.signerSchema()).isEmpty();
        assertThat(loaded.signFieldSchema()).hasSize(2);
        assertThat(loaded.signingPolicy().signMode().name()).isEqualTo("SEQUENTIAL");
        assertThat(loaded.signingOptions().entities()).singleElement()
                .extracting(ContractTemplateVersion.ContractTemplateEntityOption::signingEntityId)
                .isEqualTo(1101L);
        assertThat(loaded.signingOptions().signers()).singleElement()
                .extracting(ContractTemplateVersion.ContractTemplateSignerOption::signingAuthorizationId)
                .isEqualTo(1301L);
        assertThat(loaded.signingOptions().seals()).singleElement()
                .extracting(ContractTemplateVersion.ContractTemplateSealOption::sealProfileId)
                .isEqualTo(1401L);

        repository.insert(loaded);
        assertThat(repository.update(loaded, 0L)).isTrue();
        assertThat(repository.update(loaded, 0L)).isFalse();

        ArgumentCaptor<ContractTemplateVersionEntity> written =
                ArgumentCaptor.forClass(ContractTemplateVersionEntity.class);
        verify(versionMapper, org.mockito.Mockito.times(2))
                .updateByAppIdAndVersion(written.capture(), eq(0L));
        ArgumentCaptor<ContractTemplateVersionEntity> inserted =
                ArgumentCaptor.forClass(ContractTemplateVersionEntity.class);
        verify(versionMapper).insert(inserted.capture());
        assertThat(inserted.getValue().getPreviewInputHash()).isEqualTo("a".repeat(64));
        assertThat(inserted.getValue().getSignFieldSchema())
                .contains("\"keywordOccurrence\":1", "\"coordinateOrigin\":\"PDF_BOTTOM_LEFT\"");
        assertThat(written.getAllValues()).allSatisfy(entity -> {
            assertThat(entity.getPreviewInputHash()).isEqualTo("a".repeat(64));
            assertThat(entity.getPreviewPdfChecksum()).isEqualTo("b".repeat(64));
            assertThat(entity.getPreviewPageCount()).isEqualTo(3);
            assertThat(entity.getPreviewedAt()).isEqualTo(NOW.plusSeconds(5));
        });
    }

    private static ContractTemplate template() {
        return ContractTemplate.create(
                2001L,
                1L,
                "SERVICE_AGREEMENT",
                "Service Agreement",
                "SERVICE_REQUEST",
                "Agreement",
                7001L,
                NOW
        );
    }

    private static ContractTemplateVersionEntity currentVersion() {
        ContractTemplateVersionEntity value = historicalVersion();
        tools.jackson.databind.JsonNode fields;
        try { fields = new tools.jackson.databind.json.JsonMapper().readTree(value.getSignFieldSchema()); }
        catch (Exception exception) { throw new AssertionError(exception); }
        for (var field : fields) {
            var object = (tools.jackson.databind.node.ObjectNode) field;
            if ("KEYWORD".equals(object.path("positionType").asText())) object.put("keywordOccurrence", 1);
            else object.put("coordinateOrigin", "PDF_BOTTOM_LEFT");
        }
        value.setSignFieldSchema(fields.toString());
        return value;
    }

    private static ContractTemplateVersionEntity historicalVersion() {
        ContractTemplateVersionEntity entity = new ContractTemplateVersionEntity();
        entity.setId(2101L);
        entity.setAppId(1L);
        entity.setTemplateId(2001L);
        entity.setVersionNo(1);
        entity.setVersionName("v1");
        entity.setStatus("DRAFT");
        entity.setDocumentTemplateId(8101L);
        entity.setDocumentRevisionId(7101L);
        entity.setDocumentMappingId(9101L);
        entity.setVariableSchema("{}");
        entity.setSignerSchema("[]");
        entity.setSignFieldSchema("["
                + "{\"fieldKey\":\"seal\",\"signerKey\":\"ourSide\","
                + "\"actionsBySignerType\":{\"ORGANIZATION\":\"ORG_SEAL\"},"
                + "\"positionType\":\"KEYWORD\",\"width\":\"120\",\"height\":\"60\","
                + "\"keyword\":\"Company Seal\",\"sealPurpose\":\"COMPANY_SEAL\"},"
                + "{\"fieldKey\":\"signature\",\"signerKey\":\"customer\","
                + "\"actionsBySignerType\":{\"PERSON\":\"PERSON_SIGNATURE\"},"
                + "\"positionType\":\"COORDINATE\",\"pageNo\":1,\"x\":\"100\",\"y\":\"200\","
                + "\"width\":\"120\",\"height\":\"50\"}]");
        entity.setSampleData("{}");
        entity.setValidationStatus("NOT_VALIDATED");
        entity.setValidationErrors("[]");
        entity.setCreatedBy(7001L);
        entity.setUpdatedBy(7001L);
        entity.setCreatedAt(NOW);
        entity.setUpdatedAt(NOW);
        entity.setRowVersionNo(0L);
        return entity;
    }

    private static ContractTemplatePolicyEntity policy() {
        ContractTemplatePolicyEntity entity = new ContractTemplatePolicyEntity();
        entity.setId(3001L);
        entity.setAppId(1L);
        entity.setTemplateVersionId(2101L);
        entity.setSignMode("SEQUENTIAL");
        entity.setSignDeadlineDays(7);
        entity.setAllowRuntimeSelection(true);
        entity.setCreatedAt(NOW);
        entity.setUpdatedAt(NOW);
        entity.setVersionNo(0L);
        return entity;
    }

    private static ContractTemplateOptionEntity option(Long id, Long referenceId) {
        ContractTemplateOptionEntity entity = new ContractTemplateOptionEntity();
        entity.setId(id);
        entity.setAppId(1L);
        entity.setTemplateVersionId(2101L);
        entity.setReferenceId(referenceId);
        entity.setDefaultOption(true);
        entity.setCreatedAt(NOW);
        entity.setUpdatedAt(NOW);
        entity.setVersionNo(0L);
        return entity;
    }
}
