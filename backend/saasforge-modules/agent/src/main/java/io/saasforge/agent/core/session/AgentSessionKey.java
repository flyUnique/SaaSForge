package io.saasforge.agent.core.session;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.security.PrincipalType;

import java.util.Objects;

public record AgentSessionKey(
        AgentRuntimeScope scope,
        PrincipalType principalType,
        Long principalId,
        Long threadId,
        Long agentReleaseId) {

    public AgentSessionKey {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(principalType, "principalType");
        if (principalType == PrincipalType.ANONYMOUS) {
            throw new IllegalArgumentException("anonymous Agent sessions are not supported");
        }
        principalId = AgentContracts.requirePositiveId(principalId, "principalId");
        threadId = AgentContracts.requirePositiveId(threadId, "threadId");
        agentReleaseId = AgentContracts.requirePositiveId(agentReleaseId, "agentReleaseId");
    }

    public static AgentSessionKey forThread(AgentThread thread) {
        return new AgentSessionKey(thread.scope(), thread.creatorPrincipalType(), thread.creatorPrincipalId(),
                thread.id(), thread.agentReleaseId());
    }

    public String userKey() {
        return scope.sourceAppId()
                + ":"
                + scope.tenantId()
                + ":"
                + principalType.name()
                + ":"
                + principalId;
    }

    public String sessionKey() {
        return threadId + ":" + agentReleaseId;
    }
}
