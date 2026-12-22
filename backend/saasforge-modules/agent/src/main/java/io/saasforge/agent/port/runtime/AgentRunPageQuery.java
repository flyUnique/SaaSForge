package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public record AgentRunPageQuery(
        PrincipalType creatorType,
        Long creatorId,
        Set<AgentRunStatus> statuses,
        Instant createdFromInclusive,
        Instant createdToExclusive,
        Long beforeRunIdExclusive,
        int fetchLimit
) {
    public AgentRunPageQuery {
        Objects.requireNonNull(creatorType, "creatorType must not be null");
        creatorId = AgentContracts.requirePositiveId(creatorId, "creatorId");
        statuses = AgentContracts.copySortedEnums(statuses, "statuses");
        Objects.requireNonNull(createdFromInclusive, "createdFromInclusive must not be null");
        Objects.requireNonNull(createdToExclusive, "createdToExclusive must not be null");
        if (!createdFromInclusive.isBefore(createdToExclusive)) {
            throw new IllegalArgumentException("created time range must be half-open and positive");
        }
        if (beforeRunIdExclusive != null) {
            beforeRunIdExclusive = AgentContracts.requirePositiveId(beforeRunIdExclusive, "beforeRunIdExclusive");
        }
        fetchLimit = AgentContracts.capCursorFetchLimit(fetchLimit);
    }
}
