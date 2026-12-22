package io.saasforge.workflow.core.condition;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public sealed interface CompiledWorkflowCondition {
    record Native(WorkflowConditionMode mode, String defaultPort, List<CompiledWorkflowConditionRule> rules)
            implements CompiledWorkflowCondition {
        public Native {
            Objects.requireNonNull(mode, "mode");
            if (defaultPort != null) { WorkflowConditionValues.key(defaultPort); }
            rules = List.copyOf(rules);
            if (rules.size() > 64) { throw new IllegalArgumentException("Too many condition rules"); }
            Set<String> keys = new HashSet<>();
            Set<String> ports = new HashSet<>();
            Integer previous = null;
            for (CompiledWorkflowConditionRule rule : rules) {
                if (!keys.add(rule.ruleKey()) || previous != null && rule.priority() <= previous) {
                    throw new IllegalArgumentException("Condition rules must have unique keys and ascending unique priorities");
                }
                previous = rule.priority();
                ports.add(rule.portKey());
            }
            if (mode == WorkflowConditionMode.INCLUSIVE && ports.size() > 16) {
                throw new IllegalArgumentException("Too many inclusive condition ports");
            }
        }
    }
}
