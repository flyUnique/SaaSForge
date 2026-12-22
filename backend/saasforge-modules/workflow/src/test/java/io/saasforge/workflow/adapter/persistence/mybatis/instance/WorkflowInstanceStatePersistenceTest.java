package io.saasforge.workflow.adapter.persistence.mybatis.instance;

import io.saasforge.workflow.core.WorkflowFlowMode;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowOwnerType;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkflowInstanceStatePersistenceTest {

    private static final Instant START = Instant.parse("2026-08-30T01:00:00Z");
    private final WorkflowInstanceEntityConverter converter = new WorkflowInstanceEntityConverter();

    @Test
    void terminalUpdateExplicitlyClearsNullableStateAndKeepsSuppliedVersion() {
        WorkflowInstance instance = instance();
        instance.cancel(START.plusSeconds(60));
        WorkflowInstanceEntity entity = converter.toInstanceEntity(instance);
        var configuration = new MybatisConfiguration();
        configuration.addMapper(WorkflowInstanceMapper.class);
        var sql = configuration.getMappedStatement(WorkflowInstanceMapper.class.getName() + ".updateById")
                .getBoundSql(Map.of("et", entity));

        assertThat(sql.getSql().replaceAll("\\s+", " "))
                .contains("completed_at=?", "cancelled_at=?", "version_no=?");
        assertThat(entity.getCompletedAt()).isNull();
        assertThat(entity.getCancelledAt()).isEqualTo(START.plusSeconds(60));
        assertThat(entity.getVersionNo()).isEqualTo(8);
        assertThat(converter.toDomain(entity))
                .usingRecursiveComparison().isEqualTo(instance);
    }



    static WorkflowInstance instance() {
        return new WorkflowInstance(21L, 11L, 81L, "flow", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 3, WorkflowInstanceStatus.ACTIVE, START, null, null, START, START, 7, 31L, "sha256:" + "a".repeat(64));
    }
}
