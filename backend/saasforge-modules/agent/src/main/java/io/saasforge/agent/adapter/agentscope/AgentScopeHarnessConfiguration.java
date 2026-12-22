package io.saasforge.agent.adapter.agentscope;

import io.saasforge.agent.core.support.AgentContracts;
import io.agentscope.core.model.Model;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.filesystem.AbstractFilesystem;
import java.nio.file.Path;
import java.util.Objects;

/** SDK-only assembly inputs; the runtime adapter supplies trusted, scoped dependencies. */
public record AgentScopeHarnessConfiguration(
        String name,
        String systemPrompt,
        Model model,
        Toolkit toolkit,
        AgentStateStore stateStore,
        AbstractFilesystem filesystem,
        Path workspace,
        int maxIterations,
        int compactionTriggerMessages,
        int compactionKeepMessages) {
    public AgentScopeHarnessConfiguration(
            String name,
            String systemPrompt,
            Model model,
            Toolkit toolkit,
            AgentStateStore stateStore,
            AbstractFilesystem filesystem,
            Path workspace,
            int maxIterations) {
        this(
                name,
                systemPrompt,
                model,
                toolkit,
                stateStore,
                filesystem,
                workspace,
                maxIterations,
                50,
                20);
    }

    public AgentScopeHarnessConfiguration {
        name = AgentContracts.requireNonBlank(name, "name");
        systemPrompt = AgentContracts.requireNonBlank(systemPrompt, "systemPrompt");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(toolkit, "toolkit");
        Objects.requireNonNull(stateStore, "stateStore");
        Objects.requireNonNull(filesystem, "filesystem");
        Objects.requireNonNull(workspace, "workspace");
        maxIterations = AgentContracts.requirePositive(maxIterations, "maxIterations");
        if (compactionTriggerMessages < 2
                || compactionKeepMessages < 1
                || compactionKeepMessages >= compactionTriggerMessages)
            throw new IllegalArgumentException("invalid compaction thresholds");
    }
}
