package io.saasforge.workflow.core.runtime;

import java.util.Map;

public interface WorkflowLoopReducer {

    Map<String, Object> reduce(WorkflowLoopReduceContext context);

    WorkflowLoopReducerContract outputContract();
}
