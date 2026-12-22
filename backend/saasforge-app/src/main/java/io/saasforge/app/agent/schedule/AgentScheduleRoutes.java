package io.saasforge.app.agent.schedule;

import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.scope.AgentMetadataLookup;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataOwner;

final class AgentScheduleRoutes {
    private AgentScheduleRoutes() {}

    /** Resolve once, then fence that exact route and its dependencies until the caller commits. */
    static AgentAlias lockActive(AgentAliasRepository aliases, AgentRuntimeScope scope, Long definitionId, String code) {
        var consumer = MetadataOwner.tenant(scope.sourceAppId(), scope.tenantId());
        return aliases.findVisibleByCode(AgentMetadataLookup.forOwner(consumer), definitionId, code)
                .filter(alias -> alias.status() == AgentAliasStatus.ACTIVE)
                .filter(alias -> aliases.lockActiveRoute(consumer, alias))
                .orElseThrow(() -> new ApplicationException(ErrorType.CONFLICT,
                        "AGENT_SCHEDULE_ALIAS_UNAVAILABLE", "AGENT_SCHEDULE_ALIAS_UNAVAILABLE"));
    }
}
