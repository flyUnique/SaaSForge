package io.saasforge.agent.application.query;

import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public final class AgentRuntimeQueries {

    private AgentRuntimeQueries() {
    }

    public record Runs(
            Set<AgentRunStatus> statuses,
            Instant createdFromInclusive,
            Instant createdToExclusive,
            Long beforeRunIdExclusive,
            int limit
    ) {
        public Runs {
            statuses = AgentContracts.copySortedEnums(statuses, "statuses");
            Objects.requireNonNull(createdFromInclusive, "createdFromInclusive must not be null");
            Objects.requireNonNull(createdToExclusive, "createdToExclusive must not be null");
            if (!createdFromInclusive.isBefore(createdToExclusive)) {
                throw new IllegalArgumentException("created time range must be half-open and positive");
            }
            if (beforeRunIdExclusive != null) {
                beforeRunIdExclusive = AgentContracts.requirePositiveId(beforeRunIdExclusive, "beforeRunIdExclusive");
            }
            if (limit < 1 || limit > 500) {
                throw new IllegalArgumentException("limit must be between 1 and 500");
            }
        }
    }
}
