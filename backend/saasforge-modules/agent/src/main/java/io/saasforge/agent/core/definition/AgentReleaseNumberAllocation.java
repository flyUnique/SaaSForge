package io.saasforge.agent.core.definition;

import io.saasforge.agent.core.support.AgentContracts;

public record AgentReleaseNumberAllocation(int releaseNo, long definitionVersionNo) {

    public AgentReleaseNumberAllocation {
        releaseNo = AgentContracts.requirePositive(releaseNo, "releaseNo");
        definitionVersionNo = AgentContracts.requirePositive(definitionVersionNo, "definitionVersionNo");
    }
}
