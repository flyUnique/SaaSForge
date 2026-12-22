package io.saasforge.agent.application.query;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.governance.AgentUsageAggregateQuery;
import io.saasforge.agent.port.governance.AgentUsageAggregateRow;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public final class AgentUsageQueryService {

    private final AgentBudgetRepository budgets;

    public AgentUsageQueryService(AgentBudgetRepository budgets) {
        this.budgets = Objects.requireNonNull(budgets, "budgets must not be null");
    }

    public AgentGovernanceViews.UsageSummary summarize(
            SecurityContext context,
            AgentGovernanceQueries.Usage query
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        AgentGovernanceQueries.Usage requiredQuery = Objects.requireNonNull(query, "query must not be null");
        return new AgentGovernanceViews.UsageSummary(budgets.summarizeUsage(
                        new AgentRuntimeScope(requiredContext.tenantId(), requiredContext.appId()),
                        new AgentUsageAggregateQuery(
                                requiredQuery.occurredFromInclusive(),
                                requiredQuery.occurredToExclusive(),
                                requiredQuery.definitionId(),
                                requiredQuery.capabilityRef(),
                                requiredQuery.limit()
                        )
                )
                .stream()
                .map(AgentUsageQueryService::row)
                .toList());
    }

    private static AgentGovernanceViews.UsageRow row(AgentUsageAggregateRow row) {
        AgentUsageAggregateRow requiredRow = Objects.requireNonNull(row, "row must not be null");
        return new AgentGovernanceViews.UsageRow(
                requiredRow.definitionId(),
                requiredRow.capabilityRef(),
                requiredRow.usageCode(),
                requiredRow.budgetUnit(),
                requiredRow.totalAmount(),
                requiredRow.entryCount()
        );
    }
}
