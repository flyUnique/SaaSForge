package io.saasforge.workflow.adapter.persistence.mybatis.template;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision;
import io.saasforge.workflow.core.template.WorkflowTemplatePublicationFields;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import org.apache.ibatis.mapping.BoundSql;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.saasforge.workflow.adapter.persistence.mybatis.template.ExactWorkflowTemplateReadTest.template;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ExactWorkflowTemplateReleaseTest {

    private static final Instant NOW = Instant.parse("2026-08-31T01:02:03Z");

    @Test
    void publicationFieldsFreezeJsonAndPreserveLegacyNullHash() {
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("flag", true);
        inner.put("optional", null);
        List<Object> items = new ArrayList<>(List.of(inner));
        var fields = new WorkflowTemplatePublicationFields(Map.of("items", items), null, NOW, actor());
        inner.put("flag", false);
        items.clear();
        assertThat((List<?>) fields.compiledPayload().get("items")).hasSize(1);
        Map<?, ?> frozen = (Map<?, ?>) ((List<?>) fields.compiledPayload().get("items")).getFirst();
        assertThat(frozen.get("flag")).isEqualTo(true);
        assertThat(frozen.containsKey("optional")).isTrue();
        assertThat(frozen.get("optional")).isNull();
        assertThat(fields.contentHash()).isNull();
        assertThat(fields.publishedAt()).isEqualTo(NOW);
        assertThat(fields.publishedBy()).isEqualTo("91");
        assertThatThrownBy(() -> ((List<?>) fields.compiledPayload().get("items")).clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void publicationFieldsRejectUnsafeJsonAndMissingPublicationFacts() {
        for (Object unsafe : List.of(new StringBuilder("mutable"), Double.NaN, Double.POSITIVE_INFINITY)) {
            assertThatThrownBy(() -> new WorkflowTemplatePublicationFields(Map.of("unsafe", unsafe), null, NOW, actor()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        Map<String, Object> cycle = new HashMap<>();
        cycle.put("self", cycle);
        assertThatThrownBy(() -> new WorkflowTemplatePublicationFields(cycle, null, NOW, actor()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowTemplatePublicationFields(Map.of(), null, null, actor()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowTemplatePublicationFields(Map.of(), null, NOW, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowTemplatePublicationFields(Map.of(), null, NOW,
                MetadataMaintenanceActor.system("fixture:publication")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void publishSerializesOnlySuppliedReleaseAndUsesExpectedStorageVersion() throws Exception {
        var mapper = mock(WorkflowTemplateMapper.class);
        var expected = revision(null, WorkflowTemplateStatus.DRAFT, 43);
        var fields = fields();
        when(mapper.publishExact(eq(expected), any(String.class), eq(fields))).thenAnswer(invocation -> {
            String json = invocation.getArgument(1);
            assertThat(new tools.jackson.databind.json.JsonMapper().readValue(json, Map.class)).isEqualTo(Map.of("release", List.of("new")));
            assertThat(expected.versionNo()).isEqualTo(43);
            return 1;
        });
        var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));

        assertThat(repository.publishExact(expected, fields)).isTrue();
        ExactWorkflowTemplateReadTest.assertSnapshot(expected.template());
        verify(mapper, never()).insert(any(WorkflowTemplateEntity.class));
        verify(mapper, never()).updateExactIdentity(any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void zeroAffectedRowsAreConflictsWithoutAnyInsertOrLegacySaveFallback() {
        var mapper = mock(WorkflowTemplateMapper.class);
        var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));
        assertThat(repository.publishExact(revision(null, WorkflowTemplateStatus.DRAFT, 43), fields())).isFalse();
        assertThat(repository.archiveExact(revision(101L, WorkflowTemplateStatus.PUBLISHED, 43), modification(NOW))).isFalse();
        verify(mapper, never()).insert(any(WorkflowTemplateEntity.class));
        verify(mapper, never()).updateExactIdentity(any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void unexpectedUpdateCountsAreInvariantFailures() {
        for (int count : new int[]{2, -1}) {
            var mapper = mock(WorkflowTemplateMapper.class);
            when(mapper.publishExact(any(), any(), any())).thenReturn(count);
            when(mapper.archiveExact(any(), any())).thenReturn(count);
            var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));
            assertThatThrownBy(() -> repository.publishExact(revision(null, WorkflowTemplateStatus.DRAFT, 43), fields()))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> repository.archiveExact(revision(null, WorkflowTemplateStatus.PUBLISHED, 43), modification(NOW)))
                    .isInstanceOf(IllegalStateException.class);
            verify(mapper, never()).insert(any(WorkflowTemplateEntity.class));
        }
    }

    @Test
    void wrongExpectedStatusesNullFactsAndCounterOverflowFailBeforeMapper() {
        var mapper = mock(WorkflowTemplateMapper.class);
        var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));
        for (WorkflowTemplateStatus status : WorkflowTemplateStatus.values()) {
            if (status != WorkflowTemplateStatus.DRAFT) {
                assertThatThrownBy(() -> repository.publishExact(revision(null, status, 0), fields()))
                        .isInstanceOf(IllegalArgumentException.class);
            }
            if (status != WorkflowTemplateStatus.PUBLISHED) {
                assertThatThrownBy(() -> repository.archiveExact(revision(null, status, 0), modification(NOW)))
                        .isInstanceOf(IllegalArgumentException.class);
            }
        }
        assertThatThrownBy(() -> repository.publishExact(revision(null, WorkflowTemplateStatus.DRAFT, Long.MAX_VALUE), fields()))
                .isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> repository.archiveExact(revision(null, WorkflowTemplateStatus.PUBLISHED, Long.MAX_VALUE), modification(NOW)))
                .isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> repository.publishExact(null, fields())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> repository.publishExact(revision(null, WorkflowTemplateStatus.DRAFT, 0), null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> repository.archiveExact(revision(null, WorkflowTemplateStatus.PUBLISHED, 0), null))
                .isInstanceOf(NullPointerException.class);
        verifyNoInteractions(mapper);
    }

    @Test
    void publishAndArchiveSqlBindEveryExactIdentityAndOnlyAllowedUpdateColumns() {
        var configuration = new MybatisConfiguration();
        configuration.addMapper(WorkflowTemplateMapper.class);
        for (Long owner : Arrays.asList(null, 101L)) {
            for (String method : List.of("publishExact", "archiveExact")) {
                boolean publish = method.equals("publishExact");
                var expected = revision(owner, publish ? WorkflowTemplateStatus.DRAFT : WorkflowTemplateStatus.PUBLISHED, 43);
                Map<String, Object> args = Map.of("expected", expected, "publication", fields(),
                        "compiledPayload", "{\"release\":[\"new\"]}", "modification", modification(NOW));
                BoundSql bound = configuration.getMappedStatement(WorkflowTemplateMapper.class.getName() + "." + method)
                        .getBoundSql(args);
                String sql = bound.getSql().replaceAll("\\s+", " ").trim();
                String set = publish
                        ? "status = 'PUBLISHED', compiled_payload = ?, content_hash = ?, published_at = ?, published_by = ?, updated_at = ?, updated_by_type = ?, updated_by_id = ?, updated_execution_reference = ?, version_no = version_no + 1"
                        : "status = 'ARCHIVED', updated_at = ?, updated_by_type = ?, updated_by_id = ?, updated_execution_reference = ?, version_no = version_no + 1";
                assertThat(sql).isEqualTo("update workflow_template set " + set
                        + " where id = ? and app_id = ? and tenant_id " + (owner == null ? "is null" : "= ?")
                        + " and flow_code = ? and version = ? and status = ? and version_no = ?"
                        + " and version_no < 9223372036854775807");
                List<String> keys = new ArrayList<>(publish
                        ? List.of("compiledPayload", "publication.contentHash", "publication.publishedAt", "publication.publishedBy", "publication.publishedAt")
                        : List.of("modification.updatedAt"));
                String actorPrefix = publish ? "publication.actor." : "modification.actor.";
                keys.addAll(List.of(actorPrefix + "type", actorPrefix + "id", actorPrefix + "executionReference"));
                keys.addAll(List.of("expected.template.id", "expected.template.appId"));
                if (owner != null) {
                    keys.add("expected.template.tenantId");
                }
                keys.addAll(List.of("expected.template.flowCode", "expected.template.version", "expected.template.status", "expected.versionNo"));
                assertThat(bound.getParameterMappings()).extracting(mapping -> mapping.getProperty()).containsExactlyElementsOf(keys);
                if (publish) {
                    assertThat(bound.getParameterMappings().getFirst().getTypeHandler()).isInstanceOf(JsonbStringTypeHandler.class);
                }
                assertThat(configuration.newMetaObject(args).getValue("expected.template.status"))
                        .isEqualTo(publish ? WorkflowTemplateStatus.DRAFT : WorkflowTemplateStatus.PUBLISHED);
                assertThat(configuration.newMetaObject(args).getValue("expected.versionNo")).isEqualTo(43L);
            }
        }
    }

    @Test
    void inMemoryCasPreservesCompleteAuthorSnapshotAndRejectsStaleOrMismatchedRevisions() {
        var repository = new InMemoryWorkflowTemplateRepository();
        for (long app : new long[]{11, 12}) {
            for (Long owner : Arrays.asList(null, 101L, 102L)) {
                repository.insert(template(app * 1000 + (owner == null ? 0 : owner), app, owner));
            }
        }
        for (long app : new long[]{11, 12}) {
            for (Long owner : Arrays.asList(null, 101L, 102L)) {
                var locked = repository.findExactByVersionForUpdate(app, owner, "same_flow", 3).orElseThrow();
                assertThat(repository.publishExact(locked, fields())).isTrue();
                assertThat(repository.publishExact(locked, fields())).isFalse();
                var published = repository.findExactByVersionForUpdate(app, owner, "same_flow", 3).orElseThrow();
                assertThat(published.versionNo()).isEqualTo(1);
                assertThat(published.template()).usingRecursiveComparison()
                        .ignoringFields("status", "compiledPayload", "contentHash", "publishedAt", "audit.updatedBy", "audit.updatedAt", "audit.versionNo").isEqualTo(locked.template());
                assertThat(published.template().compiledPayload()).isEqualTo(Map.of("release", List.of("new")));
                assertThat(published.template().publishedAt()).isEqualTo(NOW);
                assertThat(repository.archiveExact(published, modification(NOW.plusSeconds(1)))).isTrue();
                assertThat(repository.archiveExact(published, modification(NOW.plusSeconds(2)))).isFalse();
                var archived = repository.findExactByVersionForUpdate(app, owner, "same_flow", 3).orElseThrow();
                assertThat(archived.versionNo()).isEqualTo(2);
                assertThat(archived.template()).usingRecursiveComparison().ignoringFields("status", "audit.updatedBy", "audit.updatedAt", "audit.versionNo").isEqualTo(published.template());
                assertThat(archived.template().status()).isEqualTo(WorkflowTemplateStatus.ARCHIVED);
            }
        }
        var absent = new LockedWorkflowTemplateRevision(template(999L, 13L, null), 0);
        assertThat(repository.publishExact(absent, fields())).isFalse();
        assertThat(repository.findExactByVersion(13L, null, "same_flow", 3)).isEmpty();
    }

    @Test
    void memoryArchiveIgnoresUnwrittenSnapshotFieldsJustLikeNarrowSql() {
        var repository = new InMemoryWorkflowTemplateRepository();
        var actual = revision(null, WorkflowTemplateStatus.PUBLISHED, 0);
        repository.insert(actual.template());
        WorkflowTemplate stored = actual.template();
        var supplied = new WorkflowTemplate(stored.id(), stored.appId(), stored.tenantId(), stored.flowCode(),
                stored.flowName(), stored.flowMode(), stored.version(), stored.status(), stored.serviceScope(),
                stored.nodes(), stored.templateConfig(), stored.graphDefinition(), Map.of("mustNotWrite", true),
                "must-not-write", stored.description(), NOW, stored.audit());
        assertThat(repository.archiveExact(new LockedWorkflowTemplateRevision(supplied, 0), modification(NOW))).isTrue();
        var archived = repository.findExactByVersion(11L, null, "same_flow", 3).orElseThrow();
        assertThat(archived).usingRecursiveComparison().ignoringFields("status", "audit.updatedBy", "audit.updatedAt", "audit.versionNo").isEqualTo(stored);
    }

    @Test
    void memoryCasRejectsMismatchedCoordinatesAndOverflowWithoutChangingStoredRow() {
        var repository = new InMemoryWorkflowTemplateRepository();
        WorkflowTemplate stored = template(100L, 11L, null);
        repository.insert(stored);
        for (WorkflowTemplate wrong : List.of(template(101L, 11L, null), template(100L, 12L, null),
                template(100L, 11L, 101L))) {
            assertThat(repository.publishExact(new LockedWorkflowTemplateRevision(wrong, 0), fields())).isFalse();
        }
        assertThat(repository.publishExact(new LockedWorkflowTemplateRevision(stored, 1), fields())).isFalse();
        assertThatThrownBy(() -> repository.publishExact(new LockedWorkflowTemplateRevision(stored, Long.MAX_VALUE), fields()))
                .isInstanceOf(ArithmeticException.class);
        assertThat(repository.findExactByVersion(11L, null, "same_flow", 3)).contains(stored);
        assertThat(repository.findExactByVersionForUpdate(11L, null, "same_flow", 3).orElseThrow().versionNo()).isZero();
    }

    @Test
    void persistenceAcceptsOldSequentialReleaseFieldsWithoutInventingACompiledArtifact() {
        var repository = new InMemoryWorkflowTemplateRepository();
        WorkflowTemplate draft = new WorkflowTemplate(100L, 11L, null, "sequential", "Sequential",
                WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT,
                null, List.of(), Map.of(), WorkflowGraphDefinition.empty(),
                Map.of("legacy", true), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:ExactWorkflowTemplateReleaseTest"), java.time.Instant.EPOCH));
        repository.insert(draft);
        var fields = new WorkflowTemplatePublicationFields(draft.compiledPayload(), draft.contentHash(), NOW, actor());
        assertThat(repository.publishExact(repository.findExactByVersionForUpdate(11L, null, "sequential", 1).orElseThrow(), fields)).isTrue();
        WorkflowTemplate published = repository.findExactByVersion(11L, null, "sequential", 1).orElseThrow();
        assertThat(published.compiledPayload()).isEqualTo(Map.of("legacy", true));
        assertThat(published.contentHash()).isNull();
        assertThat(published.flowMode()).isEqualTo(WorkflowFlowMode.GRAPH);
    }

    private static MetadataMaintenanceActor actor() {
        return new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER,
                91L, null);
    }
    private static io.saasforge.workflow.core.template.WorkflowTemplateModification modification(Instant timestamp) {
        return new io.saasforge.workflow.core.template.WorkflowTemplateModification(actor(), timestamp);
    }
    private static WorkflowTemplatePublicationFields fields() {
        return new WorkflowTemplatePublicationFields(Map.of("release", List.of("new")), "new-hash", NOW, actor());
    }

    private static LockedWorkflowTemplateRevision revision(Long owner, WorkflowTemplateStatus status, long versionNo) {
        WorkflowTemplate draft = template(100L, 11L, owner);
        return new LockedWorkflowTemplateRevision(new WorkflowTemplate(draft.id(), draft.appId(), draft.tenantId(),
                draft.flowCode(), draft.flowName(), draft.flowMode(), draft.version(), status, draft.serviceScope(),
                draft.nodes(), draft.templateConfig(), draft.graphDefinition(), draft.compiledPayload(), draft.contentHash(),
                draft.description(), draft.publishedAt(), draft.audit()), versionNo);
    }
}
