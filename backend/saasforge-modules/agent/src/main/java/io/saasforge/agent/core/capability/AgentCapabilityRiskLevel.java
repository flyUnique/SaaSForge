package io.saasforge.agent.core.capability;

import java.util.Objects;

public enum AgentCapabilityRiskLevel {
    READ_ONLY(0),
    REVERSIBLE_WRITE(1),
    BUSINESS_MUTATION(2),
    IRREVERSIBLE_HIGH_RISK(3);

    private final int rank;

    AgentCapabilityRiskLevel(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }

    public AgentCapabilityRiskLevel tightestWith(AgentCapabilityRiskLevel other) {
        Objects.requireNonNull(other, "other must not be null");
        return rank >= other.rank ? this : other;
    }
}
