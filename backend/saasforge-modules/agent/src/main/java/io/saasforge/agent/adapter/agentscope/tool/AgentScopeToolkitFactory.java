package io.saasforge.agent.adapter.agentscope.tool;

import io.saasforge.agent.application.runtime.AgentNativeToolService;
import io.saasforge.agent.core.session.AgentScopeInvocation;

import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.ToolkitConfig;

import java.util.Objects;

public final class AgentScopeToolkitFactory {
    private final AgentNativeToolService tools;
    private java.util.function.Supplier<io.saasforge.agent.port.context.AgentSessionSourcePolicy>
            sources;
    private java.util.function.Supplier<
                    io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver>
            security;

    public AgentScopeToolkitFactory(AgentNativeToolService tools) {
        this.tools = Objects.requireNonNull(tools);
    }

    public AgentScopeToolkitFactory(
            AgentNativeToolService tools,
            java.util.function.Supplier<io.saasforge.agent.port.context.AgentSessionSourcePolicy>
                    sources,
            java.util.function.Supplier<
                            io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver>
                    security) {
        this(tools);
        this.sources = Objects.requireNonNull(sources);
        this.security = Objects.requireNonNull(security);
    }

    public Toolkit create(AgentScopeInvocation invocation) {
        Toolkit toolkit =
                new Toolkit(
                        ToolkitConfig.builder()
                                .parallel(false)
                                .executionConfig(ExecutionConfig.builder().maxAttempts(1).build())
                                .build());
        var capabilities = tools.boundCapabilities(invocation);
        Runnable guard = () -> {};
        if (sources != null) {
            var policy = sources.get();
            policy.register(
                    invocation,
                    capabilities.stream()
                            .map(
                                    capability ->
                                            new io.saasforge.agent.core.context
                                                    .AgentSourceReference(
                                                    "CAPABILITY",
                                                    capability.id(),
                                                    io.saasforge.agent.application.runtime
                                                            .AgentMetadataSourceValidator
                                                            .capabilityVersion(capability),
                                                    invocation
                                                            .run()
                                                            .createdAt()
                                                            .plus(java.time.Duration.ofDays(1))))
                            .toList());
            guard =
                    new io.saasforge.agent.adapter.agentscope.context.AgentScopeSourceGuard(
                            invocation, policy, security.get());
        }
        for (var capability : capabilities) {
            toolkit.registerAgentTool(
                    new AgentScopeCapabilityTool(invocation, capability, tools)
                            .withSourceGuard(guard));
        }
        return toolkit;
    }
}
