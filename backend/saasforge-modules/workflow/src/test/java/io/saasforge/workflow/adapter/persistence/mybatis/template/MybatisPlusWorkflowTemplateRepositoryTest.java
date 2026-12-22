package io.saasforge.workflow.adapter.persistence.mybatis.template;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogItem;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogPage;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogQuery;
import io.saasforge.workflow.core.template.WorkflowTemplateVersionItem;
import io.saasforge.workflow.core.template.StoredTemplateDataException;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MybatisPlusWorkflowTemplateRepositoryTest {

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"LOCAL", "OFF", "ABSENT"})
    void byVersionValidatesRequiredContextBeforeAnySelection(String mode) {
        var clock = java.time.Clock.systemUTC();
        try (var loads = new io.saasforge.cache.core.CacheLoadCoordinator(4, java.time.Duration.ofSeconds(2))) {
            var gateway = new io.saasforge.cache.core.DefaultCacheGateway("workflow-validation",
                    (scene, scope) -> new io.saasforge.cache.core.ResolvedCachePolicy(
                            mode.equals("OFF") ? io.saasforge.cache.core.CachePolicy.off() : WorkflowTemplateContent.DEFINITION.scene().defaultPolicy(), mode),
                    new io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer(clock, 1048576), null, loads,
                    new io.saasforge.cache.adapter.transaction.SpringCacheReadGuard(), clock);
            var mapper = mock(WorkflowTemplateMapper.class);
            var repository = new MybatisPlusWorkflowTemplateRepository(mapper,
                    new WorkflowTemplateEntityConverter(new tools.jackson.databind.json.JsonMapper(), clock), () -> { },
                    mode.equals("ABSENT") ? null : new io.saasforge.cache.adapter.metadata.NativeMetadataContentCache(gateway));
            assertThatThrownBy(() -> repository.findByVersion(null, 101L, "same_flow", 3))
                    .isInstanceOf(NullPointerException.class).hasMessage("appId must not be null");
            assertThatThrownBy(() -> repository.findByVersion(11L, null, "same_flow", 3))
                    .isInstanceOf(NullPointerException.class).hasMessage("tenantId must not be null");
            assertThatThrownBy(() -> repository.findByVersion(11L, 101L, null, 3))
                    .isInstanceOf(NullPointerException.class).hasMessage("flowCode must not be null");
            org.mockito.Mockito.verifyNoInteractions(mapper);
        }
    }

    @Test
    void runtimeContentHitsStillReloadTheScopedHeaderAndNewRowRevision() {
        var clock = java.time.Clock.systemUTC();
        try (var loads = new io.saasforge.cache.core.CacheLoadCoordinator(4, java.time.Duration.ofSeconds(2))) {
            var gateway = new io.saasforge.cache.core.DefaultCacheGateway("workflow-test",
                    (scene, scope) -> new io.saasforge.cache.core.ResolvedCachePolicy(
                            io.saasforge.cache.core.CacheSceneDefinition.metadataContent("test-content", Object::toString,
                                    new io.saasforge.cache.adapter.serialization.JsonValueCodec<>(String.class), 524288).defaultPolicy(), "one"),
                    new io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer(clock, 1048576), null, loads,
                    new io.saasforge.cache.adapter.transaction.SpringCacheReadGuard(), clock);
            var mapper = mock(WorkflowTemplateMapper.class);
            var revision = new java.util.concurrent.atomic.AtomicLong(4);
            var status = new java.util.concurrent.atomic.AtomicReference<>("DRAFT");
            var bodyReads = new java.util.concurrent.atomic.AtomicInteger();
            when(mapper.selectRuntimeDescriptor(11L, 101L, 7001L)).thenAnswer(call -> {
                var row = storedEntity(7001L, 11L, null, "same_flow", 3);
                row.setVersionNo(revision.get()); row.setStatus(status.get());
                row.setNodesPayload(null); row.setConfigPayload(null); row.setGraphPayload(null);
                row.setCompiledPayload(null); row.setDesignerPayload(null);
                return row;
            });
            when(mapper.selectExactContent(any())).thenAnswer(call -> {
                bodyReads.incrementAndGet();
                var row = storedEntity(7001L, 11L, null, "same_flow", 3);
                row.setVersionNo(revision.get()); row.setStatus(status.get());
                row.setConfigPayload("{\"value\":\"" + revision.get() + "\"}");
                return List.of(row);
            });
            var repository = new MybatisPlusWorkflowTemplateRepository(mapper,
                    new WorkflowTemplateEntityConverter(new tools.jackson.databind.json.JsonMapper(), clock),
                    new io.saasforge.workflow.adapter.transaction.SpringWorkflowTemplateLifecycleTransactionGuard(),
                    new io.saasforge.cache.adapter.metadata.NativeMetadataContentCache(gateway));
            assertThat(repository.findByIdForRuntime(11L, 101L, 7001L).orElseThrow().templateConfig()).containsEntry("value", "4");
            status.set("ARCHIVED");
            assertThat(repository.findByIdForRuntime(11L, 101L, 7001L).orElseThrow().status()).isEqualTo(WorkflowTemplateStatus.ARCHIVED);
            assertThat(bodyReads).hasValue(1);
            revision.incrementAndGet();
            assertThat(repository.findByIdForRuntime(11L, 101L, 7001L).orElseThrow().templateConfig()).containsEntry("value", "5");
            assertThat(bodyReads).hasValue(2);
            verify(mapper, times(3)).selectRuntimeDescriptor(11L, 101L, 7001L);
            verify(mapper, never()).selectByIdForRuntime(any(), any(), any());
        }
    }

    @Test
    void realConverterDistinguishesCorruptStoredDataFromMapperInfrastructureFailure() {
        var mapper = mock(WorkflowTemplateMapper.class);
        var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));
        var entity = storedEntity(7001L, 11L, null, "same_flow", 3);
        entity.setNodesPayload("[HOSTILE source and SQL");
        when(mapper.selectByIdForRuntime(11L, 101L, 7001L)).thenReturn(entity);
        assertThatThrownBy(() -> repository.findByIdForRuntime(11L, 101L, 7001L))
                .isExactlyInstanceOf(StoredTemplateDataException.class)
                .hasMessage("Stored workflow template data is invalid").hasNoCause();
        var infrastructure = new IllegalStateException("HOSTILE database connection", new RuntimeException("secret"));
        when(mapper.selectByIdForRuntime(11L, 101L, 7001L)).thenThrow(infrastructure);
        assertThatThrownBy(() -> repository.findByIdForRuntime(11L, 101L, 7001L)).isSameAs(infrastructure);
        verify(mapper, never()).insert(any(WorkflowTemplateEntity.class));
    }

    @Test
    void historyRejectsMalformedPublishedActorsInsteadOfInventingAnUnknownMaintainer() {
        var mapper = mock(WorkflowTemplateMapper.class);
        var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.systemUTC());
        var row = storedEntity(7001L, 11L, null, "same_flow", 3);
        when(mapper.selectOne(any())).thenReturn(row);
        for (String actor : List.of("0", "-1", "unknown", " 71", "071", "9223372036854775808")) {
            row.setPublishedBy(actor);
            assertThatThrownBy(() -> repository.findExactHistory(11L, null, "same_flow", 7001L))
                    .as(actor).isExactlyInstanceOf(StoredTemplateDataException.class);
        }
        row.setPublishedBy("71");
        assertThat(repository.findExactHistory(11L, null, "same_flow", 7001L).orElseThrow().publishedBy()).isEqualTo(71L);
        row.setPublishedBy(null);
        assertThat(repository.findExactHistory(11L, null, "same_flow", 7001L).orElseThrow().publishedBy()).isNull();
    }

    @Test
    void insertRejectsSuppliedIdAlreadyOwnedByAnotherScope() {
        WorkflowTemplateMapper mapper = mock(WorkflowTemplateMapper.class);
        when(mapper.insert(any(WorkflowTemplateEntity.class)))
                .thenThrow(new DuplicateKeyException("duplicate supplied id"));
        MybatisPlusWorkflowTemplateRepository repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));

        assertIdentityConflict(() -> repository.insert(persistedTemplate(
                7001L,
                12L,
                101L,
                "duplicate-id"
        )));
        verify(mapper).insert(any(WorkflowTemplateEntity.class));
        verify(mapper, never()).selectById(any());
    }

    @Test
    void saveRejectsSuppliedIdentityOutsideItsScopedRevisionWithoutInsertFallback() {
        var mapper = mock(WorkflowTemplateMapper.class);
        var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.systemUTC());
        assertVersionConflict(() -> repository.save(edited(persistedTemplate(7001L, 12L, 101L, "cross-scope"))));
        verify(mapper).updateExactIdentity(any(), org.mockito.ArgumentMatchers.eq(0L));
        verify(mapper, never()).insert(any(WorkflowTemplateEntity.class));
    }

    @Test
    void saveRejectsReplacedSemanticIdentityWithoutInsertFallback() {
        var mapper = mock(WorkflowTemplateMapper.class);
        var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.systemUTC());
        assertVersionConflict(() -> repository.save(edited(persistedTemplate(7002L, 11L, 101L, "same-semantic-key"))));
        verify(mapper).updateExactIdentity(any(), org.mockito.ArgumentMatchers.eq(0L));
        verify(mapper, never()).insert(any(WorkflowTemplateEntity.class));
    }

    @Test
    void saveCarriesTheExactOwnerCounterAndLastEditor() {
        var mapper = mock(WorkflowTemplateMapper.class);
        when(mapper.updateExactIdentity(any(), org.mockito.ArgumentMatchers.eq(0L))).thenReturn(1);
        var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.systemUTC());
        repository.save(edited(persistedTemplate(7001L, 11L, null, "valid-update")));
        var capture = ArgumentCaptor.forClass(WorkflowTemplateEntity.class);
        verify(mapper).updateExactIdentity(capture.capture(), org.mockito.ArgumentMatchers.eq(0L));
        assertThat(capture.getValue().getId()).isEqualTo(7001L);
        assertThat(capture.getValue().getAppId()).isEqualTo(11L);
        assertThat(capture.getValue().getTenantId()).isNull();
        assertThat(capture.getValue().getUpdatedById()).isEqualTo(72L);
        assertThat(capture.getValue().getVersionNo()).isEqualTo(1L);
        verify(mapper, never()).insert(any(WorkflowTemplateEntity.class));
    }

    @Test
    void saveWithoutPersistedIdentityCannotResolveOrCreateAnotherRow() {
        var mapper = mock(WorkflowTemplateMapper.class);
        var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.systemUTC());
        assertVersionConflict(() -> repository.save(edited(persistedTemplate(null, 11L, null, "missing-identity"))));
        org.mockito.Mockito.verifyNoInteractions(mapper);
    }

    @Test
    void saveWithoutNextAuditCounterCannotWriteOrInsert() {
        var mapper = mock(WorkflowTemplateMapper.class);
        var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.systemUTC());
        assertVersionConflict(() -> repository.save(persistedTemplate(7001L, 11L, 101L, "missing-counter")));
        org.mockito.Mockito.verifyNoInteractions(mapper);
    }

    @Test
    void conditionalUpdateMatchesTheFullExactIdentityAndPreservesCreationAudit() throws NoSuchMethodException {
        Update update = WorkflowTemplateMapper.class
                .getMethod("updateExactIdentity", WorkflowTemplateEntity.class, long.class)
                .getAnnotation(Update.class);

        String sql = String.join("\n", update.value());
        assertThat(sql)
                .contains("where id = #{entity.id}")
                .contains("and app_id = #{entity.appId}")
                .contains("<if test=\"entity.tenantId == null\">")
                .contains("and tenant_id is null")
                .contains("<if test=\"entity.tenantId != null\">")
                .contains("and tenant_id = #{entity.tenantId}")
                .contains("and flow_code = #{entity.flowCode}")
                .contains("and version = #{entity.version}")
                .contains("flow_name = #{entity.flowName}")
                .contains("flow_mode = #{entity.flowMode}")
                .contains("status = #{entity.status}")
                .contains("service_scope = #{entity.serviceScope}")
                .contains("nodes_payload = #{entity.nodesPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler}")
                .contains("config_payload = #{entity.configPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler}")
                .contains("graph_payload = #{entity.graphPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler}")
                .contains("compiled_payload = #{entity.compiledPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler}")
                .contains("designer_payload = #{entity.designerPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler}")
                .contains("content_hash = #{entity.contentHash}")
                .contains("description = #{entity.description}")
                .contains("updated_at = #{entity.updatedAt}")
                .contains("version_no = version_no + 1")
                .doesNotContain("created_at =")
                .doesNotContain("published_by =").doesNotContain("published_at =").doesNotContain("created_by_id =");
    }

    @Test
    void inMemoryRepositoryRejectsDuplicateAndCrossScopeIds() {
        InMemoryWorkflowTemplateRepository repository = new InMemoryWorkflowTemplateRepository();
        repository.insert(persistedTemplate(7001L, 11L, 101L, "original"));

        assertIdentityConflict(() -> repository.insert(persistedTemplate(
                7001L,
                12L,
                101L,
                "duplicate-id"
        )));
        assertIdentityConflict(() -> repository.insert(persistedTemplate(
                7002L,
                11L,
                101L,
                "same-key-different-id-insert"
        )));
        assertIdentityConflict(() -> repository.save(persistedTemplate(
                7001L,
                11L,
                102L,
                "cross-tenant-save"
        )));
        assertIdentityConflict(() -> repository.save(persistedTemplate(
                7002L,
                11L,
                101L,
                "same-key-different-id"
        )));

        WorkflowTemplate unchanged = repository.findByVersion(11L, 101L, "same_flow", 3).orElseThrow();
        assertThat(unchanged.id()).isEqualTo(7001L);
        assertThat(unchanged.description()).isEqualTo("original");
        assertThat(repository.findByVersion(12L, 101L, "same_flow", 3)).isEmpty();
        assertThat(repository.findByVersion(11L, 102L, "same_flow", 3)).isEmpty();
    }

    @Test
    void roundTripsSameFlowVersionWithoutCrossingAppOrTenantScopes() {
        List<WorkflowTemplateEntity> stored = new ArrayList<>();
        WorkflowTemplateMapper mapper = scopedStorageMapper(stored);
        MybatisPlusWorkflowTemplateRepository repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));
        repository.insert(persistedTemplate(1100L, 11L, null, "app-shared"));
        repository.insert(persistedTemplate(1101L, 11L, 101L, "tenant-101"));
        repository.insert(persistedTemplate(1102L, 11L, 102L, "tenant-102"));
        repository.insert(persistedTemplate(1201L, 12L, 101L, "app-12-tenant-101"));

        WorkflowTemplate tenant101 = repository.findByVersion(11L, 101L, "same_flow", 3).orElseThrow();
        WorkflowTemplate tenant102 = repository.findByVersion(11L, 102L, "same_flow", 3).orElseThrow();
        WorkflowTemplate app12 = repository.findByVersion(12L, 101L, "same_flow", 3).orElseThrow();
        WorkflowTemplate sharedFallback = repository.findByVersion(11L, 103L, "same_flow", 3).orElseThrow();

        assertThat(tenant101.id()).isEqualTo(1101L);
        assertThat(tenant101.description()).isEqualTo("tenant-101");
        assertThat(tenant102.id()).isEqualTo(1102L);
        assertThat(tenant102.description()).isEqualTo("tenant-102");
        assertThat(app12.id()).isEqualTo(1201L);
        assertThat(app12.description()).isEqualTo("app-12-tenant-101");
        assertThat(sharedFallback.id()).isEqualTo(1100L);
        assertThat(sharedFallback.appId()).isEqualTo(11L);
        assertThat(sharedFallback.tenantId()).isNull();
        assertThat(sharedFallback.appShared()).isTrue();
        assertThat(sharedFallback.tenantOverride()).isFalse();
        assertThat(stored).hasSize(4);
    }

    @Test
    void insertHonorsSuppliedIdsAndGeneratesOnlyWhenAbsent() {
        List<WorkflowTemplateEntity> inserted = new ArrayList<>();
        WorkflowTemplateMapper mapper = mock(WorkflowTemplateMapper.class, invocation -> {
            if ("insert".equals(invocation.getMethod().getName())) {
                inserted.add(invocation.getArgument(0));
                return 1;
            }
            return Answers.RETURNS_DEFAULTS.answer(invocation);
        });
        MybatisPlusWorkflowTemplateRepository repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));

        repository.insert(persistedTemplate(7001L, 11L, 101L, "supplied-insert"));
        repository.insert(persistedTemplate(null, 11L, 102L, "generated-insert"));
        repository.insert(persistedTemplate(7003L, 12L, 101L, "supplied-insert-two"));

        assertThat(inserted).extracting(WorkflowTemplateEntity::getId)
                .containsExactly(7001L, inserted.get(1).getId(), 7003L);
        assertThat(inserted.get(1).getId()).isNotNull().isPositive();
        verify(mapper, times(3)).insert(any(WorkflowTemplateEntity.class));
    }

    @Test
    void inMemoryRepositoryAssignsAndRetainsTheStorageId() {
        InMemoryWorkflowTemplateRepository repository = new InMemoryWorkflowTemplateRepository();
        repository.insert(persistedTemplate(null, 11L, 101L, "created"));

        WorkflowTemplate created = repository.findByVersion(11L, 101L, "same_flow", 3).orElseThrow();
        repository.save(new WorkflowTemplate(created.id(), created.appId(), created.tenantId(), created.flowCode(), created.flowName(),
                created.flowMode(), created.version(), created.status(), created.serviceScope(), created.nodes(), created.templateConfig(),
                created.graphDefinition(), created.compiledPayload(), created.contentHash(), "updated", created.publishedAt(),
                edited(created).audit()));
        WorkflowTemplate updated = repository.findByVersion(11L, 101L, "same_flow", 3).orElseThrow();

        assertThat(created.id()).isNotNull().isPositive();
        assertThat(updated.id()).isEqualTo(created.id());
        assertThat(updated.description()).isEqualTo("updated");
    }

    @Test
    void locksExactTenantTemplateVersionForStateTransition() {
        WorkflowTemplateEntity entity = templateEntity();
        AtomicReference<String> mapperMethod = new AtomicReference<>();
        WorkflowTemplateMapper mapper = mock(WorkflowTemplateMapper.class, invocation -> {
            mapperMethod.set(invocation.getMethod().getName());
            if ("selectByAppTenantFlowCodeAndVersionForUpdate".equals(invocation.getMethod().getName())) {
                return entity;
            }
            return Answers.RETURNS_DEFAULTS.answer(invocation);
        });
        MybatisPlusWorkflowTemplateRepository repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));
        Optional<WorkflowTemplate> result = repository.findByVersionForUpdate(2L, 7L, "onboarding", 3);

        assertThat(result).get().satisfies(template -> {
            assertThat(template.appId()).isEqualTo(2L);
            assertThat(template.tenantId()).isEqualTo(7L);
            assertThat(template.flowCode()).isEqualTo("onboarding");
            assertThat(template.version()).isEqualTo(3);
        });
        assertThat(mapperMethod).hasValue("selectByAppTenantFlowCodeAndVersionForUpdate");
    }

    @Test
    void findsVisibleSharedTemplateVersionForReadOnlyAccess() {
        WorkflowTemplateEntity entity = templateEntity();
        entity.setTenantId(null);
        WorkflowTemplateMapper mapper = mock(WorkflowTemplateMapper.class);
        when(mapper.selectVisibleByAppTenantFlowCodeAndVersion(2L, 7L, "onboarding", 3))
                .thenReturn(entity);
        MybatisPlusWorkflowTemplateRepository repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));

        Optional<WorkflowTemplate> result = repository.findByVersion(2L, 7L, "onboarding", 3);

        assertThat(result).get().satisfies(template -> {
            assertThat(template.appId()).isEqualTo(2L);
            assertThat(template.tenantId()).isNull();
            assertThat(template.flowCode()).isEqualTo("onboarding");
            assertThat(template.version()).isEqualTo(3);
        });
        verify(mapper).selectVisibleByAppTenantFlowCodeAndVersion(2L, 7L, "onboarding", 3);
    }

    @Test
    void findsCurrentPublishedTemplatesWithOneMapperQueryWithinCurrentApp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "workflow-template-test"),
                WorkflowTemplateEntity.class);
        WorkflowTemplateMapper mapper = mock(WorkflowTemplateMapper.class);
        WorkflowTemplateEntityConverter converter = new WorkflowTemplateEntityConverter(new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));
        when(mapper.selectRuntimeRows(any())).thenReturn(List.of(
                converter.toEntity(template(1L, null, "FLOW_A", 9)),
                converter.toEntity(template(2L, null, "FLOW_A", 4)),
                converter.toEntity(template(2L, 1L, "FLOW_A", 1)),
                converter.toEntity(template(2L, 1L, "FLOW_A", 2)),
                converter.toEntity(template(2L, null, "FLOW_B", 3))
        ));
        MybatisPlusWorkflowTemplateRepository repository =
                new MybatisPlusWorkflowTemplateRepository(mapper, converter);

        Map<String, WorkflowTemplate> templates = repository.findCurrentPublished(
                2L,
                1L,
                Set.of("FLOW_A", "FLOW_B")
        );

        assertThat(templates.get("FLOW_A").appId()).isEqualTo(2L);
        assertThat(templates.get("FLOW_A").tenantId()).isEqualTo(1L);
        assertThat(templates.get("FLOW_A").version()).isEqualTo(2);
        assertThat(templates.get("FLOW_B").appId()).isEqualTo(2L);
        assertThat(templates.get("FLOW_B").tenantId()).isNull();
        assertThat(templates.get("FLOW_B").version()).isEqualTo(3);
        verify(mapper).selectRuntimeRows(any());
    }

    @Test
    void pagesCatalogThroughMapperWithinRequiredScope() {
        WorkflowTemplateMapper mapper = mock(WorkflowTemplateMapper.class);
        WorkflowTemplateCatalogItem item = new WorkflowTemplateCatalogItem(io.saasforge.metadata.MetadataScope.TENANT,
                "agent-onboarding",
                "Agent onboarding",
                WorkflowFlowMode.GRAPH,
                3,
                WorkflowTemplateStatus.DRAFT,
                2,
                Instant.parse("2026-08-26T08:00:00Z"),
                Instant.parse("2026-08-26T09:00:00Z")
        );
        when(mapper.selectTemplateCatalog(2L, 7L, "agent", "GRAPH", "DRAFT", 20, 20))
                .thenReturn(List.of(item));
        when(mapper.countTemplateCatalog(2L, 7L, "agent", "GRAPH", "DRAFT")).thenReturn(1L);
        MybatisPlusWorkflowTemplateRepository repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));

        WorkflowTemplateCatalogPage page = repository.page(2L, 7L, new WorkflowTemplateCatalogQuery(io.saasforge.metadata.MetadataScope.TENANT,
                2,
                20,
                " agent ",
                WorkflowFlowMode.GRAPH,
                WorkflowTemplateStatus.DRAFT
        ));

        assertThat(page.items()).containsExactly(item);
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.pageNo()).isEqualTo(2);
        verify(mapper).selectTemplateCatalog(2L, 7L, "agent", "GRAPH", "DRAFT", 20, 20);
        verify(mapper).countTemplateCatalog(2L, 7L, "agent", "GRAPH", "DRAFT");
    }

    @Test
    void listsTemplateVersionsThroughMapperWithinRequiredScope() {
        WorkflowTemplateMapper mapper = mock(WorkflowTemplateMapper.class);
        WorkflowTemplateVersionItem version = new WorkflowTemplateVersionItem(io.saasforge.metadata.MetadataScope.TENANT,
                "agent-onboarding",
                2,
                WorkflowFlowMode.GRAPH,
                WorkflowTemplateStatus.PUBLISHED,
                Instant.parse("2026-08-26T08:00:00Z"),
                Instant.parse("2026-08-26T09:00:00Z")
        );
        when(mapper.selectTemplateVersions(2L, 7L, "agent-onboarding")).thenReturn(List.of(version));
        MybatisPlusWorkflowTemplateRepository repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));

        List<WorkflowTemplateVersionItem> versions = repository.listVersions(2L, 7L, "agent-onboarding");

        assertThat(versions).containsExactly(version);
        verify(mapper).selectTemplateVersions(2L, 7L, "agent-onboarding");
    }

    @Test
    void catalogQueriesUseDynamicOptionalPredicates() throws NoSuchMethodException {
        Select selectItems = WorkflowTemplateMapper.class
                .getMethod(
                        "selectTemplateCatalog",
                        Long.class,
                        Long.class,
                        String.class,
                        String.class,
                        String.class,
                        int.class,
                        int.class
                )
                .getAnnotation(Select.class);
        Select countItems = WorkflowTemplateMapper.class
                .getMethod(
                        "countTemplateCatalog",
                        Long.class,
                        Long.class,
                        String.class,
                        String.class,
                        String.class
                )
                .getAnnotation(Select.class);

        assertOptionalCatalogPredicates(String.join("\n", selectItems.value()));
        assertOptionalCatalogPredicates(String.join("\n", countItems.value()));
    }

    @Test
    void catalogQueriesSelectOnlyTheExactAuthorOwner() throws NoSuchMethodException {
        Select selectItems = WorkflowTemplateMapper.class
                .getMethod(
                        "selectTemplateCatalog",
                        Long.class,
                        Long.class,
                        String.class,
                        String.class,
                        String.class,
                        int.class,
                        int.class
                )
                .getAnnotation(Select.class);
        Select countItems = WorkflowTemplateMapper.class
                .getMethod(
                        "countTemplateCatalog",
                        Long.class,
                        Long.class,
                        String.class,
                        String.class,
                        String.class
                )
                .getAnnotation(Select.class);

        assertExactTemplateOwner(String.join("\n", selectItems.value()));
        assertExactTemplateOwner(String.join("\n", countItems.value()));
    }

    @Test
    void versionQuerySelectsOnlyTheExactAuthorOwner() throws NoSuchMethodException {
        Select selectVersions = WorkflowTemplateMapper.class
                .getMethod(
                        "selectTemplateVersions",
                        Long.class,
                        Long.class,
                        String.class
                )
                .getAnnotation(Select.class);

        String sql = String.join("\n", selectVersions.value());
        assertThat(sql)
                .contains("visible.tenant_id is not distinct from #{tenantId}")
                .contains("candidate.tenant_id is not distinct from #{tenantId}")
                .contains("candidate.version = visible.version")
                .doesNotContain("tenant_id is null or", "case when candidate.tenant_id = #{tenantId} then 1 else 0 end desc")
                .contains("visible.version desc");
    }

    private static WorkflowTemplateEntity templateEntity() {
        WorkflowTemplateEntity entity = new WorkflowTemplateEntity();
        entity.setCreatedByType("SYSTEM");
        entity.setCreatedById(null);
        entity.setCreatedExecutionReference("fixture:MybatisPlusWorkflowTemplateRepositoryTest");
        entity.setCreatedAt(java.time.Instant.EPOCH);
        entity.setUpdatedByType("SYSTEM");
        entity.setUpdatedById(null);
        entity.setUpdatedExecutionReference("fixture:MybatisPlusWorkflowTemplateRepositoryTest");
        entity.setUpdatedAt(java.time.Instant.EPOCH);
        entity.setDesignerPayload("{}");
        entity.setConfigPayload("{}");
        entity.setCompiledPayload("{}");
        entity.setGraphPayload("{\"edges\":[],\"limits\":{}}");
        entity.setNodesPayload("[]");
        entity.setFlowMode("GRAPH");
        entity.setId(101L);
        entity.setAppId(2L);
        entity.setTenantId(7L);
        entity.setFlowCode("onboarding");
        entity.setFlowName("Onboarding");
        entity.setVersion(3);
        entity.setStatus(WorkflowTemplateStatus.DRAFT.name());
        entity.setNodesPayload("[]");
        entity.setConfigPayload("{}");
        entity.setCreatedAt(Instant.parse("2026-07-15T08:00:00Z"));
        entity.setUpdatedAt(Instant.parse("2026-07-15T08:00:00Z"));
        entity.setVersionNo(4);
        return entity;
    }

    private static WorkflowTemplateEntity storedEntity(
            Long id,
            Long appId,
            Long tenantId,
            String flowCode,
            int version
    ) {
        WorkflowTemplateEntity entity = templateEntity();
        entity.setId(id);
        entity.setAppId(appId);
        entity.setTenantId(tenantId);
        entity.setFlowCode(flowCode);
        entity.setVersion(version);
        return entity;
    }

    private static void assertIdentityConflict(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(ApplicationException.class, exception -> {
                    assertThat(exception.errorType()).isEqualTo(ErrorType.CONFLICT);
                    assertThat(exception.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_IDENTITY_CONFLICT");
                });
    }

    private static void assertVersionConflict(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(ApplicationException.class, exception -> {
                    assertThat(exception.errorType()).isEqualTo(ErrorType.CONFLICT);
                    assertThat(exception.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_VERSION_CONFLICT");
                });
    }

    private static WorkflowTemplate template(Long appId, Long tenantId, String flowCode, int version) {
        return new WorkflowTemplate(null, appId, tenantId, flowCode, flowCode, io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, version, WorkflowTemplateStatus.PUBLISHED, null, List.of(), Map.of(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty(), Map.of(), null, null, Instant.parse("2026-07-15T08:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:MybatisPlusWorkflowTemplateRepositoryTest"), java.time.Instant.EPOCH));
    }

    private static WorkflowTemplate persistedTemplate(
            Long id,
            Long appId,
            Long tenantId,
            String description
    ) {
        return new WorkflowTemplate(
                id,
                appId,
                tenantId,
                "same_flow",
                "Same flow",
                WorkflowFlowMode.GRAPH,
                3,
                WorkflowTemplateStatus.DRAFT,
                "service-scope",
                List.of(),
                Map.of("config", Map.of("preserved", true)),
                io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty(),
                Map.of("compiled", Map.of("preserved", true)),
                "sha256:content",
                description,
                Instant.parse("2026-08-30T10:15:30Z")
        , io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:MybatisPlusWorkflowTemplateRepositoryTest"), java.time.Instant.EPOCH));
    }

    private static WorkflowTemplate edited(WorkflowTemplate original) {
        var actor = new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER,
                72L, null);
        return new WorkflowTemplate(original.id(), original.appId(), original.tenantId(), original.flowCode(), original.flowName(),
                original.flowMode(), original.version(), original.status(), original.serviceScope(), original.nodes(), original.templateConfig(),
                original.graphDefinition(), original.compiledPayload(), original.contentHash(), original.description(), original.publishedAt(),
                original.audit().changed(actor, java.time.Instant.parse("2026-10-01T00:00:00Z")));
    }

    private static WorkflowTemplateMapper scopedStorageMapper(List<WorkflowTemplateEntity> stored) {
        return mock(WorkflowTemplateMapper.class, invocation -> {
            String method = invocation.getMethod().getName();
            if ("insert".equals(method)) {
                stored.add(invocation.getArgument(0));
                return 1;
            }
            if ("selectVisibleByAppTenantFlowCodeAndVersion".equals(method)) {
                Long appId = invocation.getArgument(0);
                Long tenantId = invocation.getArgument(1);
                String flowCode = invocation.getArgument(2);
                int version = invocation.getArgument(3);
                return stored.stream()
                        .filter(entity -> entity.getAppId().equals(appId))
                        .filter(entity -> entity.getTenantId() == null || entity.getTenantId().equals(tenantId))
                        .filter(entity -> entity.getFlowCode().equals(flowCode))
                        .filter(entity -> entity.getVersion() == version)
                        .max(Comparator.comparing(entity -> entity.getTenantId() != null))
                        .orElse(null);
            }
            return Answers.RETURNS_DEFAULTS.answer(invocation);
        });
    }

    private static void assertOptionalCatalogPredicates(String sql) {
        assertThat(sql)
                .contains("<if test=\"keyword != null\">")
                .contains("<if test=\"flowMode != null\">")
                .contains("<if test=\"status != null\">")
                .doesNotContain("#{keyword} is null")
                .doesNotContain("#{flowMode} is null")
                .doesNotContain("#{status} is null");
    }

    private static void assertExactTemplateOwner(String sql) {
        assertThat(sql)
                .contains("latest.tenant_id is not distinct from #{tenantId}")
                .contains("candidate.tenant_id is not distinct from #{tenantId}")
                .doesNotContain("tenant_id is null or", "case when candidate.tenant_id = #{tenantId} then 1 else 0 end desc")
                .contains("candidate.version desc");
    }
}
