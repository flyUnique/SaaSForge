package io.saasforge.agent.application.event;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.query.AgentRuntimeViews;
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
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunEvent;
import io.saasforge.agent.core.run.AgentRunEventTypes;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentMessageSequenceAllocation;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.runtime.AgentRunDeliveryCandidate;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunPageQuery;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunWakeCandidate;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

class AgentRunEventQueryServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Long TENANT_ID = 11L;
    private static final Long APP_ID = 22L;
    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(TENANT_ID, APP_ID);
    private static final Instant NOW = Instant.parse("2026-08-27T12:00:00Z");
    private static final String HASH = "a".repeat(64);

    @Test
    void keepsTheDurableEventCursorWhenThePublicPageIsFull() {
        Fixture fixture = Fixture.create();
        fixture.thread(1001L, 501L);
        fixture.run(run(6001L, 1001L, 2001L, AgentRunStatus.RUNNING, 501L));
        var history = new ArrayList<AgentRunEvent>();
        for (long sequence = 1; sequence <= 501; sequence++) {
            history.add(event(7000L + sequence, 6001L, sequence, AgentRunEventTypes.MODEL_TURN_ACCEPTED));
        }
        fixture.events.appendAll(history);
        var context = securityContext(501L, Set.of("agent:run:read"));
        var first = fixture.service.findAfter(context, 6001L, 0L, 500);
        assertThat(first.items()).hasSize(500);
        assertThat(first.nextAfterSequence()).isEqualTo(500L);
        var last = fixture.service.findAfter(context, 6001L, first.nextAfterSequence(), 500);
        assertThat(last.items()).extracting(AgentRuntimeViews.EventView::sequence).containsExactly(501L);
        assertThat(last.nextAfterSequence()).isNull();
        assertThatThrownBy(() -> fixture.service.findAfter(context, 6001L, 0L, 501))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void findAfterPagesByDurableSequenceWithoutGapsOrDuplicates() {
        Fixture fixture = Fixture.create();
        fixture.thread(1001L, 501L);
        fixture.run(run(6001L, 1001L, 2001L, AgentRunStatus.RUNNING, 4L));
        fixture.events.appendAll(
                List.of(
                        event(7001L, 6001L, 1L, AgentRunEventTypes.RUN_STARTED),
                        event(7002L, 6001L, 2L, AgentRunEventTypes.MODEL_TURN_ACCEPTED),
                        event(7003L, 6001L, 3L, AgentRunEventTypes.RUN_SUCCEEDED),
                        event(7004L, 6001L, 4L, AgentRunEventTypes.RUN_FAILED)));

        AgentRuntimeViews.EventPage firstPage =
                fixture.service.findAfter(
                        securityContext(501L, Set.of("agent:run:read")), 6001L, 1L, 2);
        AgentRuntimeViews.EventPage secondPage =
                fixture.service.findAfter(
                        securityContext(501L, Set.of("agent:run:read")),
                        6001L,
                        firstPage.nextAfterSequence(),
                        2);

        assertThat(fixture.events.lastScope).isEqualTo(SCOPE);
        assertThat(fixture.events.lastRunId).isEqualTo(6001L);
        assertThat(fixture.events.lastAfterSequence).isEqualTo(3L);
        assertThat(firstPage.items())
                .extracting(AgentRuntimeViews.EventView::sequence)
                .containsExactly(2L, 3L);
        assertThat(firstPage.nextAfterSequence()).isEqualTo(3L);
        assertThat(secondPage.items())
                .extracting(AgentRuntimeViews.EventView::sequence)
                .containsExactly(4L);
        assertThat(secondPage.nextAfterSequence()).isNull();
        assertThat(firstPage.items().getFirst().eventId()).isEqualTo(7002L);
        assertThat(firstPage.items().getFirst().safePayload().path("phase").asText())
                .isEqualTo(AgentRunEventTypes.MODEL_TURN_ACCEPTED);
        assertThat(secondPage.items().getFirst().eventType())
                .isEqualTo(AgentRunEventTypes.RUN_FAILED);
    }

    @Test
    void crossTenantAndDifferentPrincipalRemainSafeNotFound() {
        Fixture fixture = Fixture.create();
        fixture.thread(1001L, 501L);
        fixture.run(run(6001L, 1001L, 2001L, AgentRunStatus.RUNNING, 1L));
        fixture.events.appendAll(List.of(event(7001L, 6001L, 1L, AgentRunEventTypes.RUN_STARTED)));

        assertThatThrownBy(
                        () ->
                                fixture.service.findAfter(
                                        securityContext(502L, Set.of("agent:run:read")),
                                        6001L,
                                        0L,
                                        20))
                .isInstanceOf(AgentMetadataNotFoundException.class);

        assertThatThrownBy(
                        () ->
                                fixture.service.findAfter(
                                        securityContext(
                                                501L, Set.of("agent:run:read"), 12L, APP_ID),
                                        6001L,
                                        0L,
                                        20))
                .isInstanceOf(AgentMetadataNotFoundException.class);
    }

    @Test
    void findAfterRequiresFreshRunReadPermission() {
        Fixture fixture = Fixture.create();
        fixture.thread(1001L, 501L);
        fixture.run(run(6001L, 1001L, 2001L, AgentRunStatus.RUNNING, 1L));

        assertThatThrownBy(
                        () ->
                                fixture.service.findAfter(
                                        securityContext(501L, Set.of()), 6001L, 0L, 20))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_RUN_EVENT_FORBIDDEN");
    }

    @Test
    void findAfterReevaluatesPlatformTenantAndReleaseRuntimePoliciesBeforeReadingEvents() {
        Fixture fixture = Fixture.create();
        fixture.thread(1001L, 501L);
        fixture.run(run(6001L, 1001L, 2001L, AgentRunStatus.RUNNING, 1L));
        fixture.events.appendAll(List.of(event(7001L, 6001L, 1L, AgentRunEventTypes.RUN_STARTED)));
        fixture.policies.active.put(
                PolicyKey.tenant(AgentPolicyScope.AGENT_RELEASE, 2001L),
                policy(
                        9001L,
                        MetadataOwner.tenant(APP_ID, TENANT_ID),
                        AgentPolicyTarget.forAgentRelease(2001L),
                        false));

        assertThatThrownBy(
                        () ->
                                fixture.service.findAfter(
                                        securityContext(501L, Set.of("agent:run:read")),
                                        6001L,
                                        0L,
                                        20))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_RUNTIME_POLICY_DENIED");

        assertThat(fixture.events.reads).isZero();
        assertThat(fixture.policies.lookups)
                .contains(PolicyKey.app(AgentPolicyScope.APP, null))
                .contains(PolicyKey.tenant(AgentPolicyScope.TENANT, null))
                .contains(PolicyKey.tenant(AgentPolicyScope.AGENT_RELEASE, 2001L));
    }

    @Test
    void platformHardKillSwitchDeniesBeforePolicyOrEventReads() {
        Fixture fixture = Fixture.create(false);
        fixture.thread(1001L, 501L);
        fixture.run(run(6001L, 1001L, 2001L, AgentRunStatus.RUNNING, 1L));

        assertThatThrownBy(
                        () ->
                                fixture.service.findAfter(
                                        securityContext(501L, Set.of("agent:run:read")),
                                        6001L,
                                        0L,
                                        20))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_RUNTIME_POLICY_DENIED");

        assertThat(fixture.policies.lookups).isEmpty();
        assertThat(fixture.events.reads).isZero();
    }

    private static AgentRunEvent event(Long id, Long runId, long sequence, String eventType) {
        return new AgentRunEvent(
                id,
                SCOPE,
                runId,
                sequence,
                eventType,
                OBJECT_MAPPER.createObjectNode().put("phase", eventType).put("safeCount", sequence),
                NOW.plusSeconds(sequence));
    }

    private static AgentRun run(
            Long runId,
            Long threadId,
            Long releaseId,
            AgentRunStatus status,
            long lastEventSequence) {
        Instant terminalAt =
                switch (status) {
                    case CANCELLED, SUCCEEDED, FAILED, EXPIRED ->
                            NOW.plusSeconds(lastEventSequence);
                    default -> null;
                };
        return AgentRun.rehydrate(
                runId,
                SCOPE,
                threadId,
                releaseId,
                5001L,
                8001L,
                "run-idem-" + runId,
                HASH,
                status,
                identitySnapshot(501L),
                NOW,
                NOW.plus(Duration.ofMinutes(15)),
                NOW.plusSeconds(1),
                terminalAt,
                terminalAt == null ? null : 501L,
                terminalAt == null ? null : "AGENT_RUN_TERMINAL",
                lastEventSequence,
                1L);
    }

    private static AgentThread thread(Long threadId, Long principalId) {
        return new AgentThread(
                threadId,
                SCOPE,
                1001L,
                2001L,
                PrincipalType.SYS_USER,
                principalId,
                AuthenticationMethod.BEARER,
                "thread-idem-" + threadId,
                HASH,
                1,
                NOW,
                1L);
    }

    private static AgentRunIdentitySnapshot identitySnapshot(Long principalId) {
        return new AgentRunIdentitySnapshot(
                APP_ID,
                "platform",
                "Platform Console",
                1L,
                TENANT_ID,
                PrincipalType.SYS_USER,
                principalId,
                AuthenticationMethod.BEARER,
                8501L,
                "trace-run",
                HASH,
                HASH,
                HASH,
                HASH);
    }

    private static SecurityContext securityContext(Long principalId, Set<String> permissions) {
        return securityContext(principalId, permissions, TENANT_ID, APP_ID);
    }

    private static SecurityContext securityContext(
            Long principalId, Set<String> permissions, Long tenantId, Long appId) {
        return new SecurityContext(
                new TenantContext(
                        tenantId, "tenant-" + tenantId, "INTERNAL", "Tenant " + tenantId, 1L),
                new AppContext(appId, "platform", "Platform Console", 1L),
                Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, principalId, "Admin " + principalId, "INTERNAL"),
                Set.of(),
                permissions,
                List.of(new SecurityDataScope("agent:run", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-" + principalId,
                AuthenticationMethod.BEARER,
                8501L);
    }

    private static AgentPolicy policy(
            Long id, MetadataOwner scope, AgentPolicyTarget target, boolean executionEnabled) {
        return new AgentPolicy(
                id,
                scope,
                target,
                AgentPolicyCodes.RUNTIME,
                1,
                policyContent(executionEnabled),
                HASH,
                AgentPolicyStatus.ACTIVE,
                501L,
                NOW,
                501L,
                NOW,
                null,
                null,
                0L);
    }

    private static AgentPolicyContent policyContent(boolean executionEnabled) {
        return new AgentPolicyContent(
                executionEnabled,
                8,
                16,
                3,
                600_000L,
                128_000L,
                16_000L,
                1_048_576L,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE);
    }

    private static PlatformHardPolicy platformPolicy(boolean executionEnabled) {
        return new PlatformHardPolicy(
                executionEnabled,
                8,
                16,
                3,
                600_000L,
                128_000L,
                16_000L,
                1_048_576L,
                new AgentRetentionPolicy(
                        Duration.ofDays(30),
                        Duration.ofDays(30),
                        Duration.ofDays(30),
                        Duration.ofDays(30)),
                new AgentTimingPolicy(Duration.ofMinutes(15)),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE);
    }

    private record PolicyKey(
            MetadataOwner accessScope, AgentPolicyScope policyScope, Long scopeRefId) {
        static PolicyKey app(AgentPolicyScope policyScope, Long scopeRefId) {
            return new PolicyKey(MetadataOwner.app(APP_ID), policyScope, scopeRefId);
        }

        static PolicyKey tenant(AgentPolicyScope policyScope, Long scopeRefId) {
            return new PolicyKey(
                    MetadataOwner.tenant(APP_ID, TENANT_ID), policyScope, scopeRefId);
        }
    }

    private static final class Fixture {

        private final InMemoryRunRepository runs = new InMemoryRunRepository();
        private final InMemoryThreadRepository threads = new InMemoryThreadRepository();
        private final InMemoryEventRepository events = new InMemoryEventRepository();
        private final InMemoryPolicyRepository policies = new InMemoryPolicyRepository();
        private final AgentRunEventQueryService service;

        private Fixture(boolean executionEnabled) {
            this.service =
                    new AgentRunEventQueryService(
                            runs, threads, events, policies, platformPolicy(executionEnabled));
        }

        static Fixture create() {
            return create(true);
        }

        static Fixture create(boolean executionEnabled) {
            return new Fixture(executionEnabled);
        }

        void run(AgentRun run) {
            runs.rows.put(run.id(), run);
        }

        void thread(Long threadId, Long principalId) {
            threads.rows.put(threadId, AgentRunEventQueryServiceTest.thread(threadId, principalId));
        }
    }

    private static final class InMemoryRunRepository implements AgentRunRepository {

        private final Map<Long, AgentRun> rows = new HashMap<>();

        @Override
        public void insert(AgentRun run) {
            rows.put(run.id(), run);
        }

        @Override
        public Optional<AgentRuntimeScope> findScopeByTenantAndId(Long tenantId, Long runId) {
            return Optional.ofNullable(rows.get(runId))
                    .filter(run -> run.scope().tenantId().equals(tenantId))
                    .map(AgentRun::scope);
        }

        @Override
        public List<AgentRunWakeCandidate> listApprovalResumeCandidates(
                long afterRunIdExclusive, int limit) {
            return List.of();
        }

        @Override
        public List<AgentRunDeliveryCandidate> listDeliveryReconciliationCandidates(
                long afterRunIdExclusive, int limit) {
            return List.of();
        }

        @Override
        public Optional<AgentRun> findByThreadAndIdempotencyKey(
                AgentRuntimeScope scope, Long threadId, String idempotencyKey) {
            return Optional.empty();
        }

        @Override
        public Optional<AgentRun> findById(AgentRuntimeScope scope, Long runId) {
            return Optional.ofNullable(rows.get(runId)).filter(run -> run.scope().equals(scope));
        }

        @Override
        public Optional<AgentRun> findByIdForUpdate(AgentRuntimeScope scope, Long runId) {
            return findById(scope, runId);
        }

        @Override
        public Optional<AgentRun> findActiveByThreadId(AgentRuntimeScope scope, Long threadId) {
            return Optional.empty();
        }

        @Override
        public List<Summary> listSummaries(AgentRuntimeScope scope, AgentRunPageQuery query) {
            return rows.values().stream().filter(run -> run.scope().equals(scope)).map(Summary::from).toList();
        }

        @Override
        public boolean updateIfVersionMatches(AgentRun next, long expectedVersionNo) {
            return false;
        }

        @Override
        public boolean approvalResumeReady(io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long runId) {
                throw new UnsupportedOperationException("AGENT_APPROVAL_WAKE_QUERY_UNAVAILABLE");
            }

        @Override
        public boolean existsByRelease(io.saasforge.metadata.MetadataOwner releaseScope, Long releaseId) {
                return false;
            }
    }

    private static final class InMemoryThreadRepository implements AgentThreadRepository {

        private final Map<Long, AgentThread> rows = new HashMap<>();

        @Override
        public AgentThread insert(AgentThread thread) {
            rows.put(thread.id(), thread);
            return thread;
        }

        @Override
        public Optional<AgentThread> findById(AgentRuntimeScope scope, Long threadId) {
            return Optional.ofNullable(rows.get(threadId))
                    .filter(thread -> thread.scope().equals(scope));
        }

        @Override
        public Optional<AgentThread> findByIdForUpdate(AgentRuntimeScope scope, Long threadId) {
            return findById(scope, threadId);
        }

        @Override
        public Optional<AgentThread> findByCreatorAndIdempotencyKey(
                AgentRuntimeScope scope,
                PrincipalType creatorType,
                Long creatorId,
                String idempotencyKey) {
            return Optional.empty();
        }

        @Override
        public Optional<AgentMessageSequenceAllocation> advanceMessageSequence(
                AgentRuntimeScope scope,
                Long threadId,
                long expectedVersionNo,
                long expectedLastSequence,
                Instant now) {
            return Optional.empty();
        }

        @Override
        public java.util.List<io.saasforge.agent.core.thread.AgentThread> listByCreator(io.saasforge.agent.core.scope.AgentRuntimeScope scope, io.saasforge.security.PrincipalType creatorType,
                    Long creatorId, long beforeIdExclusive, int limit) {
                throw new UnsupportedOperationException("agent thread listing is not supported by this adapter");
            }

        @Override
        public java.util.Optional<Long> findLatestRunId(io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long threadId) {
                throw new UnsupportedOperationException("agent latest run query is not supported by this adapter");
            }
    }

    private static final class InMemoryEventRepository implements AgentRunEventRepository {

        private final List<AgentRunEvent> rows = new ArrayList<>();
        private AgentRuntimeScope lastScope;
        private Long lastRunId;
        private long lastAfterSequence;
        private int reads;

        @Override
        public void appendAll(List<AgentRunEvent> events) {
            rows.addAll(events);
        }

        @Override
        public List<AgentRunEvent> listAfter(
                AgentRuntimeScope scope, Long runId, long afterSequence, int limit) {
            this.lastScope = scope;
            this.lastRunId = runId;
            this.lastAfterSequence = afterSequence;
            this.reads += 1;
            return rows.stream()
                    .filter(event -> event.scope().equals(scope))
                    .filter(event -> event.runId().equals(runId))
                    .filter(event -> event.sequence() > afterSequence)
                    .sorted(Comparator.comparingLong(AgentRunEvent::sequence))
                    .limit(limit)
                    .toList();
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


        private final Map<PolicyKey, AgentPolicy> active = new HashMap<>();
        private final List<PolicyKey> lookups = new ArrayList<>();

        @Override
        public void insert(AgentPolicy policy) {
            active.put(
                    new PolicyKey(
                            policy.scope(), policy.target().scope(), policy.target().scopeRefId()),
                    policy);
        }

        @Override
        public Optional<AgentPolicy> findVisibleById(AgentMetadataLookup scope, Long id) {
            return active.values().stream()
                    .filter(policy -> policy.scope().equals(scope))
                    .filter(policy -> policy.id().equals(id))
                    .findFirst();
        }

        @Override
        public Optional<AgentPolicy> findVisibleActiveByTarget(
                AgentMetadataLookup accessScope,
                AgentPolicyScope policyScope,
                Long scopeRefId,
                String policyCode) {
            PolicyKey key = new PolicyKey(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(accessScope.appId(), accessScope.tenantId()), policyScope, scopeRefId);
            lookups.add(key);
            return Optional.ofNullable(active.get(key))
                    .filter(policy -> policy.policyCode().equals(policyCode))
                    .filter(policy -> policy.status() == AgentPolicyStatus.ACTIVE);
        }

        @Override
        public List<AgentPolicy> listVisible(
                AgentMetadataLookup accessScope,
                Set<AgentPolicyScope> scopeFilters,
                long afterIdExclusive,
                int limit) {
            return active.values().stream()
                    .filter(policy -> policy.scope().equals(accessScope))
                    .filter(policy -> policy.id() > afterIdExclusive)
                    .filter(
                            policy ->
                                    scopeFilters == null
                                            || scopeFilters.isEmpty()
                                            || scopeFilters.contains(policy.target().scope()))
                    .sorted(Comparator.comparing(AgentPolicy::id))
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean updateStatusIfVersionMatches(AgentPolicy next, long expectedVersionNo) {
            AgentPolicy current =
                    active.get(
                            new PolicyKey(
                                    next.scope(),
                                    next.target().scope(),
                                    next.target().scopeRefId()));
            if (current == null || !Objects.equals(current.versionNo(), expectedVersionNo)) {
                return false;
            }
            active.put(
                    new PolicyKey(next.scope(), next.target().scope(), next.target().scopeRefId()),
                    next);
            return true;
        }
    }
}
