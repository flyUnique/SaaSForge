package io.saasforge.agent.core.skill;

import io.saasforge.agent.core.support.AgentContracts;

public record AgentSkillRef(String skillCode, int releaseNo) {

    public AgentSkillRef {
        skillCode = AgentContracts.requireNonBlank(skillCode, "skillCode");
        releaseNo = AgentContracts.requirePositive(releaseNo, "releaseNo");
    }
}
