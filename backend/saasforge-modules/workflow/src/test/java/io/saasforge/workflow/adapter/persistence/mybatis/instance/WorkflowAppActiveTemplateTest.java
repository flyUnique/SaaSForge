package io.saasforge.workflow.adapter.persistence.mybatis.instance;

import io.saasforge.workflow.core.WorkflowFlowMode;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WorkflowAppActiveTemplateTest {

    @Test
    void appWidePredicateIncludesAnotherTenantButExcludesDifferentAppsFlowsVersionsAndTerminalRuns() {
        var repository = new InMemoryWorkflowInstanceRepository();
        repository.save(instance(1L, 11L, 102L, "flow", 3, WorkflowInstanceStatus.ACTIVE));
        repository.save(instance(2L, 12L, 101L, "flow", 4, WorkflowInstanceStatus.ACTIVE));
        repository.save(instance(3L, 11L, 101L, "completed", 3, WorkflowInstanceStatus.COMPLETED));
        repository.save(instance(4L, 11L, 101L, "cancelled", 3, WorkflowInstanceStatus.CANCELLED));

        assertThat(repository.existsActiveByAppTemplate(11L, "flow", 3)).isTrue();
        assertThat(repository.existsActiveByTemplate(11L, 101L, "flow", 3)).isFalse();
        assertThat(repository.existsActiveByTemplate(11L, 102L, "flow", 3)).isTrue();
        assertThat(repository.existsActiveByAppTemplate(12L, "flow", 3)).isFalse();
        assertThat(repository.existsActiveByAppTemplate(11L, "flow", 4)).isFalse();
        assertThat(repository.existsActiveByAppTemplate(11L, "other", 3)).isFalse();
        assertThat(repository.existsActiveByAppTemplate(11L, "completed", 3)).isFalse();
        assertThat(repository.existsActiveByAppTemplate(11L, "cancelled", 3)).isFalse();
    }

    @Test
    void adapterUsesExplicitBooleanQueryWithoutLoadingRowsOrTenantData() {
        var mapper = mock(WorkflowInstanceMapper.class);
        var converter = mock(WorkflowInstanceEntityConverter.class);
        when(mapper.existsActiveByAppTemplate(11L, "flow", 3)).thenReturn(true);
        var repository = new MybatisPlusWorkflowInstanceRepository(mapper, converter);
        assertThat(repository.existsActiveByAppTemplate(11L, "flow", 3)).isTrue();
        assertThat(repository.existsActiveByAppTemplate(12L, "flow", 3)).isFalse();
        verifyNoInteractions(converter);

        var configuration = new MybatisConfiguration();
        configuration.addMapper(WorkflowInstanceMapper.class);
        var bound = configuration.getMappedStatement(WorkflowInstanceMapper.class.getName() + ".existsActiveByAppTemplate")
                .getBoundSql(Map.of("sourceAppId", 11L, "flowCode", "flow", "flowVersion", 3));
        assertThat(bound.getSql().replaceAll("\\s+", " ").trim()).isEqualTo(
                "select exists (select 1 from workflow_instance where source_app_id = ? and flow_code = ? and flow_version = ? and status = 'ACTIVE')");
        assertThat(bound.getParameterMappings()).extracting(mapping -> mapping.getProperty())
                .containsExactly("sourceAppId", "flowCode", "flowVersion");
    }

    @Test
    void invalidAppFlowAndVersionFailBeforeMapperAndInMemoryMatchesContract() {
        var mapper = mock(WorkflowInstanceMapper.class);
        var converter = mock(WorkflowInstanceEntityConverter.class);
        for (WorkflowInstanceRepository repository : List.of(
                new MybatisPlusWorkflowInstanceRepository(mapper, converter),
                new InMemoryWorkflowInstanceRepository())) {
            for (Long app : Arrays.asList(null, 0L, -1L)) {
                assertThatThrownBy(() -> repository.existsActiveByAppTemplate(app, "flow", 3))
                        .isInstanceOfAny(IllegalArgumentException.class, NullPointerException.class);
            }
            for (String flow : Arrays.asList(null, "", "  ")) {
                assertThatThrownBy(() -> repository.existsActiveByAppTemplate(11L, flow, 3))
                        .isInstanceOfAny(IllegalArgumentException.class, NullPointerException.class);
            }
            for (int version : new int[]{0, -1}) {
                assertThatThrownBy(() -> repository.existsActiveByAppTemplate(11L, "flow", version))
                        .isInstanceOf(IllegalArgumentException.class);
            }
        }
        verifyNoInteractions(mapper, converter);
    }

    @Test
    void emptyMemoryRepositoryReportsNoActiveInstances() {
        assertThat(new io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository().existsActiveByAppTemplate(11L, "flow", 3)).isFalse();
    }

    private static WorkflowInstance instance(long id, long app, long tenant, String flow, int version,
                                             WorkflowInstanceStatus status) {
        return new WorkflowInstance(tenant, app, id, flow, io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, version, status, null, null, null, null, null, 0L, 31L, "sha256:" + "a".repeat(64));
    }
}
