package io.saasforge.agent.core.approval;

import java.util.Objects;

public enum AgentApprovalMode {
    NONE(0),
    SINGLE(1),
    DUAL(2);

    private final int rank;

    AgentApprovalMode(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }

    public AgentApprovalMode tightestWith(AgentApprovalMode other) {
        Objects.requireNonNull(other, "other must not be null");
        return rank >= other.rank ? this : other;
    }
}
