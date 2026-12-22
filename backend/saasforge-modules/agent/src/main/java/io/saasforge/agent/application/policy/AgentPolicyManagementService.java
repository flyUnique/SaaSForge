package io.saasforge.agent.application.policy;

import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.query.AgentGovernanceQueries;
import io.saasforge.agent.application.query.AgentGovernanceViews;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.agent.core.policy.AgentPolicyDefinitions;
import io.saasforge.agent.core.policy.AgentPolicyCodes;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public final class AgentPolicyManagementService {

    private static final Set<String> PLATFORM_TENANT_TYPES = Set.of("PLATFORM", "ADMIN");

    private final AgentPolicyRepository policies;
    private final AgentReleaseRepository releases;
    private final AgentCapabilityRepository capabilities;
    private final PlatformHardPolicy platformHardPolicy;
    private final TransactionOperations transactions;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final AgentMetrics metrics;
    private final io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort authority;

    public AgentPolicyManagementService(
            AgentPolicyRepository policies,
            AgentReleaseRepository releases,
            AgentCapabilityRepository capabilities,
            PlatformHardPolicy platformHardPolicy,
            TransactionOperations transactions,
            Supplier<Long> idSupplier,
            Clock clock,
            AgentMetrics metrics,
            io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort authority
    ) {
        this.policies = Objects.requireNonNull(policies, "policies must not be null");
        this.releases = Objects.requireNonNull(releases, "releases must not be null");
        this.capabilities = Objects.requireNonNull(capabilities, "capabilities must not be null");
        this.platformHardPolicy = Objects.requireNonNull(platformHardPolicy, "platformHardPolicy must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.authority = Objects.requireNonNull(authority, "authority must not be null");
    }

    public AgentGovernanceViews.PolicyPage find(
            SecurityContext context,
            AgentGovernanceQueries.Policies query
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        AgentGovernanceQueries.Policies requiredQuery = Objects.requireNonNull(query, "query must not be null");
        Set<AgentPolicyScope> scopeFilters = visibleScopeFilters(requiredContext, requiredQuery.scopeFilters());
        int fetchLimit = Math.min(requiredQuery.limit() + 1, 500);
        List<AgentPolicy> rows = policies.listVisible(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(metadataScopeForList(requiredContext, scopeFilters)),
                scopeFilters,
                requiredQuery.afterPolicyIdExclusive(),
                fetchLimit
        );
        boolean hasNext = rows.size() > requiredQuery.limit();
        List<AgentGovernanceViews.PolicyView> items = rows.stream()
                .limit(requiredQuery.limit())
                .map(AgentPolicyManagementService::view)
                .toList();
        Long nextPolicyId = hasNext && !items.isEmpty() ? items.getLast().policyId() : null;
        return new AgentGovernanceViews.PolicyPage(items, nextPolicyId);
    }

    public AgentGovernanceViews.PolicyView get(
            SecurityContext context,
            AgentGovernanceQueries.PolicyTarget target
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        AgentGovernanceQueries.PolicyTarget requiredTarget = Objects.requireNonNull(target, "target must not be null");
        ensureScopeAllowed(requiredContext, requiredTarget.scope());
        MetadataOwner accessScope = metadataScopeForTarget(requiredContext, requiredTarget.scope());
        AgentPolicy policy = policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope),
                requiredTarget.scope(),
                requiredTarget.scopeRefId(),
                AgentPolicyCodes.RUNTIME
        ).orElseThrow(() -> new AgentMetadataNotFoundException("agent policy not found"));
        return view(policy);
    }

    public AgentGovernanceViews.PolicyView put(
            SecurityContext context,
            AgentGovernanceQueries.PutPolicy command
    ) {
        AgentCallerContexts.requireAuthenticated(context);
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        AgentGovernanceQueries.PutPolicy requiredCommand = Objects.requireNonNull(command, "command must not be null");
        ensureScopeAllowed(requiredContext, requiredCommand.scope());
        AgentPolicyDefinitions.validate(requiredCommand.content(),platformHardPolicy);
        validateReferenceTarget(requiredContext, requiredCommand.scope(), requiredCommand.scopeRefId());
        return transactions.execute(status -> putInTransaction(requiredContext, requiredCommand));
    }

    public AgentGovernanceViews.PolicyView platformPolicy(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        return new AgentGovernanceViews.PolicyView(
                null,
                true,
                null,
                null,
                AgentPolicyCodes.RUNTIME,
                1,
                AgentPolicyStatus.ACTIVE,
                new AgentPolicyContent(
                        platformHardPolicy.executionEnabled(),
                        platformHardPolicy.maxModelTurnsPerRun(),
                        platformHardPolicy.maxToolCallsPerRun(),
                        platformHardPolicy.maxWriteActionsPerRun(),
                        platformHardPolicy.maxWallClockMillisPerRun(),
                        platformHardPolicy.maxInputTokensPerRun(),
                        platformHardPolicy.maxOutputTokensPerRun(),
                        platformHardPolicy.maxOutputBytesPerRun(),
                        platformHardPolicy.minimumRiskLevel(),
                        platformHardPolicy.minimumApprovalMode()
                ),
                null,
                null,
                null,
                null,
                null,
                null,
                0L
        );
    }

    private AgentGovernanceViews.PolicyView putInTransaction(
            SecurityContext context,
            AgentGovernanceQueries.PutPolicy command
    ) {
        MetadataOwner accessScope = metadataScopeForTarget(context, command.scope());
        AgentPolicyTarget target = target(command.scope(), command.scopeRefId());
        policies.lockExactTarget(accessScope, target, AgentPolicyCodes.RUNTIME);
        AgentPolicy active = policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope),
                command.scope(),
                command.scopeRefId(),
                AgentPolicyCodes.RUNTIME
        ).orElse(null);
        var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(
                accessScope.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT, accessScope.appId(), accessScope.tenantId());
        var allowed = authority.requireAllowed(context, owner, "agent:policy:manage");
        if (!allowed.owner().equals(owner) || owner.scope().equals(MetadataScope.APP) && !allowed.superAdministrator()) {
            throw conflict("current policy ownership authorization denied");
        }
        if (AgentPolicyDefinitions.isRelaxation(active == null ? null : active.content(), command.content())) {
            var relaxation = authority.requireAllowed(context, owner, "agent:policy:relax");
            if (!relaxation.owner().equals(owner)) throw conflict("current policy relaxation authorization denied");
        }
        if (command.expectedVersion() == 0L && active != null) {
            throw conflict("active policy already exists");
        }
        if (command.expectedVersion() > 0L) {
            if (active == null || active.versionNo() != command.expectedVersion()) {
                throw conflict("active policy version does not match expectedVersion");
            }
            AgentPolicy retired = active.retire(context.actor().actorId(), clock.instant());
            if (!policies.updateStatusIfVersionMatches(retired, active.versionNo())) {
                throw conflict("active policy version does not match expectedVersion");
            }
        }
        Instant now = clock.instant();
        int policyVersion = Math.addExact(policies.pageExactHistory(accessScope, target, AgentPolicyCodes.RUNTIME, 0, 1)
                .stream().mapToInt(AgentPolicy::policyVersion).max().orElse(0), 1);
        AgentPolicy next = new AgentPolicy(
                idSupplier.get(),
                accessScope,
                target,
                AgentPolicyCodes.RUNTIME,
                policyVersion,
                command.content(),
                AgentPolicyDefinitions.contentHash(command.content()),
                AgentPolicyStatus.ACTIVE,
                context.actor().actorId(),
                now,
                context.actor().actorId(),
                now,
                null,
                null,
                1L
        );
        policies.insert(next);
        metrics.recordPolicyMutation(active == null ? "create" : "replace", "success");
        return view(next);
    }

    private void validateReferenceTarget(
            SecurityContext context,
            AgentPolicyScope scope,
            Long scopeRefId
    ) {
        MetadataOwner accessScope = metadataScopeForTarget(context, scope);
        if (scope == AgentPolicyScope.AGENT_RELEASE) {
            releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), scopeRefId)
                    .orElseThrow(() -> new AgentMetadataNotFoundException("agent release not found: " + scopeRefId));
        }
        if (scope == AgentPolicyScope.CAPABILITY) {
            capabilities.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), scopeRefId)
                    .orElseThrow(() -> new AgentMetadataNotFoundException("agent capability version not found: " + scopeRefId));
        }
    }

    private Set<AgentPolicyScope> visibleScopeFilters(SecurityContext context, Set<AgentPolicyScope> requested) {
        if (requested.contains(AgentPolicyScope.APP) && !isPlatformAdministrator(context)) {
            throw forbidden("APP policy requires platform administrator context");
        }
        Set<AgentPolicyScope> scopes = requested.isEmpty()
                ? EnumSet.allOf(AgentPolicyScope.class)
                : EnumSet.copyOf(requested);
        if (!isPlatformAdministrator(context)) {
            scopes.remove(AgentPolicyScope.APP);
        }
        return scopes;
    }

    private static void ensureScopeAllowed(SecurityContext context, AgentPolicyScope scope) {
        if (scope == AgentPolicyScope.APP && !isPlatformAdministrator(context)) {
            throw forbidden("APP policy requires platform administrator context");
        }
    }

    private static boolean isPlatformAdministrator(SecurityContext context) {
        return context.roleCodes().contains(SecurityRoles.SUPER_ADMIN)
                && PLATFORM_TENANT_TYPES.contains(context.tenantContext().tenantType());
    }

    private static MetadataOwner metadataScopeForList(
            SecurityContext context,
            Set<AgentPolicyScope> scopeFilters
    ) {
        return scopeFilters.size() == 1 && scopeFilters.contains(AgentPolicyScope.APP)
                ? MetadataOwner.app(context.appId())
                : MetadataOwner.tenant(context.appId(), context.tenantId());
    }

    private static MetadataOwner metadataScopeForTarget(SecurityContext context, AgentPolicyScope scope) {
        return scope == AgentPolicyScope.APP
                ? MetadataOwner.app(context.appId())
                : MetadataOwner.tenant(context.appId(), context.tenantId());
    }

    private static AgentPolicyTarget target(AgentPolicyScope scope, Long scopeRefId) {
        return switch (scope) {
            case APP -> AgentPolicyTarget.forApp();
            case TENANT -> AgentPolicyTarget.forTenant();
            case AGENT_RELEASE -> AgentPolicyTarget.forAgentRelease(scopeRefId);
            case CAPABILITY -> AgentPolicyTarget.forCapability(scopeRefId);
        };
    }

    private static AgentGovernanceViews.PolicyView view(AgentPolicy policy) {
        AgentPolicy requiredPolicy = Objects.requireNonNull(policy, "policy must not be null");
        return new AgentGovernanceViews.PolicyView(
                requiredPolicy.id(),
                false,
                requiredPolicy.target().scope(),
                requiredPolicy.target().scopeRefId(),
                requiredPolicy.policyCode(),
                requiredPolicy.policyVersion(),
                requiredPolicy.status(),
                requiredPolicy.content(),
                requiredPolicy.createdBy(),
                requiredPolicy.createdAt(),
                requiredPolicy.activatedBy(),
                requiredPolicy.activatedAt(),
                requiredPolicy.retiredBy(),
                requiredPolicy.retiredAt(),
                requiredPolicy.versionNo()
        );
    }

    private static ApplicationException conflict(String message) {
        return new ApplicationException(ErrorType.CONFLICT, "AGENT_POLICY_CONFLICT", message);
    }

    private static ApplicationException forbidden(String message) {
        return new ApplicationException(ErrorType.FORBIDDEN, "AGENT_POLICY_FORBIDDEN", message);
    }

}
