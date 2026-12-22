package io.saasforge.agent.application.query;

import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public final class AgentGovernanceQueries {

    private AgentGovernanceQueries() {
    }

    public record Approvals(long afterApprovalIdExclusive, int limit) {
        public Approvals {
            afterApprovalIdExclusive = AgentContracts.requireNonNegative(
                    afterApprovalIdExclusive,
                    "afterApprovalIdExclusive"
            );
            limit = requirePageLimit(limit);
        }
    }

    public record Usage(
            Instant occurredFromInclusive,
            Instant occurredToExclusive,
            Long definitionId,
            String capabilityCode,
            Integer capabilityVersion,
            int limit
    ) {
        public Usage {
            Objects.requireNonNull(occurredFromInclusive, "occurredFromInclusive must not be null");
            Objects.requireNonNull(occurredToExclusive, "occurredToExclusive must not be null");
            if (!occurredFromInclusive.isBefore(occurredToExclusive)) {
                throw new IllegalArgumentException("occurred time range must be half-open and positive");
            }
            if (definitionId != null) {
                definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
            }
            if (capabilityCode != null && capabilityCode.isBlank()) {
                throw new IllegalArgumentException("capabilityCode must not be blank");
            }
            if (capabilityVersion != null) {
                capabilityVersion = AgentContracts.requirePositive(capabilityVersion, "capabilityVersion");
            }
            if ((capabilityCode == null) != (capabilityVersion == null)) {
                throw new IllegalArgumentException("capabilityCode and capabilityVersion must be provided together");
            }
            limit = requireLimit(limit);
        }

        public AgentCapabilityRef capabilityRef() {
            return capabilityCode == null ? null : AgentCapabilityRef.of(capabilityCode, capabilityVersion);
        }
    }

    public record Policies(Set<AgentPolicyScope> scopeFilters, long afterPolicyIdExclusive, int limit) {
        public Policies {
            scopeFilters = scopeFilters == null ? Set.of() : Set.copyOf(scopeFilters);
            afterPolicyIdExclusive = AgentContracts.requireNonNegative(
                    afterPolicyIdExclusive,
                    "afterPolicyIdExclusive"
            );
            limit = requirePageLimit(limit);
        }
    }

    public record PolicyTarget(AgentPolicyScope scope, Long scopeRefId) {
        public PolicyTarget {
            Objects.requireNonNull(scope, "scope must not be null");
            if (scope == AgentPolicyScope.APP || scope == AgentPolicyScope.TENANT) {
                if (scopeRefId != null) {
                    throw new IllegalArgumentException("scopeRefId must be null for " + scope);
                }
            } else {
                scopeRefId = AgentContracts.requirePositiveId(scopeRefId, "scopeRefId");
            }
        }
    }

    public record PutPolicy(
            AgentPolicyScope scope,
            Long scopeRefId,
            AgentPolicyContent content,
            long expectedVersion
    ) {
        public PutPolicy {
            Objects.requireNonNull(scope, "scope must not be null");
            if (scope == AgentPolicyScope.APP || scope == AgentPolicyScope.TENANT) {
                if (scopeRefId != null) {
                    throw new IllegalArgumentException("scopeRefId must be null for " + scope);
                }
            } else {
                scopeRefId = AgentContracts.requirePositiveId(scopeRefId, "scopeRefId");
            }
            Objects.requireNonNull(content, "content must not be null");
            expectedVersion = AgentContracts.requireNonNegative(expectedVersion, "expectedVersion");
        }
    }

    public record DecideApproval(
            Long approvalId,
            AgentApprovalDecisionValue decision,
            String decisionEventId,
            String safeReason
    ) {
        public DecideApproval {
            approvalId = AgentContracts.requirePositiveId(approvalId, "approvalId");
            Objects.requireNonNull(decision, "decision must not be null");
            decisionEventId = AgentContracts.requireNonBlank(decisionEventId, "decisionEventId");
            safeReason = AgentContracts.requireNonBlank(safeReason, "safeReason");
        }
    }

    private static int requireLimit(int limit) {
        if (limit < 1 || limit > 500) {
            throw new IllegalArgumentException("limit must be between 1 and 500");
        }
        return limit;
    }

    private static int requirePageLimit(int limit) {
        if (limit < 1 || limit > 499) {
            throw new IllegalArgumentException("limit must be between 1 and 499");
        }
        return limit;
    }
}
