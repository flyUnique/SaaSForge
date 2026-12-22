package io.saasforge.workflow.core.runtime;

import java.util.List;
import java.util.Map;

@FunctionalInterface
interface TestWorkflowPortSelector {
    List<String> evaluate(String nodeKey, Map<String, Object> input, List<String> ports);
}
