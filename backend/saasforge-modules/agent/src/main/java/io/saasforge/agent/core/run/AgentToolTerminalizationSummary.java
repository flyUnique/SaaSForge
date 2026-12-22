package io.saasforge.agent.core.run;

import java.util.List;

public record AgentToolTerminalizationSummary(int cancelledCount, List<Long> unknownToolCallIds) {

    public AgentToolTerminalizationSummary {
        if (cancelledCount < 0) {
            throw new IllegalArgumentException("cancelledCount must not be negative");
        }
        unknownToolCallIds = List.copyOf(unknownToolCallIds);
    }

    public int unknownCount() {
        return unknownToolCallIds.size();
    }
}
