package io.saasforge.agent.core.skill;

/** Validate all native metadata before publication and again before use. */
public final class AgentSkillRuntimePolicy {
    private AgentSkillRuntimePolicy() {}

    public static void requireSupported(AgentSkillContent content) {
        AgentSkillExternalReference.parse(content.resourceRefs());
        AgentSkillApplicability.validate(content.applicability());
    }
}
