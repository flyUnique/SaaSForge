package io.saasforge.workflow.core.graph;

import java.util.Map;

public interface WorkflowCompiledPayloadCodec {

    Map<String, Object> encode(CompiledWorkflowRelease release);

    CompiledWorkflowRelease decodePublished(Map<String, Object> compiledPayload);
}
