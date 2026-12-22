package io.saasforge.app.agent.adapter.agentscope;


import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.agentscope.model.AgentScopeModelObservation;
import io.saasforge.agent.adapter.agentscope.model.GovernedAgentScopeModel;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMetadataEntityConverter;
import io.saasforge.agent.application.runtime.AgentRuntimeBudgetGuard;
import io.saasforge.agent.application.runtime.DefaultAgentRuntimeGovernanceService;
import io.saasforge.agent.application.runtime.EffectiveAgentPolicyResolver;
import io.saasforge.agent.config.AgentProperties;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.ai.adapter.payload.JsonAiInvocationPayloadCodec;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiInvocationDebugRepository;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import io.agentscope.core.model.Model;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

abstract class AgentScopeRuntimeFixture extends AgentScopePersistenceFixture {
    @Autowired AgentBudgetRepository budgets;
    @Autowired AgentCapabilityRepository capabilities;
    @Autowired AgentPolicyRepository policies;
    @Autowired AgentReleaseRepository releases;
    @Autowired AgentRunStepRepository steps;
    @Autowired AiInvocationRepository invocations;
    @Autowired AiInvocationDebugRepository debug;
    @Autowired PlatformTransactionManager transactionManager;
    io.saasforge.agent.port.AgentMetrics modelMetrics =
            io.saasforge.agent.port.AgentMetrics.noop();

    io.saasforge.agent.port.runtime.AgentRuntimeGovernancePort modelGovernance;
    AiInvocationLifecycleService modelLifecycle;

    GovernedAgentScopeModel governed(AgentScopeInvocation invocation, Model delegate) {
        return governed(invocation, delegate, snapshot -> invocation.securityContext());
    }

    GovernedAgentScopeModel governed(
            AgentScopeInvocation invocation,
            Model delegate,
            io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver resolver) {
        return governed(invocation, delegate, resolver,
                new AiModelProfile("fixture", "fixture-provider", "fixture-model", 64000, 4096));
    }

    GovernedAgentScopeModel governed(AgentScopeInvocation invocation, Model delegate, AiModelProfile profile) {
        return governed(invocation, delegate, snapshot -> invocation.securityContext(), profile);
    }

    private GovernedAgentScopeModel governed(AgentScopeInvocation invocation, Model delegate,
            io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver resolver,
            AiModelProfile profile) {
        var tx = new TransactionTemplate(transactionManager);
        var clock = Clock.systemUTC();
        var properties = new AgentProperties();
        properties.getPlatformHardPolicy().setExecutionEnabled(true);
        var effective = new EffectiveAgentPolicyResolver(policies, properties);
        var guard = new AgentRuntimeBudgetGuard(budgets, runs, tx, IDS::incrementAndGet, clock);
        var governance =
                new DefaultAgentRuntimeGovernanceService(
                        budgets, tx, IDS::incrementAndGet, clock, effective, guard);
        modelGovernance = governance;
        var codec = new JsonAiInvocationPayloadCodec(new tools.jackson.databind.json.JsonMapper());
        var lifecycle =
                new AiInvocationLifecycleService(
                        invocations,
                        codec,
                        new AiInvocationRetentionPolicy(Duration.ofDays(1)),
                        clock,
                        debug,
                        null);
        modelLifecycle = lifecycle;
        AiModelProfileRegistry profiles =
                new AiModelProfileRegistry() {
                    public AiModelProfile resolve(Long appId, String code) {
                        return profile;
                    }

                    public List<AiModelProfile> listAvailable(Long appId) {
                        return List.of(resolve(appId, "fixture"));
                    }
                };
        var observations =
                new AgentScopeModelObservation.Factory(
                        governance,
                        steps,
                        lifecycle,
                        leases,
                        releases,
                        profiles,
                        tx,
                        IDS::incrementAndGet,
                        clock,
                        io.saasforge.agent.application.runtime.AgentMonotonicTimeSource.system(),
                        modelMetrics);
        return new GovernedAgentScopeModel(
                invocation, delegate, observations, leases, resolver, clock)
                .withContextBudget(profile.maxInputTokens(), profile.maxOutputTokens()).withInputProfile(profile);
    }

    AgentScopeInvocation invocation(int maxTurns) {
        return invocation(maxTurns, 60000);
    }

    AgentScopeInvocation invocation(int maxTurns, long maxMillis) {
        var content = fixtureContent(maxTurns, maxMillis);
        var runtime = scope(IDS.incrementAndGet(), IDS.incrementAndGet());
        return invocation(content, runtime,
                io.saasforge.metadata.MetadataOwner.app(runtime.sourceAppId()), List.of());
    }

    AgentScopeInvocation invocation(AgentReleaseContent content,
            io.saasforge.agent.core.scope.AgentRuntimeScope runtime,
            io.saasforge.metadata.MetadataOwner owner,
            List<io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding> bindings) {
        var lease = session(runtime, content, owner, bindings);
        var scope = lease.key().scope();
        var context =
                new SecurityContext(
                                new TenantContext(
                                        scope.tenantId(), "test", "ORGANIZATION", "Test", 1),
                                new AppContext(scope.sourceAppId(), "test", "Test", 1),
                                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 9001L, "Fixture", "INTERNAL"),
                                Set.of(),
                                Set.of("fixture.write"),
                                List.of(),
                                "test-trace")
                        .withSessionId(9002L);
        return new AgentScopeInvocation(
                runs.findById(scope, lease.runId()).orElseThrow(), lease, context);
    }

    long count(String table, AgentScopeInvocation invocation, String predicate) {
        return jdbc.queryForObject(
                "select count(*) from "
                        + table
                        + " where tenant_id=? and source_app_id=? and "
                        + predicate,
                Long.class,
                invocation.run().scope().tenantId(),
                invocation.run().scope().sourceAppId());
    }
}
