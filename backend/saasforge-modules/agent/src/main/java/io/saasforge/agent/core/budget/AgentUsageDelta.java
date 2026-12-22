package io.saasforge.agent.core.budget;

import io.saasforge.agent.core.support.AgentContracts;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

public record AgentUsageDelta(Map<AgentBudgetUnit, BigDecimal> amounts) {

    public AgentUsageDelta {
        Objects.requireNonNull(amounts, "amounts must not be null");
        EnumMap<AgentBudgetUnit, BigDecimal> normalized = new EnumMap<>(AgentBudgetUnit.class);
        amounts.forEach((unit, amount) -> {
            Objects.requireNonNull(unit, "amounts unit must not be null");
            BigDecimal nonNegative = AgentContracts.requireNonNegative(amount, "amount");
            if (nonNegative.signum() > 0) {
                normalized.put(unit, nonNegative);
            }
        });
        amounts = Map.copyOf(normalized);
    }

    public static AgentUsageDelta empty() {
        return new AgentUsageDelta(Map.of());
    }

    public static AgentUsageDelta of(AgentBudgetUnit unit, BigDecimal amount) {
        return new AgentUsageDelta(Map.of(
                Objects.requireNonNull(unit, "unit must not be null"),
                AgentContracts.requireNonNegative(amount, "amount")
        ));
    }
}
