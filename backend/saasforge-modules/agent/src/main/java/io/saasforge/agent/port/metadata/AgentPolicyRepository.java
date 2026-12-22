package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.metadata.MetadataOwner;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface AgentPolicyRepository {

    List<AgentPolicy> pageExactHistory(MetadataOwner owner, AgentPolicyTarget target, String policyCode, int offset, int limit);

    long countExactHistory(MetadataOwner owner, AgentPolicyTarget target, String policyCode);

    Optional<AgentPolicy> findExactHistory(MetadataOwner owner, AgentPolicyTarget target, String policyCode, Long id);

    void lockExactTarget(MetadataOwner owner, AgentPolicyTarget target, String policyCode);

    void insert(AgentPolicy policy);

    Optional<AgentPolicy> findVisibleById(AgentMetadataLookup scope, Long id);

    Optional<AgentPolicy> findVisibleActiveByTarget(
            AgentMetadataLookup accessScope,
            AgentPolicyScope policyScope,
            Long scopeRefId,
            String policyCode);

    List<AgentPolicy> listVisible(
            AgentMetadataLookup accessScope,
            Set<AgentPolicyScope> scopeFilters,
            long afterIdExclusive,
            int limit);

    boolean updateStatusIfVersionMatches(AgentPolicy next, long expectedVersionNo);
}
