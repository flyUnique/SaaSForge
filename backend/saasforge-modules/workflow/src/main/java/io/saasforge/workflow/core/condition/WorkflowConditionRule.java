package io.saasforge.workflow.core.condition;

import java.util.Map;

/** Active author facts only; index remains the original author-array coordinate. */
public record WorkflowConditionRule(
        String ruleKey, String portKey, int priority, int authorIndex,
        WorkflowConditionAuthoringMode authoringMode,
        String providerCode, String providerContractVersion, String dialectVersion,
        String source, Map<String, Object> builderDefinition
) {
}
