package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessConfiguration;
import io.saasforge.agent.adapter.agentscope.AgentScopeHarnessFactory;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentSessionConflictException;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.session.AgentSessionLease;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.security.PrincipalType;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.filesystem.remote.RemoteFilesystem;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

import reactor.core.publisher.Flux;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

class AgentScopeStatePersistenceTest extends AgentScopePersistenceFixture {
    @Autowired ApplicationContext context;
    @TempDir Path temporaryWorkspace;

    @Test
    void freshHarnessRestoresStoredPostgresStateAfterLeaseTakeover() {
        var first = session();
        List<List<Msg>> inputs = new CopyOnWriteArrayList<>();
        Model model =
                new Model() {
                    public String getModelName() {
                        return "fixture";
                    }

                    public Flux<ChatResponse> stream(
                            List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                        inputs.add(List.copyOf(messages));
                        return Flux.just(
                                new ChatResponse(
                                        "fixture",
                                        List.of(TextBlock.builder().text("answer").build()),
                                        null,
                                        Map.of(),
                                        "stop"));
                    }
                };
        var rc =
                RuntimeContext.builder()
                        .userId(first.key().userKey())
                        .sessionId(first.key().sessionKey())
                        .build();
        for (String input : List.of("first-marker", "second-marker")) {
            var l =
                    input.equals("first-marker")
                            ? first
                            : leases.claim(first.key(), first.runId(), first.asyncJobId(), TTL)
                                    .orElseThrow();
            try (var harness =
                    new AgentScopeHarnessFactory()
                            .create(
                                    new AgentScopeHarnessConfiguration(
                                            "pg-test",
                                            "Answer.",
                                            model,
                                            new Toolkit(),
                                            store(l),
                                            new RemoteFilesystem(
                                                    workspace(l), List.of("workspace")),
                                            temporaryWorkspace,
                                            4))) {
                assertThat(harness.call(input, rc).block(Duration.ofSeconds(10))).isNotNull();
            }
            leases.release(l);
        }
        assertThat(inputs).hasSize(2);
        assertThat(
                        inputs.getLast().stream()
                                .map(Msg::getTextContent)
                                .collect(Collectors.joining("\n")))
                .contains("first-marker", "answer", "second-marker");
    }

    @Test
    void cleanupDoesNotInvalidateSessionsOrEraseExpiredStateAndDerivedCopies() {
        var expired = session();
        var live = session(scope(IDS.incrementAndGet(), expired.key().scope().tenantId()));
        for (var l : List.of(expired, live)) {
            store(l).save(
                            l.key().userKey(),
                            l.key().sessionKey(),
                            "agent_state",
                            state("sensitive"));
            workspace(l).put(List.of("workspace"), "notes.txt", Map.of("content", "derived"));
            jdbc.update(
                    """
insert into agent_scope_source_dependency(id,tenant_id,source_app_id,session_id,target_kind,target_id,
    source_kind,source_id,source_version,run_id,occurred_at,expires_at)
values(?,?,?,?,'SESSION',?,'KNOWLEDGE',99,'v1',?,now(),now()+interval '1 hour')
""",
                    IDS.incrementAndGet(),
                    l.key().scope().tenantId(),
                    l.key().scope().sourceAppId(),
                    l.sessionId(),
                    l.sessionId(),
                    l.runId());
        }
        jdbc.update(
                "update agent_scope_session_state set expires_at=clock_timestamp()-interval '1"
                    + " second' where session_id=?",
                expired.sessionId());
        var contributors =
                context.getBeansOfType(RetentionCleanupContributor.class).values().stream()
                        .filter(c -> c.targetCode().equals("agent-scope-payload"))
                        .toList();
        assertThat(contributors).isEmpty();
        var cleanup = context.getBean(io.saasforge.retention.application.RetentionCleanupCoordinator.class);
        var clock = context.getBean(java.time.Clock.class);
        var result = cleanup.run(new io.saasforge.retention.core.RetentionRunRequest(false, java.util.Set.of()),
                io.saasforge.security.ExecutionScope.APP, expired.key().scope().sourceAppId(),
                io.saasforge.app.retention.RetentionJobFixture.running(jdbc, clock,
                        io.saasforge.security.ExecutionScope.APP, expired.key().scope().sourceAppId()));
        assertThat(result.failedTargetCount()).isZero();
        for (var lease : List.of(expired, live)) {
            leases.requireActive(lease);
            assertThat(jdbc.queryForObject(
                    "select count(*) from agent_scope_session_state where session_id=? and payload is not null",
                    Integer.class, lease.sessionId())).isEqualTo(1);
            assertThat(jdbc.queryForObject(
                    "select count(*) from agent_scope_workspace_entry where session_id=? and payload is not null",
                    Integer.class, lease.sessionId())).isEqualTo(1);
            assertThat(jdbc.queryForObject(
                    "select count(*) from agent_scope_source_dependency where session_id=?",
                    Integer.class, lease.sessionId())).isEqualTo(1);
        }
        assertThat(workspace(live).get(List.of("workspace"), "notes.txt")).isNotNull();
    }

    @Test
    void storesSurviveReconstructionAndStayWithinTwoAppsAndTwoTenants() {
        long app1 = IDS.incrementAndGet(), app2 = IDS.incrementAndGet();
        long tenant1 = IDS.incrementAndGet(), tenant2 = IDS.incrementAndGet();
        List<AgentSessionLease> sessions = new ArrayList<>();
        for (long app : List.of(app1, app2))
            for (long tenant : List.of(tenant1, tenant2)) {
                var lease = session(scope(app, tenant));
                var store = store(lease);
                store.save(
                        lease.key().userKey(),
                        lease.key().sessionKey(),
                        "agent_state",
                        state(lease.key().userKey()));
                assertThat(
                                text(
                                        store(lease)
                                                .get(
                                                        lease.key().userKey(),
                                                        lease.key().sessionKey(),
                                                        "agent_state",
                                                        AgentState.class)
                                                .orElseThrow()))
                        .isEqualTo(lease.key().userKey());
                sessions.add(lease);
            }
        assertThat(sessions.stream().map(l -> l.key().userKey())).doesNotHaveDuplicates();
        var first = sessions.getFirst();
        for (var other : sessions.subList(1, sessions.size())) {
            assertThatThrownBy(
                            () ->
                                    store(first)
                                            .get(
                                                    other.key().userKey(),
                                                    other.key().sessionKey(),
                                                    "agent_state",
                                                    AgentState.class))
                    .isInstanceOf(SecurityException.class);
            assertThatThrownBy(
                            () ->
                                    store(first)
                                            .delete(
                                                    other.key().userKey(),
                                                    other.key().sessionKey()))
                    .isInstanceOf(SecurityException.class);
        }
        assertThatThrownBy(() -> new AgentRuntimeScope(tenant1, null))
                .isInstanceOf(IllegalArgumentException.class);
        var wrongPrincipal =
                new AgentSessionKey(
                        first.key().scope(),
                        PrincipalType.SYS_USER,
                        9999L,
                        first.key().threadId(),
                        first.key().agentReleaseId());
        assertThat(leases.claim(wrongPrincipal, first.runId(), first.asyncJobId(), TTL)).isEmpty();
    }

    @Test
    void listDeleteAndVersionedWritesImplementNativeStoreContract() {
        var l = session();
        var s = store(l);
        String u = l.key().userKey(), k = l.key().sessionKey();
        assertThat(s.getVersioned(u, k, "agent_state", AgentState.class).version()).isZero();
        assertThat(s.saveIfVersion(u, k, "agent_state", state("one"), 0)).isEqualTo(1);
        assertThatThrownBy(() -> s.saveIfVersion(u, k, "agent_state", state("lost"), 0))
                .isInstanceOf(AgentSessionConflictException.class);
        assertThat(s.saveIfVersion(u, k, "agent_state", state("two"), 1)).isEqualTo(2);
        s.save(u, k, "list", List.of(state("a"), state("b")));
        assertThat(
                        s.getList(u, k, "list", AgentState.class).stream()
                                .map(AgentScopePersistenceFixture::text))
                .containsExactly("a", "b");
        assertThat(s.listSessionIds(u)).containsExactly(k);
        s.delete(u, k, "list");
        assertThat(s.getList(u, k, "list", AgentState.class)).isEmpty();
        assertThat(s.exists(u, k)).isTrue();
        s.delete(u, k);
        assertThat(s.exists(u, k)).isFalse();
        assertThatThrownBy(() -> s.saveIfVersion(u, k, "agent_state", state("aba"), 2))
                .isInstanceOf(AgentSessionConflictException.class);
        s.save(u, k, "agent_state", state("new"));
        assertThat(s.exists(u, k)).isTrue();
    }

    @Test
    void unsupportedDatabaseCodecVersionCannotBeSilentlyIgnored() {
        var l = session();
        var s = store(l);
        var key = l.key();
        s.save(key.userKey(), key.sessionKey(), "agent_state", state("v1"));
        jdbc.update(
                "update agent_scope_session_state set codec_version=99 where session_id=?",
                l.sessionId());
        assertThatThrownBy(
                        () ->
                                s.get(
                                        key.userKey(),
                                        key.sessionKey(),
                                        "agent_state",
                                        AgentState.class))
                .hasMessage("AGENT_SCOPE_STATE_FORMAT_UNSUPPORTED");
    }

    @Test
    void expiredOrCorruptStateFailsInsteadOfStartingAnEmptyConversation() {
        var l = session();
        var s = store(l);
        String u = l.key().userKey(), k = l.key().sessionKey();
        s.save(u, k, "agent_state", state("private-marker"));
        assertThat(
                        jdbc.queryForObject(
                                "select payload from agent_scope_session_state"
                                    + " where session_id=?",
                                String.class,
                                l.sessionId()))
                .contains("private-marker");
        jdbc.update(
                "update agent_scope_session_state set"
                    + " payload=jsonb_set(payload::jsonb,'{value,changed}', '\"tampered\"'::jsonb)::text where"
                    + " session_id=?",
                l.sessionId());
        assertThatThrownBy(() -> s.get(u, k, "agent_state", AgentState.class))
                .isInstanceOf(RuntimeException.class);
        jdbc.update(
                "update agent_scope_session_state set expires_at=clock_timestamp()-interval '1"
                    + " second' where session_id=?",
                l.sessionId());
        assertThatThrownBy(() -> s.get(u, k, "agent_state", AgentState.class))
                .hasMessage("AGENT_SCOPE_CONTENT_EXPIRED");
    }

    @Test
    void nativeRemoteFilesystemUsesOnlyTheVirtualWorkspaceAndCanRecreateDeletedFiles() {
        var l = session();
        var fs = new RemoteFilesystem(workspace(l), List.of("workspace"));
        var rc =
                RuntimeContext.builder()
                        .userId(l.key().userKey())
                        .sessionId(l.key().sessionKey())
                        .build();
        assertThat(fs.write(rc, "/workspace/notes/a.txt", "hello").isSuccess()).isTrue();
        assertThat(fs.exists(rc, "/workspace/notes/a.txt")).isTrue();
        assertThat(fs.read(rc, "/workspace/notes/a.txt", 0, 10).isSuccess()).isTrue();
        fs.delete(rc, "/workspace/notes/a.txt");
        assertThat(fs.exists(rc, "/workspace/notes/a.txt")).isFalse();
        assertThat(fs.write(rc, "/workspace/notes/a.txt", "again").isSuccess()).isTrue();
        assertThatThrownBy(() -> fs.write(rc, "/etc/passwd", "bad"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void workspacePersistsWithNamespacePathAndQuotaGuards() {
        var l = session();
        var w = workspace(l);
        var ns = List.of("workspace");
        assertThat(w.putIfVersion(ns, "notes/a.txt", Map.of("content", "hello"), 0)).isTrue();
        assertThat(w.get(ns, "notes/a.txt").value()).containsEntry("content", "hello");
        assertThatThrownBy(() -> w.putIfVersion(ns, "notes/a.txt", Map.of("content", "lost"), 0))
                .isInstanceOf(AgentSessionConflictException.class);
        assertThat(w.search(ns, 10, 0)).hasSize(1);
        for (String path : List.of("../secret", "/etc/passwd", "a/../b", "a\\b", "a\u0000b")) {
            assertThatThrownBy(() -> w.put(ns, path, Map.of()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> w.search(List.of("other"), 10, 0))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> w.put(ns, "large", Map.of("content", "x".repeat(65536))))
                .hasMessage("AGENT_SCOPE_ENTRY_QUOTA_EXCEEDED");
        w.put(ns, "first", Map.of("content", "x".repeat(45000)));
        w.put(ns, "second", Map.of("content", "x".repeat(45000)));
        assertThatThrownBy(() -> w.put(ns, "third", Map.of("content", "x".repeat(45000))))
                .hasMessage("AGENT_SCOPE_SESSION_QUOTA_EXCEEDED");
        w.delete(ns, "notes/a.txt");
        assertThat(w.get(ns, "notes/a.txt")).isNull();
    }
}
