package io.saasforge.app.workflow.designer;

import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.workflow.core.graph.WorkflowNodeDataContractRequest;
import io.saasforge.workflow.core.graph.WorkflowNodeOutputContract;
import io.saasforge.workflow.port.graph.WorkflowNodeOutputContractProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
final class WorkflowToolOutputContractProvider implements WorkflowNodeOutputContractProvider {
    private final ObjectProvider<AgentCapabilityRepository> capabilities;

    WorkflowToolOutputContractProvider(ObjectProvider<AgentCapabilityRepository> capabilities) {
        this.capabilities = capabilities;
    }

    @Override
    public Optional<WorkflowNodeOutputContract> resolve(WorkflowNodeDataContractRequest request) {
        return WorkflowDesignerToolContracts.findVersion(capabilities.getIfAvailable(), request.appId(), request.tenantId(), request.node())
                .map(version -> WorkflowDesignerToolContracts.project(request, version));
    }
}
