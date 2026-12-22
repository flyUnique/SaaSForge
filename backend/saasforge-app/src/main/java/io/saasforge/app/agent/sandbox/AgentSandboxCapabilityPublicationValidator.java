package io.saasforge.app.agent.sandbox;

import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.port.metadata.AgentCapabilityPublicationValidator;
import io.saasforge.app.sandbox.execution.SandboxProcessExecutionConfigParser;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.sandbox.application.SandboxRouteResolver;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.core.runtime.SandboxException;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** Joins capability publication to the scoped resource resolution used during execution. */
public final class AgentSandboxCapabilityPublicationValidator implements AgentCapabilityPublicationValidator {
    private final SandboxRouteResolver routes;
    private final SandboxProviderRegistry providers;

    public AgentSandboxCapabilityPublicationValidator(SandboxRouteResolver routes, SandboxProviderRegistry providers) {
        this.routes = Objects.requireNonNull(routes);
        this.providers = Objects.requireNonNull(providers);
    }

    @Override
    public AgentCapabilityExecutionTarget executionTarget() {
        return AgentCapabilityExecutionTarget.SANDBOX;
    }

    @Override
    public void validate(SecurityContext context, AgentCapabilityVersion version) {
        if (!version.scope().appId().equals(context.appId())
                || version.scope().tenantId() != null && !version.scope().tenantId().equals(context.tenantId())) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "AGENT_SANDBOX_SCOPE_INVALID", "Sandbox capability scope is unavailable");
        }
        try {
            var config = SandboxProcessExecutionConfigParser.parseScoped(
                    version.inputSchema().path(AgentSandboxCapabilityExecutor.CONFIG_EXTENSION), "AGENT_SANDBOX_TOOL_REQUEST");
            if (config.waitTimeout().toMillis() > version.timeoutMillis()
                    || config.limits().wallClockTimeout().compareTo(config.waitTimeout()) > 0) {
                throw new IllegalArgumentException("Process and wait timeouts must fit within the capability timeout");
            }
            var route = routes.resolveScoped(new SandboxRuntimeScope(context.tenantId(), context.appId()),
                    config.templateCode(), config.templateVersion(), config.profileCode(), config.profileVersion(),
                    config.providerRouteCode(), config.providerRouteVersion(), config.resourceScopes());
            providers.require(route.providerCode(), route.protocolVersion());
        } catch (IllegalArgumentException | SandboxException invalid) {
            throw new ApplicationException(ErrorType.BAD_REQUEST, "AGENT_SANDBOX_CAPABILITY_UNAVAILABLE",
                    "Sandbox execution configuration or selected resources are unavailable");
        }
    }
}
