package io.saasforge.agent.adapter.persistence.mybatis.governance;

import java.math.BigDecimal;

public class AgentUsageAggregateRowEntity {

    Long definitionId;
    String capabilityCode;
    Integer capabilityVersion;
    String usageCode;
    String budgetUnit;
    BigDecimal totalAmount;
    Long entryCount;
}
