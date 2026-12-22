package io.saasforge.workflow.adapter.persistence.mybatis.template;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import org.apache.ibatis.mapping.BoundSql;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class ExactWorkflowTemplateReadTest {

    @Test
    void exactReadsAndLocksSeparateTwoAppsSharedRowsAndTwoTenantOverrides() {
        List<WorkflowTemplateEntity> rows = new ArrayList<>();
        for (long app : new long[]{11, 12}) {
            for (Long owner : Arrays.asList(null, 101L, 102L)) {
                rows.add(entity(app * 1000 + (owner == null ? 0 : owner), app, owner, 43));
            }
        }
        var repository = repository(rows);
        for (var row : rows) {
            WorkflowTemplate read = read(repository, row.getAppId(), row.getTenantId(), "same_flow", 3);
            var revision = lock(repository, row.getAppId(), row.getTenantId(), "same_flow", 3).orElseThrow();
            assertThat(read.id()).isEqualTo(row.getId());
            assertThat(revision.template()).isEqualTo(read);
            assertThat(revision.versionNo()).isEqualTo(43L);
            assertSnapshot(read);
        }
    }

    @Test
    void absentExactRowsNeverFallBackToSharedOrOtherScope() {
        var repository = repository(List.of(entity(11000L, 11L, null, 7), entity(12101L, 12L, 101L, 9)));
        for (String operation : List.of("findExactByVersion", "findExactByVersionForUpdate")) {
            assertThat(optional(repository, operation, 11L, 101L, "same_flow", 3)).isEmpty();
            assertThat(optional(repository, operation, 12L, null, "same_flow", 3)).isEmpty();
            assertThat(optional(repository, operation, 13L, null, "same_flow", 3)).isEmpty();
            assertThat(optional(repository, operation, 11L, null, "other", 3)).isEmpty();
            assertThat(optional(repository, operation, 11L, null, "same_flow", 4)).isEmpty();
        }
    }

    @Test
    void invalidExactKeysAreRejectedBeforeMapperAccess() {
        WorkflowTemplateMapper mapper = mock(WorkflowTemplateMapper.class);
        var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));
        for (String operation : List.of("findExactByVersion", "findExactByVersionForUpdate")) {
            for (Key key : invalidKeys()) {
                assertThatThrownBy(() -> optional(repository, operation, key.app(), key.owner(), key.flow(), key.version()))
                        .isInstanceOfAny(IllegalArgumentException.class, NullPointerException.class);
            }
        }
        verifyNoInteractions(mapper);
    }

    @Test
    void bothReadStatementsBindExactNullableOwnerWithoutPrecedenceOrNullParameters() {
        var configuration = new MybatisConfiguration();
        configuration.addMapper(WorkflowTemplateMapper.class);
        for (String method : List.of("selectExactByVersion", "selectExactByVersionForUpdate")) {
            String statement = WorkflowTemplateMapper.class.getName() + "." + method;
            assertThat(configuration.hasStatement(statement)).as("exact statement %s", method).isTrue();
            for (Long owner : Arrays.asList(null, 101L)) {
                Map<String, Object> parameters = new HashMap<>();
                parameters.put("appId", 12L);
                parameters.put("ownerTenantId", owner);
                parameters.put("flowCode", "same_flow");
                parameters.put("version", 3);
                BoundSql bound = configuration.getMappedStatement(statement).getBoundSql(parameters);
                assertThat(bound.getSql().replaceAll("\\s+", " ").trim()).isEqualTo(
                        "select * from workflow_template where app_id = ? and tenant_id "
                                + (owner == null ? "is null" : "= ?")
                                + " and flow_code = ? and version = ?"
                                + (method.endsWith("ForUpdate") ? " for update" : ""));
                assertThat(bound.getParameterMappings()).extracting(mapping -> mapping.getProperty())
                        .containsExactlyElementsOf(owner == null
                                ? List.of("appId", "flowCode", "version")
                                : List.of("appId", "ownerTenantId", "flowCode", "version"));
            }
        }
    }

    @Test
    void lockedRevisionRequiresPersistedPositiveIdAndNonnegativeStorageVersion() {
        for (Long id : Arrays.asList(null, 0L, -1L)) {
            assertThatThrownBy(() -> revision(template(id, 11L, null), 0))
                    .isInstanceOfAny(IllegalArgumentException.class, NullPointerException.class);
        }
        assertThatThrownBy(() -> revision(template(100L, 11L, null), -1))
                .isInstanceOf(IllegalArgumentException.class);
        var revision = revision(template(100L, 11L, null), Long.MAX_VALUE);
        assertThat(revision.versionNo()).isEqualTo(Long.MAX_VALUE);
        WorkflowTemplate snapshot = revision.template();
        assertThatThrownBy(() -> snapshot.templateConfig().put("overwritten", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> ((Map<?, ?>) snapshot.graphDefinition().designerPayload().get("canvas")).clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertSnapshot(snapshot);
    }

    @Test
    void lockedRevisionRejectsMutableLeavesInsteadOfPretendingTheSnapshotIsImmutable() {
        WorkflowTemplate row = template(100L, 11L, null);
        Map<String, Object> unsafe = Map.of("mutable", new StringBuilder("not-json"));
        for (int boundary = 0; boundary < 4; boundary++) {
            var graph = new WorkflowGraphDefinition(row.graphDefinition().edges(),
                    boundary == 2 ? unsafe : row.graphDefinition().limits(),
                    boundary == 3 ? unsafe : row.graphDefinition().designerPayload());
            var invalid = new WorkflowTemplate(row.id(), row.appId(), row.tenantId(), row.flowCode(),
                    row.flowName(), row.flowMode(), row.version(), row.status(), row.serviceScope(), row.nodes(),
                    boundary == 0 ? unsafe : row.templateConfig(), graph,
                    boundary == 1 ? unsafe : row.compiledPayload(), row.contentHash(), row.description(), row.publishedAt(), row.audit());
            assertThatThrownBy(() -> new LockedWorkflowTemplateRevision(invalid, 43)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void memoryAdapterRetainsExactIdentityAndRealIsolatedStorageVersions() {
        var repository = new InMemoryWorkflowTemplateRepository();
        for (long app : new long[]{11, 12}) {
            for (Long owner : Arrays.asList(null, 101L, 102L)) {
                repository.insert(template(app * 1000 + (owner == null ? 0 : owner), app, owner));
            }
        }
        var existing = template(11101L, 11L, 101L);
        repository.save(new WorkflowTemplate(existing.id(), existing.appId(), existing.tenantId(), existing.flowCode(), "Changed name",
                existing.flowMode(), existing.version(), existing.status(), existing.serviceScope(), existing.nodes(), existing.templateConfig(),
                existing.graphDefinition(), existing.compiledPayload(), existing.contentHash(), existing.description(), existing.publishedAt(),
                existing.audit().changed(MetadataMaintenanceActor.from(io.saasforge.workflow.core.template.WorkflowReleaseFixtures.context()),
                        io.saasforge.workflow.core.template.WorkflowReleaseFixtures.CLOCK.instant())));
        assertThat(lock(repository, 11L, 101L, "same_flow", 3).orElseThrow().versionNo()).isEqualTo(1L);
        assertThat(lock(repository, 12L, 101L, "same_flow", 3).orElseThrow().versionNo()).isEqualTo(0L);
        assertThat(read(repository, 11L, null, "same_flow", 3).id()).isEqualTo(11000L);
        assertThat(lock(repository, 11L, 103L, "same_flow", 3)).isEmpty();
        for (Key key : invalidKeys()) {
            assertThatThrownBy(() -> repository.findExactByVersion(key.app(), key.owner(), key.flow(), key.version()))
                    .isInstanceOfAny(IllegalArgumentException.class, NullPointerException.class);
        }
    }

    static WorkflowTemplate template(Long id, Long appId, Long owner) {
        return new WorkflowTemplate(id, appId, owner, "same_flow", "Same flow", WorkflowFlowMode.GRAPH,
                3, WorkflowTemplateStatus.DRAFT, "scope", List.of(new WorkflowNodeTemplate("form", "Form", io.saasforge.workflow.core.graph.WorkflowNodeType.FORM, WorkflowOwnerType.CUSTOMER, "view", 10, true, Map.of("next", "end"), Map.of("actions", List.of("submit")), Map.of("form", Map.of("formCode", "test_form")), Map.of("authorExtension", 9))),
                Map.of("author", Map.of("keep", true)),
                new WorkflowGraphDefinition(List.of(new WorkflowGraphEdge("edge", "form", "done", "end",
                        Map.of("input", "preserved"))), Map.of("budget", 7), Map.of("canvas", Map.of("x", 8))),
                Map.of("old", List.of("release")), "old-hash", "description", null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:ExactWorkflowTemplateReadTest"), java.time.Instant.EPOCH));
    }

    static WorkflowTemplateEntity entity(Long id, Long app, Long owner, long versionNo) {
        var entity = new WorkflowTemplateEntityConverter(new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC)).toEntity(template(id, app, owner));
        entity.setVersionNo(versionNo);
        entity.setCreatedAt(Instant.parse("2026-08-20T01:00:00Z"));
        entity.setUpdatedAt(Instant.parse("2026-08-29T01:00:00Z"));
        return entity;
    }

    static void assertSnapshot(WorkflowTemplate template) {
        assertThat(template.serviceScope()).isEqualTo("scope");
        assertThat(template.description()).isEqualTo("description");
        assertThat(template.templateConfig()).isEqualTo(Map.of("author", Map.of("keep", true)));
        assertThat(template.compiledPayload()).isEqualTo(Map.of("old", List.of("release")));
        assertThat(template.contentHash()).isEqualTo("old-hash");
        assertThat(template.graphDefinition().limits()).isEqualTo(Map.of("budget", 7));
        assertThat(template.graphDefinition().designerPayload()).isEqualTo(Map.of("canvas", Map.of("x", 8)));
        assertThat(template.nodes()).hasSize(1);
        assertThat(template.nodes().getFirst().actionSchema()).isEqualTo(Map.of("actions", List.of("submit")));
        assertThat(template.nodes().getFirst().config()).isEqualTo(Map.of("form", Map.of("formCode", "test_form")));
        assertThat(template.nodes().getFirst().nextRules()).isEqualTo(Map.of("next", "end"));
        assertThat(template.nodes().getFirst().extension()).isEqualTo(Map.of("authorExtension", 9));
        assertThat(template.graphDefinition().edges().getFirst().inputMapping()).isEqualTo(Map.of("input", "preserved"));
    }

    private static List<Key> invalidKeys() {
        return List.of(new Key(null, null, "same_flow", 3), new Key(0L, null, "same_flow", 3),
                new Key(-1L, null, "same_flow", 3), new Key(11L, 0L, "same_flow", 3),
                new Key(11L, -1L, "same_flow", 3), new Key(11L, null, null, 3),
                new Key(11L, null, "  ", 3), new Key(11L, null, "same_flow", 0),
                new Key(11L, null, "same_flow", -1));
    }

    private static MybatisPlusWorkflowTemplateRepository repository(List<WorkflowTemplateEntity> rows) {
        WorkflowTemplateMapper mapper = mock(WorkflowTemplateMapper.class, invocation -> {
            if (List.of("selectExactByVersion", "selectExactByVersionForUpdate").contains(invocation.getMethod().getName())) {
                return rows.stream().filter(row -> Objects.equals(row.getAppId(), invocation.getArgument(0))
                        && Objects.equals(row.getTenantId(), invocation.getArgument(1))
                        && Objects.equals(row.getFlowCode(), invocation.getArgument(2))
                        && Objects.equals(row.getVersion(), invocation.getArgument(3))).findFirst().orElse(null);
            }
            throw new AssertionError("Unexpected non-exact mapper call: " + invocation.getMethod().getName());
        });
        return new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));
    }

    static WorkflowTemplate read(WorkflowTemplateRepository repository, Long app, Long owner, String flow, int version) {
        return repository.findExactByVersion(app, owner, flow, version).orElseThrow();
    }

    static Optional<LockedWorkflowTemplateRevision> lock(WorkflowTemplateRepository repository, Long app, Long owner, String flow, int version) {
        return repository.findExactByVersionForUpdate(app, owner, flow, version);
    }

    private static Optional<?> optional(WorkflowTemplateRepository repository, String operation,
                                        Long app, Long owner, String flow, int version) {
        return switch (operation) {
            case "findExactByVersion" -> repository.findExactByVersion(app, owner, flow, version);
            case "findExactByVersionForUpdate" -> repository.findExactByVersionForUpdate(app, owner, flow, version);
            default -> throw new AssertionError(operation);
        };
    }

    static LockedWorkflowTemplateRevision revision(WorkflowTemplate template, long version) {
        return new LockedWorkflowTemplateRevision(template, version);
    }

    private record Key(Long app, Long owner, String flow, int version) {
    }
}
