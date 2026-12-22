package io.saasforge.workflow.adapter.persistence.mybatis.instance;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowInstanceEntityConverterTest {
    private final WorkflowInstanceEntityConverter converter = new WorkflowInstanceEntityConverter();

    @Test
    void preservesExactPublishedGraphBindingAndSourceApp() {
        var instance = WorkflowInstanceStatePersistenceTest.instance();
        var entity = converter.toInstanceEntity(instance);
        assertThat(entity.getSourceAppId()).isEqualTo(11L);
        assertThat(entity.getFlowMode()).isEqualTo("GRAPH");
        assertThat(converter.toDomain(entity)).usingRecursiveComparison().isEqualTo(instance);
    }

    @Test
    void rejectsMissingOrSequentialRuntimeMode() {
        var entity = converter.toInstanceEntity(WorkflowInstanceStatePersistenceTest.instance());
        entity.setFlowMode(null);
        assertThatThrownBy(() -> converter.toDomain(entity)).isInstanceOf(NullPointerException.class);
        entity.setFlowMode("SEQUENTIAL");
        assertThatThrownBy(() -> converter.toDomain(entity)).isInstanceOf(IllegalArgumentException.class);
    }
}
