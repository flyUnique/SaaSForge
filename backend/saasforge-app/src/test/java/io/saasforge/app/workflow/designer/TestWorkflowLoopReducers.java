package io.saasforge.app.workflow.designer;

import io.saasforge.workflow.core.runtime.WorkflowLoopReducer;
import io.saasforge.workflow.core.runtime.WorkflowLoopReduceContext;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerContract;

import io.saasforge.workflow.core.graph.WorkflowDataClassification;
import io.saasforge.workflow.core.graph.WorkflowDataLimits;
import io.saasforge.workflow.core.graph.WorkflowDataType;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Property;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Protection;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

final class TestWorkflowLoopReducers {
    private TestWorkflowLoopReducers() { }

    static WorkflowLoopReducer declared(String key, Function<WorkflowLoopReduceContext, Map<String, Object>> action) {
        Protection normal = new Protection(WorkflowDataClassification.NORMAL, true, true);
        ObjectShape empty = new ObjectShape(false, normal, List.of(), Map.of());
        ObjectShape iteration = new ObjectShape(false, normal, List.of(), Map.of(
                "iterationNo", new Property(true, new Scalar(WorkflowDataType.NUMBER, false, normal, List.of())),
                "nodeOutputs", new Property(true, empty)));
        var contract = new WorkflowLoopReducerContract(key, "test-v1", "sha256:" + "a".repeat(64),
                empty, iteration, WorkflowDataLimits.nativeMaximums());
        return new WorkflowLoopReducer() {
            @Override
            public Map<String, Object> reduce(WorkflowLoopReduceContext context) { return action.apply(context); }
            @Override
            public WorkflowLoopReducerContract outputContract() { return contract; }
        };
    }
}
