package io.saasforge.app.agent.workflow;

import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.port.runtime.CapabilityExecutionAuthority;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionContext;

public record WorkflowMcpExecutionProof(Long sourceAppId, WorkflowNodeExecutionContext node,
        AgentRunIdentitySnapshot identity) implements CapabilityExecutionAuthority { }
