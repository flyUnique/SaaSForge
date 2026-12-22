package io.saasforge.agent.core.skill;

/** A trusted entry point chooses the action. There is no client-controlled force flag. */
public enum AgentSkillAction {
    ABANDON("manage"),
    RETIRE("publish"),
    SECURITY_RETIRE("security-retire"),
    DELETE_EMPTY("delete");

    private final String actionCode;

    AgentSkillAction(String actionCode) {
        this.actionCode = actionCode;
    }

    public String actionCode() {
        return actionCode;
    }

    public String permission() {
        return "agent:skill:" + actionCode;
    }
}
