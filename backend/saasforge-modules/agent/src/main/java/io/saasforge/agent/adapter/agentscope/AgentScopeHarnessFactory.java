package io.saasforge.agent.adapter.agentscope;

import io.saasforge.agent.adapter.agentscope.context.AgentScopeCompactionMiddleware;
import io.saasforge.agent.adapter.agentscope.skill.ReleasedAgentSkillRepository;
import io.saasforge.agent.adapter.agentscope.skill.AgentSkillMediaMiddleware;

import io.agentscope.core.skill.SkillFilter;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.bus.WorkspaceAsyncToolRegistry;
import io.agentscope.harness.agent.bus.WorkspaceMessageBus;
import io.agentscope.harness.agent.memory.compaction.ToolResultEvictionConfig;
import io.agentscope.harness.agent.middleware.HarnessSkillMiddleware;
import io.agentscope.harness.agent.skill.runtime.ShellPathPolicy;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Configures the SDK without implicit tools, host context, or plaintext execution traces. */
public final class AgentScopeHarnessFactory {

    public HarnessAgent create(AgentScopeHarnessConfiguration configuration) {
        return create(configuration, null);
    }

    public HarnessAgent create(
            AgentScopeHarnessConfiguration configuration, ReleasedAgentSkillRepository skills) {
        return create(configuration, skills, null);
    }

    public HarnessAgent create(
            AgentScopeHarnessConfiguration configuration,
            ReleasedAgentSkillRepository skills,
            io.saasforge.agent.adapter.agentscope.context.AgentScopeContextMiddleware context) {
        return create(configuration, skills, context, List.of());
    }

    public HarnessAgent create(
            AgentScopeHarnessConfiguration configuration,
            ReleasedAgentSkillRepository skills,
            io.saasforge.agent.adapter.agentscope.context.AgentScopeContextMiddleware context,
            List<io.agentscope.core.middleware.MiddlewareBase> additional) {
        Objects.requireNonNull(configuration, "configuration");
        Toolkit toolkit = configuration.toolkit();
        if (skills != null && toolkit.getToolNames().contains("load_skill_through_path")) {
            throw new IllegalArgumentException("AGENT_SDK_TOOL_NAME_COLLISION");
        }
        HarnessSkillMiddleware skillMiddleware =
                skills == null
                        ? null
                        : HarnessSkillMiddleware.frozen(
                                List.of(skills),
                                toolkit,
                                SkillFilter.all(),
                                null,
                                null,
                                ShellPathPolicy.noShell());
        Set<String> allowedTools = Set.copyOf(toolkit.getToolNames());
        var middleware = new java.util.ArrayList<io.agentscope.core.middleware.MiddlewareBase>();
        middleware.add(new io.agentscope.core.middleware.FinalAnswerFilterMiddleware());
        if (skillMiddleware != null) {
            middleware.add(skillMiddleware);
            middleware.add(new AgentSkillMediaMiddleware(skills));
        }
        if (context != null) middleware.add(context);
        middleware.addAll(List.copyOf(additional));
        middleware.add(new AgentScopeCompactionMiddleware(configuration));
        var evictionExclusions = new java.util.HashSet<>(ToolResultEvictionConfig.DEFAULT_EXCLUDED_TOOLS);
        // The SDK text-only eviction placeholder discards media. Skill results are already
        // bounded and reference-only; retain them for governed model admission/compaction.
        if (skills != null) evictionExclusions.add("load_skill_through_path");
        HarnessAgent harness =
                HarnessAgent.builder()
                        .middlewares(middleware)
                        .name(configuration.name())
                        .sysPrompt(configuration.systemPrompt())
                        .model(configuration.model())
                        .toolkit(toolkit)
                        .disableCompaction()
                        .stateStore(configuration.stateStore())
                        .maxIters(configuration.maxIterations())
                        .workspace(configuration.workspace())
                        .abstractFilesystem(configuration.filesystem())
                        .messageBus(
                                new WorkspaceMessageBus(
                                        configuration.filesystem(), "/workspace/.agentscope/bus"))
                        .asyncToolRegistry(
                                new WorkspaceAsyncToolRegistry(
                                        configuration.filesystem(),
                                        "/workspace/.agentscope/async-tools"))
                        .toolResultEviction(
                                ToolResultEvictionConfig.builder()
                                        .excludedToolNames(evictionExclusions)
                                        .evictionPath("/workspace/large_tool_results")
                                        .build())
                        .disableFilesystemTools()
                        .disableShellTool()
                        .disableWebTools()
                        .disableMemoryTools()
                        .disableMemoryHooks()
                        .disableTranscript()
                        .disableWorkspaceContext()
                        .disableAtPathExpansion()
                        .disableSubagents()
                        .disableDynamicSubagents()
                        .disableToolsConfig()
                        .disableDynamicSkills()
                        .disableDefaultWorkspaceSkills()
                        .skillsEnabled(false)
                        .enablePendingToolRecovery(false)
                        .enableAgentTracingLog(false)
                        .enableMetaTool(false)
                        .enableTaskList(false)
                        .enablePlanMode(false)
                        .build();

        // Inspect the full registry, including inactive groups, before exposing the agent.
        Toolkit actualToolkit = harness.getDelegate().getToolkit();
        // Harness always registers this tool when a filesystem-backed message bus is present.
        if (!allowedTools.contains("wait_async_results")) {
            actualToolkit.removeTool("wait_async_results");
        }
        if (!allowedTools.equals(Set.copyOf(actualToolkit.getToolNames()))
                || allowedTools.stream()
                        .anyMatch(name -> actualToolkit.getTool(name) != toolkit.getTool(name))) {
            harness.close();
            throw new IllegalArgumentException("AGENT_SDK_TOOL_NAME_COLLISION");
        }
        return harness;
    }
}
