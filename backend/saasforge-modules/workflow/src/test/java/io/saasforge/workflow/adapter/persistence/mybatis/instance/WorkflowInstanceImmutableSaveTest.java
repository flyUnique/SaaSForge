package io.saasforge.workflow.adapter.persistence.mybatis.instance;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class WorkflowInstanceImmutableSaveTest {
    private static final String HASH = "sha256:" + "a".repeat(64);
    private static final WorkflowInstanceEntityConverter CONVERTER = new WorkflowInstanceEntityConverter();

    @ParameterizedTest
    @MethodSource("identityChanges")
    void rejectsChangedIdentityBeforeParentOrChildWrites(Consumer<WorkflowInstanceEntity> change) {
        WorkflowInstance incoming = instance(31L, HASH);
        WorkflowInstanceEntity existing = CONVERTER.toInstanceEntity(incoming);
        change.accept(existing);
        Fixture fixture = new Fixture(existing, 1);
        assertConflict(() -> fixture.repository.save(incoming));
        assertThat(fixture.writes).isEmpty();

        // A mismatched selected PK is a database-adapter corruption fixture; a different memory PK is a new row.
        if (!existing.getId().equals(incoming.instanceId())) {
            return;
        }
        if (!"GRAPH".equals(existing.getFlowMode()) || existing.getExpectedContentHash() == null) {
            assertThatThrownBy(() -> CONVERTER.toDomain(existing))
                    .isInstanceOf(IllegalArgumentException.class);
            return;
        }
        var memory = new InMemoryWorkflowInstanceRepository();
        WorkflowInstance original = CONVERTER.toDomain(existing);
        memory.save(original);
        assertConflict(() -> memory.save(incoming));
        assertThat(memory.findById(81L)).containsSame(original);
    }

    @ParameterizedTest
    @MethodSource("bindings")
    void equalBindingSavesStateWithoutInsertingAndPreservesNodeUpsert(Long id, String hash) {
        WorkflowInstance incoming = instance(id, hash);
        Fixture fixture = new Fixture(CONVERTER.toInstanceEntity(incoming), 1);
        incoming.cancel(incoming.startedAt().plusSeconds(5));
        fixture.repository.save(incoming);
        assertThat(fixture.writes).containsExactly("updateState");
        assertThat(fixture.saved.getTemplateId()).isEqualTo(id);
        assertThat(fixture.saved.getExpectedContentHash()).isEqualTo(hash);
        assertThat(fixture.saved.getStatus()).isEqualTo("CANCELLED");
        assertThat(fixture.saved.getCompletedAt()).isNull();
        assertThat(fixture.saved.getVersionNo()).isEqualTo(8);
        var memory = new InMemoryWorkflowInstanceRepository();
        memory.save(instance(id, hash));
        memory.save(incoming);
        assertThat(memory.findById(81L)).containsSame(incoming);
    }

    @ParameterizedTest
    @MethodSource("bindings")
    void newInsertCarriesExactBindingBeforeChildren(Long id, String hash) {
        Fixture fixture = new Fixture(null, 1);
        fixture.repository.save(instance(id, hash));
        assertThat(fixture.writes).containsExactly("insert");
        assertThat(fixture.saved.getTemplateId()).isEqualTo(id);
        assertThat(fixture.saved.getExpectedContentHash()).isEqualTo(hash);
    }

    @ParameterizedTest
    @MethodSource("badCounts")
    void rejectsNonSingleParentWriteWithoutChildWritesOrInsertFallback(boolean existing, int count) {
        WorkflowInstance incoming = instance(31L, HASH);
        Fixture fixture = new Fixture(existing ? CONVERTER.toInstanceEntity(incoming) : null, count);
        assertThatThrownBy(() -> fixture.repository.save(incoming)).isInstanceOf(RuntimeException.class);
        assertThat(fixture.writes).hasSize(1);
        if (existing) {
            assertThat(fixture.writes).doesNotContain("insert");
        }
    }


    @Test
    void stateSqlGuardsEveryImmutableFactAndExplicitNullBindingWithoutUpdatingIdentity() {
        var configuration = new MybatisConfiguration();
        configuration.addMapper(WorkflowInstanceMapper.class);
        String statement = WorkflowInstanceMapper.class.getName() + ".updateState";
        assertThat(configuration.hasStatement(statement)).isTrue();
        for (WorkflowInstance incoming : List.of(instance(31L, HASH))) {
            var entity = CONVERTER.toInstanceEntity(incoming);
            var bound = configuration.getMappedStatement(statement).getBoundSql(Map.of("entity", entity));
            String sql = bound.getSql().replaceAll("\\s+", " ").trim();
            assertThat(sql).isEqualTo("update workflow_instance set status = ?, completed_at = ?,"
                    + " cancelled_at = ?, updated_at = ?, version_no = ? where id = ? and source_app_id = ?"
                    + " and tenant_id = ? and flow_code = ? and flow_version = ? and flow_mode = ?"
                    + " and template_id " + (incoming.templateId() == null ? "is null" : "= ?")
                    + " and expected_content_hash " + (incoming.expectedContentHash() == null ? "is null" : "= ?"));
            var parameters = new ArrayList<>(List.of("entity.status", "entity.completedAt",
                    "entity.cancelledAt", "entity.updatedAt", "entity.versionNo", "entity.id", "entity.sourceAppId",
                    "entity.tenantId", "entity.flowCode", "entity.flowVersion", "entity.flowMode"));
            if (incoming.templateId() != null) {
                parameters.add("entity.templateId");
            }
            if (incoming.expectedContentHash() != null) {
                parameters.add("entity.expectedContentHash");
            }
            assertThat(bound.getParameterMappings()).extracting(mapping -> mapping.getProperty())
                    .containsExactlyElementsOf(parameters);
        }
    }

    @ParameterizedTest
    @MethodSource("bindings")
    void generatedInsertBindsBothNewColumnsAndGeneratedUpdateCannotOverwriteBinding(Long templateId, String hash) {
        var configuration = new MybatisConfiguration();
        configuration.addMapper(WorkflowInstanceMapper.class);
        var entity = CONVERTER.toInstanceEntity(instance(templateId, hash));
        var insert = configuration.getMappedStatement(WorkflowInstanceMapper.class.getName() + ".insert").getBoundSql(entity);
        assertThat(insert.getSql()).contains("template_id", "expected_content_hash");
        assertThat(insert.getParameterMappings()).extracting(mapping -> mapping.getProperty())
                .contains("templateId", "expectedContentHash");
        var update = configuration.getMappedStatement(WorkflowInstanceMapper.class.getName() + ".updateById")
                .getBoundSql(Map.of("et", entity));
        assertThat(update.getSql()).doesNotContain("template_id", "expected_content_hash");
    }

    static Stream<Arguments> bindings() {
        return Stream.of(Arguments.of(31L, HASH));
    }

    static Stream<Arguments> badCounts() {
        return Stream.of(Arguments.of(false, 0), Arguments.of(false, 2), Arguments.of(false, -1),
                Arguments.of(true, 0), Arguments.of(true, 2), Arguments.of(true, -1));
    }

    static Stream<Consumer<WorkflowInstanceEntity>> identityChanges() {
        return Stream.of(e -> e.setId(82L), e -> e.setSourceAppId(12L), e -> e.setTenantId(22L),
                e -> e.setFlowCode("other"), e -> e.setFlowVersion(4), e -> e.setFlowMode("SEQUENTIAL"),
                e -> e.setTemplateId(32L), e -> e.setExpectedContentHash("sha256:" + "b".repeat(64)),
                e -> e.setExpectedContentHash(null));
    }

    private static WorkflowInstance instance(Long templateId, String hash) {
        return instance(templateId, hash, hash == null ? WorkflowFlowMode.GRAPH : WorkflowFlowMode.GRAPH);
    }

    private static WorkflowInstance instance(Long templateId, String hash, WorkflowFlowMode mode) {
        WorkflowInstance old = WorkflowInstanceStatePersistenceTest.instance();
        return new WorkflowInstance(old.tenantId(), old.sourceAppId(), old.instanceId(), old.flowCode(), mode, old.flowVersion(), old.status(), old.startedAt(), old.completedAt(), old.cancelledAt(), old.createdAt(), old.updatedAt(), old.versionNo(), templateId, hash);
    }

    private static void assertConflict(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApplicationException.class,
                error -> assertThat(error.errorType()).isEqualTo(ErrorType.CONFLICT));
    }

    private static final class Fixture {
        private final List<String> writes = new ArrayList<>();
        private WorkflowInstanceEntity saved;
        private final MybatisPlusWorkflowInstanceRepository repository;

        private Fixture(WorkflowInstanceEntity existing, int count) {
            WorkflowInstanceMapper instances = mock(WorkflowInstanceMapper.class, call -> {
                if (call.getMethod().getName().equals("selectById")) {
                    return existing;
                }
                writes.add(call.getMethod().getName());
                saved = call.getArgument(0);
                return count;
            });
            repository = new MybatisPlusWorkflowInstanceRepository(instances, CONVERTER);
        }
    }
}
