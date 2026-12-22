package io.saasforge.agent.core.skill;

import io.saasforge.agent.core.support.AgentContracts;

public record AgentSkillReleaseNumberAllocation(int releaseNo, long definitionVersionNo) {

    public AgentSkillReleaseNumberAllocation {
        releaseNo = AgentContracts.requirePositive(releaseNo, "releaseNo");
        definitionVersionNo = AgentContracts.requireNonNegative(definitionVersionNo, "definitionVersionNo");
    }
}
