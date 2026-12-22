package io.saasforge.agent.application.policy;

import io.saasforge.agent.core.scope.AgentMetadataLookup;

import io.saasforge.agent.application.query.AgentGovernanceQueries;
import io.saasforge.agent.application.query.AgentGovernanceViews;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.agent.core.policy.AgentPolicyCodes;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class AgentPolicyManagementServiceTest {

    private static final MetadataOwner TENANT_SCOPE = MetadataOwner.tenant(22L, 11L);
    private static final MetadataOwner APP_SCOPE = MetadataOwner.app(22L);
    private static final Instant NOW = Instant.parse("2026-08-27T14:00:00Z");
    private static final String HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Test
    void firstTenantPolicyCreateUsesVersionOneForEditableActiveRowAndServerRuntimePolicyCode() {
        InMemoryPolicyRepository policies = new InMemoryPolicyRepository();
        AgentPolicyManagementService service = service(policies, 9001L);

        AgentGovernanceViews.PolicyView view = service.put(tenantAdminContext(), new AgentGovernanceQueries.PutPolicy(
                AgentPolicyScope.TENANT,
                null,
                restrictiveContent(),
                0L
        ));

        assertThat(view.policyId()).isEqualTo(9001L);
        assertThat(view.policyCode()).isEqualTo(AgentPolicyCodes.RUNTIME);
        assertThat(view.targetScope()).isEqualTo(AgentPolicyScope.TENANT);
        assertThat(view.policyVersion()).isEqualTo(1);
        assertThat(view.versionNo()).isEqualTo(1);
        assertThat(view.status()).isEqualTo(AgentPolicyStatus.ACTIVE);
        assertThat(policies.inserted).hasSize(1);
        assertThat(policies.inserted.getFirst().scope()).isEqualTo(TENANT_SCOPE);
        assertThat(policies.inserted.getFirst().policyCode()).isEqualTo(AgentPolicyCodes.RUNTIME);
        assertThat(policies.inserted.getFirst().versionNo()).isEqualTo(1);
        assertThat(policies.inserted.getFirst().createdBy()).isEqualTo(501L);
    }

    @Test
    void policyCreatedByAbsentSentinelCanBeReplacedWithReturnedVersion() {
        InMemoryPolicyRepository policies = new InMemoryPolicyRepository();
        AgentPolicyManagementService service = service(policies, 9001L, 9002L);

        AgentGovernanceViews.PolicyView created = service.put(tenantAdminContext(), new AgentGovernanceQueries.PutPolicy(
                AgentPolicyScope.TENANT,
                null,
                restrictiveContent(),
                0L
        ));

        AgentGovernanceViews.PolicyView replaced = service.put(tenantAdminContext(), new AgentGovernanceQueries.PutPolicy(
                AgentPolicyScope.TENANT,
                null,
                restrictiveContent(),
                created.versionNo()
        ));

        assertThat(created.versionNo()).isEqualTo(1);
        assertThat(policies.retired).hasSize(1);
        assertThat(policies.retired.getFirst().versionNo()).isEqualTo(2);
        assertThat(replaced.policyId()).isEqualTo(9002L);
        assertThat(replaced.policyVersion()).isEqualTo(2);
        assertThat(replaced.versionNo()).isEqualTo(1);
    }

    @Test
    void putRecordsPolicyMetricOnlyAfterPolicyInsertSucceeds() {
        InMemoryPolicyRepository policies = new InMemoryPolicyRepository();

        RecordingMetrics metrics = new RecordingMetrics();
        AgentPolicyManagementService service = service(policies, metrics, 9001L);

        AgentGovernanceViews.PolicyView view = service.put(tenantAdminContext(), new AgentGovernanceQueries.PutPolicy(
                AgentPolicyScope.TENANT,
                null,
                restrictiveContent(),
                0L
        ));

        assertThat(view.policyId()).isEqualTo(9001L);

        assertThat(metrics.policyMutations).containsExactly(new PolicyMetric("create", "success"));
    }

    @Test
    void replacingActivePolicyRetiresExistingVersionByCasThenInsertsNextActiveVersion() {
        InMemoryPolicyRepository policies = new InMemoryPolicyRepository();
        policies.active = activePolicy(8001L, TENANT_SCOPE, AgentPolicyTarget.forTenant(), 1, 5L);
        AgentPolicyManagementService service = service(policies, 9002L);

        AgentGovernanceViews.PolicyView view = service.put(tenantAdminContext(), new AgentGovernanceQueries.PutPolicy(
                AgentPolicyScope.TENANT,
                null,
                restrictiveContent(),
                5L
        ));

        assertThat(policies.retired).hasSize(1);
        assertThat(policies.retired.getFirst().id()).isEqualTo(8001L);
        assertThat(policies.retired.getFirst().status()).isEqualTo(AgentPolicyStatus.RETIRED);
        assertThat(policies.inserted).hasSize(1);
        assertThat(policies.inserted.getFirst().policyVersion()).isEqualTo(2);
        assertThat(view.policyId()).isEqualTo(9002L);
        assertThat(view.policyVersion()).isEqualTo(2);
    }

    @Test
    void rejectsAbsentOrMismatchedCasAndPoliciesLooserThanPlatformHardPolicy() {
        AgentPolicyManagementService service = service(new InMemoryPolicyRepository(), 9001L);

        assertThatThrownBy(() -> service.put(tenantAdminContext(), new AgentGovernanceQueries.PutPolicy(
                AgentPolicyScope.TENANT,
                null,
                restrictiveContent(),
                7L
        )))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_POLICY_CONFLICT");

        assertThatThrownBy(() -> service.put(tenantAdminContext(), new AgentGovernanceQueries.PutPolicy(
                AgentPolicyScope.TENANT,
                null,
                looserThanPlatformContent(),
                0L
        )))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_POLICY_LIMIT_VIOLATION");
    }

    @Test
    void appPolicyMutationRequiresPlatformAdministratorContext() {
        AgentPolicyManagementService service = service(new InMemoryPolicyRepository(), 9001L);

        assertThatThrownBy(() -> service.put(tenantAdminContext(), new AgentGovernanceQueries.PutPolicy(
                AgentPolicyScope.APP,
                null,
                restrictiveContent(),
                0L
        )))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_POLICY_FORBIDDEN");

        AgentGovernanceViews.PolicyView view = service.put(platformAdminContext(), new AgentGovernanceQueries.PutPolicy(
                AgentPolicyScope.APP,
                null,
                restrictiveContent(),
                0L
        ));

        assertThat(view.targetScope()).isEqualTo(AgentPolicyScope.APP);
    }

    @Test
    void platformHardPolicyIsReadOnlyProjectionNotRepositoryState() {
        AgentPolicyManagementService service = service(new InMemoryPolicyRepository(), 9001L);

        AgentGovernanceViews.PolicyView view = service.platformPolicy(platformAdminContext());

        assertThat(view.policyId()).isNull();
        assertThat(view.targetScope()).isNull();
        assertThat(view.policyCode()).isEqualTo(AgentPolicyCodes.RUNTIME);
        assertThat(view.content().maxToolCalls()).isEqualTo(10);
        assertThat(view.platform()).isTrue();
    }

    private static AgentPolicyManagementService service(InMemoryPolicyRepository policies, Long... ids) {
        return service(policies, AgentMetrics.noop(), ids);
    }

    private static AgentPolicyManagementService service(
            InMemoryPolicyRepository policies,
            AgentMetrics metrics,
            Long... ids
    ) {
        Queue<Long> queue = new ArrayDeque<>(List.of(ids));
        return new AgentPolicyManagementService(
                policies,
                mock(AgentReleaseRepository.class),
                mock(AgentCapabilityRepository.class),
                hardPolicy(),
                transactions(),
                () -> Optional.ofNullable(queue.poll()).orElse(9999L),
                java.time.Clock.fixed(NOW, java.time.ZoneOffset.UTC),
                metrics,
                authority()
        );
    }

    private static io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort authority() {
        var authority = mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class);
        org.mockito.Mockito.when(authority.requireAllowed(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString())).thenAnswer(call -> new io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.Authorization(
                        call.getArgument(1), ((io.saasforge.metadata.installation.NativeMetadataOwner) call.getArgument(1)).tenantId() == null ? null : "tenant", true));
        return authority;
    }

    private static TransactionOperations transactions() {
        return new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
    }

    private static PlatformHardPolicy hardPolicy() {
        return new PlatformHardPolicy(
                true,
                8,
                10,
                3,
                Duration.ofMinutes(10).toMillis(),
                128_000L,
                16_000L,
                1_048_576L,
                new AgentRetentionPolicy(Duration.ofDays(30), Duration.ofDays(30), Duration.ofDays(30), Duration.ofDays(30)),
                new AgentTimingPolicy(Duration.ofMinutes(15)),
                AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                AgentApprovalMode.SINGLE
        );
    }

    private static AgentPolicyContent restrictiveContent() {
        return new AgentPolicyContent(
                true,
                6,
                8,
                2,
                Duration.ofMinutes(5).toMillis(),
                64_000L,
                8_000L,
                524_288L,
                AgentCapabilityRiskLevel.BUSINESS_MUTATION,
                AgentApprovalMode.DUAL
        );
    }

    private static AgentPolicyContent looserThanPlatformContent() {
        return new AgentPolicyContent(
                true,
                9,
                11,
                4,
                Duration.ofMinutes(15).toMillis(),
                256_000L,
                32_000L,
                2_097_152L,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        );
    }

    private static AgentPolicy activePolicy(
            Long id,
            MetadataOwner scope,
            AgentPolicyTarget target,
            int policyVersion,
            long versionNo
    ) {
        return new AgentPolicy(
                id,
                scope,
                target,
                AgentPolicyCodes.RUNTIME,
                policyVersion,
                restrictiveContent(),
                HASH,
                AgentPolicyStatus.ACTIVE,
                501L,
                NOW.minusSeconds(120),
                501L,
                NOW.minusSeconds(120),
                null,
                null,
                versionNo
        );
    }

    private static SecurityContext tenantAdminContext() {
        return securityContext(new TenantContext(11L, "tenant-a", "COMPANY", "Tenant A", 1L));
    }

    private static SecurityContext platformAdminContext() {
        return securityContext(new TenantContext(1L, "platform", "PLATFORM", "Platform", 1L));
    }

    private static SecurityContext securityContext(TenantContext tenant) {
        return new SecurityContext(
                tenant,
                new AppContext(22L, "platform", "Platform Console", 1L),
                Set.of(tenant.tenantId()),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of("agent:policy:manage"),
                List.of(new SecurityDataScope("agent:policy", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-policy",
                AuthenticationMethod.BEARER,
                9001L
        );
    }

    private record PolicyMetric(String action, String outcome) {
    }

    private static final class RecordingMetrics implements AgentMetrics {

        private final List<PolicyMetric> policyMutations = new ArrayList<>();

        @Override
        public void recordRunTransition(String status, String outcome) {
        }

        @Override
        public void recordModelTurn(
                String providerCode,
                String outcome,
                long promptTokens,
                long completionTokens,
                Duration duration
        ) {
        }

        @Override
        public void recordToolCall(String capabilityCode, String outcome, Duration duration) {
        }

        @Override
        public void recordApproval(String action, String outcome) {
        }

        @Override
        public void recordPolicyMutation(String action, String outcome) {
            policyMutations.add(new PolicyMetric(action, outcome));
        }
    }

    private static final class InMemoryPolicyRepository implements AgentPolicyRepository {
        @Override public void lockExactTarget(MetadataOwner owner, io.saasforge.agent.core.policy.AgentPolicyTarget target, String code) { }

        @Override
        public List<AgentPolicy> pageExactHistory(MetadataOwner owner, io.saasforge.agent.core.policy.AgentPolicyTarget target,
                String code, int offset, int limit) {
            return listVisible(AgentMetadataLookup.forOwner(owner), Set.of(target.scope()), 0, Integer.MAX_VALUE).stream()
                    .filter(row -> row.scope().equals(owner) && row.target().equals(target) && row.policyCode().equals(code))
                    .sorted(java.util.Comparator.comparingInt(AgentPolicy::policyVersion).reversed()).skip(offset).limit(limit).toList();
        }
        @Override
        public long countExactHistory(MetadataOwner owner, io.saasforge.agent.core.policy.AgentPolicyTarget target, String code) {
            return pageExactHistory(owner, target, code, 0, Integer.MAX_VALUE).size();
        }
        @Override
        public Optional<AgentPolicy> findExactHistory(MetadataOwner owner, io.saasforge.agent.core.policy.AgentPolicyTarget target,
                String code, Long id) {
            return pageExactHistory(owner, target, code, 0, Integer.MAX_VALUE).stream().filter(row -> row.id().equals(id)).findFirst();
        }

        private AgentPolicy active;
        private final List<AgentPolicy> inserted = new ArrayList<>();
        private final List<AgentPolicy> retired = new ArrayList<>();

        @Override
        public void insert(AgentPolicy policy) {
            inserted.add(policy);
            active = policy;
        }

        @Override
        public Optional<AgentPolicy> findVisibleById(AgentMetadataLookup scope, Long id) {
            return Optional.ofNullable(active)
                    .filter(policy -> AgentMetadataLookup.forOwner(policy.scope()).equals(scope))
                    .filter(policy -> policy.id().equals(id));
        }

        @Override
        public Optional<AgentPolicy> findVisibleActiveByTarget(
                AgentMetadataLookup accessScope,
                AgentPolicyScope policyScope,
                Long scopeRefId,
                String policyCode
        ) {
            return Optional.ofNullable(active)
                    .filter(policy -> AgentMetadataLookup.forOwner(policy.scope()).equals(accessScope))
                    .filter(policy -> policy.target().scope() == policyScope)
                    .filter(policy -> java.util.Objects.equals(policy.target().scopeRefId(), scopeRefId))
                    .filter(policy -> policy.policyCode().equals(policyCode))
                    .filter(policy -> policy.status() == AgentPolicyStatus.ACTIVE);
        }

        @Override
        public List<AgentPolicy> listVisible(
                AgentMetadataLookup accessScope,
                Set<AgentPolicyScope> scopeFilters,
                long afterIdExclusive,
                int limit
        ) {
            return Optional.ofNullable(active)
                    .filter(policy -> AgentMetadataLookup.forOwner(policy.scope()).equals(accessScope))
                    .filter(policy -> policy.id() > afterIdExclusive)
                    .filter(policy -> scopeFilters == null || scopeFilters.isEmpty()
                            || scopeFilters.contains(policy.target().scope()))
                    .stream()
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean updateStatusIfVersionMatches(AgentPolicy next, long expectedVersionNo) {
            if (active == null || !active.id().equals(next.id()) || active.versionNo() != expectedVersionNo) {
                return false;
            }
            active = next;
            retired.add(next);
            return true;
        }
    }
}
