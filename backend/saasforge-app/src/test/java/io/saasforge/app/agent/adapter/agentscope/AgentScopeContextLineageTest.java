package io.saasforge.app.agent.adapter.agentscope;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessConfiguration;
import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessFactory;
import io.saasforge.agent.adapter.agentscope.context.AgentScopeSourceGuard;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentSessionSourceMapper;
import io.saasforge.agent.adapter.persistence.mybatis.session.MybatisAgentSessionSourcePolicy;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.port.context.AgentSessionSourceValidator;
import io.saasforge.security.SecurityContext;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.filesystem.remote.RemoteFilesystem;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import reactor.core.publisher.Flux;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

class AgentScopeContextLineageTest extends AgentScopeRuntimeFixture {
    @Autowired AgentSessionSourceMapper sources;
    @Autowired io.saasforge.agent.port.context.AgentSessionSourcePolicy productionSources;
    @TempDir Path host;

    @Test
    void revocationAfterRealCompactionFencesAccessAndRetainsDerivedBodies() {
        var invocation = invocation(12);
        var allowed = new AtomicBoolean(true);
        var policy = policy(allowed);
        var source = new AgentSourceReference("FIXTURE", 77L, "v1", Instant.now().plusSeconds(600));
        policy.register(invocation, List.of(source));
        var guard =
                new AgentScopeSourceGuard(
                        invocation, policy, ignored -> invocation.securityContext());
        List<String> modelInputs = new ArrayList<>();
        Model model =
                new Model() {
                    public String getModelName() {
                        return "fixture-model";
                    }

                    public Flux<ChatResponse> stream(
                            List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                        modelInputs.add(
                                io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(messages));
                        return Flux.just(
                                ChatResponse.builder()
                                        .content(
                                                List.of(
                                                        TextBlock.builder()
                                                                .text(
                                                                        "summary"
                                                                            + " private-source-marker")
                                                                .build()))
                                        .usage(new ChatUsage(4, 3, 7))
                                        .build());
                    }
                };
        var lease = invocation.lease();
        var config =
                new AgentScopeHarnessConfiguration(
                        "lineage",
                        "Answer.",
                        governed(invocation, model).withSourceGuard(guard),
                        new Toolkit(),
                        store(lease),
                        new RemoteFilesystem(workspace(lease), List.of("workspace")),
                        host,
                        12,
                        3,
                        1);
        var runtime =
                RuntimeContext.builder()
                        .userId(lease.key().userKey())
                        .sessionId(lease.key().sessionKey())
                        .build();
        try (var harness =
                new AgentScopeHarnessFactory()
                        .create(
                                config,
                                null,
                                new io.saasforge.agent.adapter.agentscope.context
                                        .AgentScopeContextMiddleware(
                                        invocation, policy, guard, List.of(), null))) {
            harness.call("private-source-marker", runtime).block(Duration.ofSeconds(10));
            harness.call("summarize", runtime).block(Duration.ofSeconds(10));
            assertThat(
                            count(
                                    "ai_invocation",
                                    invocation,
                                    "result_summary_payload::jsonb->>'purpose'='COMPACTION'"))
                    .isGreaterThanOrEqualTo(1);
            workspace(lease)
                    .put(
                            List.of("workspace"),
                            "large-result",
                            Map.of("text", "private-source-marker"));
            assertThat(modelInputs).anyMatch(input -> input.contains("private-source-marker"));
            int calls = modelInputs.size();
            allowed.set(false);
            assertThatThrownBy(
                            () -> harness.call("continue", runtime).block(Duration.ofSeconds(10)))
                    .hasMessageContaining("AGENT_SESSION_SOURCE_UNAVAILABLE");
            assertThat(modelInputs).hasSize(calls);
            assertThat(
                            jdbc.queryForObject(
                                    "select invalidated_at is not null from agent_scope_session"
                                            + " where id=?",
                                    Boolean.class,
                                    lease.sessionId()))
                    .isTrue();
            assertThat(
                            jdbc.queryForObject(
                                    "select count(*) from agent_scope_workspace_entry where"
                                            + " session_id=? and payload is not null",
                                    Long.class,
                                    lease.sessionId()))
                    .isPositive();
            assertThatThrownBy(() -> workspace(lease).get(List.of("workspace"), "large-result"))
                    .isInstanceOf(RuntimeException.class);
        }
    }

    @Test
    void sameSourceIdInTwoAppsDoesNotInvalidateTheOtherSessionAndUnionNeverForgetsOldVersion() {
        var first = invocation(4);
        var second = invocation(4);
        var policy = policy(new AtomicBoolean(true));
        var expiry = Instant.now().plusSeconds(60);
        policy.register(first, List.of(new AgentSourceReference("FIXTURE", 77L, "v1", expiry)));
        policy.register(first, List.of(new AgentSourceReference("FIXTURE", 77L, "v2", expiry)));
        policy.register(second, List.of(new AgentSourceReference("FIXTURE", 77L, "v1", expiry)));
        policy.invalidate(first.lease().key(), "FIXTURE", 77L, "v1");
        assertThatThrownBy(
                        () ->
                                policy.requireAccessible(
                                        first.securityContext(), first.lease().key()))
                .hasMessageContaining("AGENT_SESSION_SOURCE_UNAVAILABLE");
        policy.requireAccessible(second.securityContext(), second.lease().key());
        assertThat(sources.find(first.lease().key())).hasSize(2);
        assertThat(sources.find(second.lease().key())).hasSize(1);
    }

    @Test
    void expiredDependencyFailsClosedAndDifferentRecipientCannotInvalidateOwner() {
        var invocation = invocation(4);
        var policy = policy(new AtomicBoolean(true));
        var key = invocation.lease().key();
        policy.register(
                invocation,
                List.of(
                        new AgentSourceReference(
                                "FIXTURE", 77L, "v1", Instant.now().plusSeconds(60))));
        var stranger =
                new AgentSessionKey(
                        key.scope(),
                        key.principalType(),
                        key.principalId() + 1,
                        key.threadId(),
                        key.agentReleaseId());
        assertThatThrownBy(() -> policy.requireAccessible(invocation.securityContext(), stranger))
                .hasMessageContaining("AGENT_SCOPE_SESSION_MISMATCH");
        policy.requireAccessible(invocation.securityContext(), key);
        jdbc.update(
                "update agent_scope_source_dependency set expires_at=now()-interval '1 second'"
                        + " where session_id=?",
                invocation.lease().sessionId());
        assertThatThrownBy(() -> policy.requireAccessible(invocation.securityContext(), key))
                .hasMessageContaining("AGENT_SESSION_SOURCE_UNAVAILABLE");
        assertThatThrownBy(() -> leases.requireActive(invocation.lease()))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void canonicalReadUsesCurrentSourcesInsideReadOnlyTransactionsWithoutMutatingSession() {
        var invocation = invocation(4);
        var allowed = new AtomicBoolean(true);
        var policy = policy(allowed);
        var key = invocation.lease().key();
        policy.register(
                invocation,
                List.of(
                        new AgentSourceReference(
                                "FIXTURE", 77L, "v1", Instant.now().plusSeconds(60))));
        var read = new TransactionTemplate(transactionManager);
        read.setReadOnly(true);
        read.executeWithoutResult(
                status -> policy.requireReadable(invocation.securityContext(), key));
        allowed.set(false);
        assertThatThrownBy(
                        () ->
                                read.executeWithoutResult(
                                        status ->
                                                policy.requireReadable(
                                                        invocation.securityContext(), key)))
                .hasMessageContaining("denied");
        leases.requireActive(invocation.lease());
        allowed.set(true);
        jdbc.update(
                "update agent_scope_source_dependency set expires_at=now()-interval '1 second'"
                        + " where session_id=?",
                invocation.lease().sessionId());
        assertThatThrownBy(
                        () ->
                                read.executeWithoutResult(
                                        status ->
                                                policy.requireReadable(
                                                        invocation.securityContext(), key)))
                .hasMessageContaining("AGENT_SESSION_SOURCE_UNAVAILABLE");
        var stranger =
                new AgentSessionKey(
                        key.scope(),
                        key.principalType(),
                        key.principalId() + 1,
                        key.threadId(),
                        key.agentReleaseId());
        assertThatThrownBy(() -> policy.requireReadable(invocation.securityContext(), stranger))
                .hasMessageContaining("AGENT_SCOPE_SESSION_MISMATCH");
        assertThatThrownBy(() -> policy.requireAccessible(invocation.securityContext(), key))
                .hasMessageContaining("AGENT_SESSION_SOURCE_UNAVAILABLE");
        assertThatThrownBy(() -> policy.requireReadable(invocation.securityContext(), key))
                .hasMessageContaining("AGENT_SESSION_SOURCE_UNAVAILABLE");
    }

    private MybatisAgentSessionSourcePolicy policy(AtomicBoolean allowed) {
        var validator =
                new AgentSessionSourceValidator() {
                    public boolean supports(String kind) {
                        return kind.equals("FIXTURE");
                    }

                    public void requireAccessible(
                            SecurityContext context,
                            AgentSessionKey key,
                            AgentSourceReference ref) {
                        if (!allowed.get()) throw new AgentRuntimePolicyException("denied");
                    }
                };
        return new MybatisAgentSessionSourcePolicy(
                sources,
                leases,
                List.of(validator),
                new TransactionTemplate(transactionManager),
                IDS::incrementAndGet,
                Clock.systemUTC());
    }

    @Test
    void sourceUnionBoundsExistingAndNewWorkspaceAndReadRechecksAuthorization() {
        var invocation = invocation(4);
        var allowed = new AtomicBoolean(true);
        var policy = policy(allowed);
        var guard =
                new AgentScopeSourceGuard(
                        invocation, policy, ignored -> invocation.securityContext());
        var workspace =
                new io.saasforge.agent.adapter.agentscope.workspace.ScopedWorkspaceStore(
                        invocation.lease(),
                        workspaces,
                        new io.saasforge.agent.adapter.agentscope.state.AgentScopeStateCodec(
                                payloadCodec),
                        leases,
                        options(),
                        guard);
        workspace.put(List.of("workspace"), "before", Map.of("text", "private-source-marker"));
        var expiry = Instant.now().plusSeconds(60);
        policy.register(
                invocation, List.of(new AgentSourceReference("FIXTURE", 77L, "v1", expiry)));
        workspace.put(List.of("workspace"), "after", Map.of("text", "private-source-marker"));
        var expiries =
                jdbc.query(
                        "select expires_at from agent_scope_workspace_entry where session_id=?",
                        (row, index) -> row.getTimestamp(1).toInstant(),
                        invocation.lease().sessionId());
        assertThat(expiries).hasSize(2).allMatch(at -> !at.isAfter(expiry.plusMillis(1)));
        var storedBodies = jdbc.queryForList(
                "select payload::text from agent_scope_workspace_entry where session_id=? order by id",
                String.class,
                invocation.lease().sessionId());
        allowed.set(false);
        assertThatThrownBy(() -> workspace.get(List.of("workspace"), "before"))
                .hasMessageContaining("AGENT_SESSION_SOURCE_UNAVAILABLE");
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from agent_scope_workspace_entry where"
                                        + " session_id=? and payload is not null",
                                Long.class,
                                invocation.lease().sessionId()))
                .isEqualTo(2);
        assertThat(jdbc.queryForList(
                "select payload::text from agent_scope_workspace_entry where session_id=? order by id",
                String.class,
                invocation.lease().sessionId()))
                .containsExactlyElementsOf(storedBodies);
        assertThatThrownBy(() -> leases.requireActive(invocation.lease()))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void untrackedSupplementCannotEnterNativeContext() {
        var invocation = invocation(4);
        var policy = policy(new AtomicBoolean(true));
        var item =
                new io.saasforge.agent.core.context.AgentContextItem(
                        "source",
                        io.saasforge.agent.core.context.AgentContextSource.KNOWLEDGE,
                        io.saasforge.agent.core.context.AgentContextTrustLevel.EXTERNAL_CONTENT,
                        io.saasforge.agent.core.thread.AgentDataClassification.CONFIDENTIAL,
                        io.saasforge.agent.core.context.AgentContextReduction.FULL,
                        io.saasforge.agent.core.context.AgentContextRole.USER,
                        "untracked-private-source",
                        HASH,
                        null,
                        null,
                        null,
                        1);
        io.saasforge.agent.port.context.AgentContextSupplementPort supplement =
                new io.saasforge.agent.port.context.AgentContextSupplementPort() {
                    public java.util.List<io.saasforge.agent.core.context.AgentSourceReference> sourceDependencies(
                            io.saasforge.agent.port.context.AgentContextSupplementRequest request) {
                        return java.util.List.of();
                    }
                    public void retain(io.saasforge.agent.core.scope.AgentRuntimeScope scope,
                            Long runId, Long stepId, io.saasforge.security.SecurityContext context,
                            java.util.List<io.saasforge.ai.port.AiMessage> messages) {
                        // This fixture contributes no authorized external sources.
                    }
                    public java.util.List<io.saasforge.agent.core.context.AgentContextItem> supplement(
                            io.saasforge.agent.port.context.AgentContextSupplementRequest request) {
                        return java.util.List.of(item);
                    }
                };
        var request =
                new io.saasforge.agent.port.context.AgentContextSupplementRequest(
                        invocation.run().scope(),
                        invocation.run().threadId(),
                        invocation.run().id(),
                        invocation.run().agentReleaseId(),
                        1L,
                        invocation.securityContext(),
                        "query",
                        1024);
        var middleware =
                new io.saasforge.agent.adapter.agentscope.context.AgentScopeContextMiddleware(
                        invocation,
                        policy,
                        new AgentScopeSourceGuard(
                                invocation, policy, ignored -> invocation.securityContext()),
                        List.of(supplement),
                        request);
        var forwarded = new java.util.concurrent.atomic.AtomicInteger();
        assertThatThrownBy(
                        () ->
                                middleware
                                        .onAgent(
                                                null,
                                                RuntimeContext.empty(),
                                                new io.agentscope.core.middleware.AgentInput(
                                                        List.of(
                                                                Msg.builder()
                                                                        .role(
                                                                                io.agentscope.core
                                                                                        .message
                                                                                        .MsgRole
                                                                                        .USER)
                                                                        .content(
                                                                                List.of(
                                                                                        TextBlock
                                                                                                .builder()
                                                                                                .text(
                                                                                                        "query")
                                                                                                .build()))
                                                                        .build())),
                                                input -> {
                                                    forwarded.incrementAndGet();
                                                    return Flux.empty();
                                                })
                                        .blockLast(Duration.ofSeconds(5)))
                .hasMessageContaining("AGENT_CONTEXT_LINEAGE_REQUIRED");
        assertThat(forwarded).hasValue(0);
    }

    @Test
    void transientSourceLookupFailureDeniesThisCallWithoutDestroyingStoredContext() {
        var invocation = invocation(4);
        var unavailable = new AtomicBoolean();
        var validator =
                new AgentSessionSourceValidator() {
                    public boolean supports(String kind) {
                        return kind.equals("FIXTURE");
                    }

                    public void requireAccessible(
                            SecurityContext context,
                            AgentSessionKey key,
                            AgentSourceReference source) {
                        if (unavailable.get())
                            throw new org.springframework.dao.DataAccessResourceFailureException(
                                    "metadata temporarily unavailable");
                    }
                };
        var policy =
                new MybatisAgentSessionSourcePolicy(
                        sources,
                        leases,
                        List.of(validator),
                        new TransactionTemplate(transactionManager),
                        IDS::incrementAndGet,
                        Clock.systemUTC());
        policy.register(
                invocation,
                List.of(
                        new AgentSourceReference(
                                "FIXTURE", 77L, "v1", Instant.now().plusSeconds(60))));
        workspace(invocation.lease())
                .put(List.of("workspace"), "retained", Map.of("text", "private-source-marker"));
        unavailable.set(true);
        assertThatThrownBy(
                        () ->
                                policy.requireAccessible(
                                        invocation.securityContext(), invocation.lease().key()))
                .isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
        assertThat(
                        jdbc.queryForObject(
                                "select invalidated_at is null from agent_scope_session where id=?",
                                Boolean.class,
                                invocation.lease().sessionId()))
                .isTrue();
        unavailable.set(false);
        policy.requireAccessible(invocation.securityContext(), invocation.lease().key());
        assertThat(workspace(invocation.lease()).get(List.of("workspace"), "retained")).isNotNull();
    }

    @Test
    void publishedReleaseContentCannotChangeAndBothScopedSourcesRemainAccessible() {
        var first = invocation(4);
        var second = invocation(4);
        for (var invocation : List.of(first, second)) {
            var release =
                    releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(
                                    io.saasforge.metadata.MetadataOwner.app(
                                            invocation.run().scope().sourceAppId())),
                                    invocation.run().agentReleaseId())
                            .orElseThrow();
            productionSources.register(
                    invocation,
                    List.of(
                            new AgentSourceReference(
                                    "AGENT_RELEASE",
                                    release.id(),
                                    io.saasforge.agent.application.runtime
                                            .AgentMetadataSourceValidator.releaseVersion(release),
                                    Instant.now().plusSeconds(60))));
        }
        assertThatThrownBy(() -> jdbc.update(
                "update agent_release set content_payload=jsonb_set(content_payload,'{systemInstruction}',"
                        + "'\"changed instruction\"'::jsonb) where id=? and app_id=?",
                first.run().agentReleaseId(), first.run().scope().sourceAppId()))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Agent release native content is immutable");
        productionSources.requireAccessible(first.securityContext(), first.lease().key());
        productionSources.requireAccessible(second.securityContext(), second.lease().key());
        leases.requireActive(second.lease());
    }
}
