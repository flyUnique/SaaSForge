package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.saasforge.agent.adapter.persistence.mybatis.session.AgentSessionSourceMapper;
import io.saasforge.agent.adapter.persistence.mybatis.session.MybatisAgentSessionSourcePolicy;
import io.saasforge.agent.application.runtime.AgentMessageSourceValidator;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.application.thread.AgentConversationQueryService;
import io.saasforge.agent.application.thread.AgentConversationViews;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.payload.AgentPayloadException;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.AdditionalAnswers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

class AgentConversationSnapshotPostgresTest extends AgentScopeRuntimeFixture {
    @Autowired AgentConversationQueryService conversations;
    @Autowired AgentSessionSourceMapper dependencies;
    @Autowired AgentThreadService threadService;

    @Test
    void snapshotCorrelatesTheUserInputAndObservesActualModelProgressInItsCursor() {
        assertThat(jdbc.queryForObject("select to_regclass('idx_agent_run_conversation_input')::text",
                String.class)).isEqualTo("idx_agent_run_conversation_input");
        var invocation = invocation(5);
        var run = invocation.run();
        var viewer = viewer(invocation);
        var initial = conversations.snapshot(viewer, run.threadId(), 0L, 20);
        assertThat(initial.head().latestRun().status()).isEqualTo(AgentRunStatus.QUEUED);
        assertThat(initial.messages()).singleElement().satisfies(message -> {
            assertThat(message.summary().runId()).isNull();
            assertThat(message.content().path("text").asText()).isEqualTo("Question");
        });
        assertThat(initial.runs()).extracting(AgentConversationViews.Turn::inputMessageId)
                .containsExactly(run.inputMessageId());
        assertThat(initial.head().cursor()).isEqualTo(conversations.head(viewer, run.threadId()).cursor());
        assertThat(initial.head().approvalReadAllowed()).isFalse();
        var approvalViewer = new SecurityContext(viewer.tenantContext(), viewer.appContext(), viewer.actor(),
                Set.of(), Set.of("agent:run:read", "agent:approval:read"),
                List.of(new SecurityDataScope("agent:run", DataScopeType.ALL, null),
                        new SecurityDataScope("agent:approval", DataScopeType.ALL, null)),
                viewer.traceId()).withSessionId(viewer.sessionId());
        var withApproval = conversations.head(approvalViewer, run.threadId());
        assertThat(withApproval.approvalReadAllowed()).isTrue();
        assertThat(withApproval.cursor()).isNotEqualTo(initial.head().cursor());

        assertThat(runs.updateIfVersionMatches(run.start(9001L, Instant.now()), run.versionNo())).isTrue();
        steps.insert(AgentRunStep.pending(IDS.incrementAndGet(), run.scope(), run.id(), 1,
                        AgentRunStepType.MODEL, "conversation-observation", Instant.now()).start(Instant.now()));
        var next = conversations.head(viewer, run.threadId());
        assertThat(next.cursor()).isNotEqualTo(initial.head().cursor());
        assertThat(next.lastMessageSequence()).isEqualTo(initial.head().lastMessageSequence());
        assertThat(next.latestRun().phase()).isEqualTo(AgentRunStepType.MODEL);
        var otherApp = invocation(5).securityContext().appContext();
        var viewerFromOtherApp = viewer(invocation, otherApp);
        assertThat(viewerFromOtherApp.tenantId()).isEqualTo(viewer.tenantId());
        assertThat(viewerFromOtherApp.appId()).isNotEqualTo(viewer.appId());
        assertThatThrownBy(() -> conversations.snapshot(viewerFromOtherApp, run.threadId(), 0L, 20))
                .isInstanceOf(AgentMetadataNotFoundException.class);
    }

    @Test
    void continuationStatusIsScopedToTheOwnerReleaseThreadAppAndTenant() {
        var invocation = invocation(5);
        var key = invocation.lease().key();
        var other = invocation(5).lease().key();
        var scope = key.scope();
        assertThat(scope.sourceAppId()).isNotEqualTo(other.scope().sourceAppId());
        assertThat(scope.tenantId()).isNotEqualTo(other.scope().tenantId());
        assertThat(leases.findContinuationStatus(key)).hasValueSatisfying(status -> {
            assertThat(status.executionBlocked()).isFalse();
            assertThat(status.invalidated()).isFalse();
            assertThat(status.directoryUnavailable()).isFalse();
        });

        assertThat(dependencies.invalidate(key)).isOne();
        var head = conversations.head(viewer(invocation), key.threadId());
        assertThat(head.continuationBlockCode()).isEqualTo("AGENT_SESSION_SOURCE_UNAVAILABLE");
        assertThat(head.assistantSourceUnavailable()).isTrue();
        assertThat(leases.findContinuationStatus(other)).hasValueSatisfying(status -> {
            assertThat(status.executionBlocked()).isFalse();
            assertThat(status.invalidated()).isFalse();
        });
        var wrongApp = new AgentRuntimeScope(scope.tenantId(), other.scope().sourceAppId());
        var wrongTenant = new AgentRuntimeScope(other.scope().tenantId(), scope.sourceAppId());
        var type = key.principalType();
        var owner = key.principalId();
        var thread = key.threadId();
        var release = key.agentReleaseId();
        for (var outside : List.of(
                new AgentSessionKey(wrongApp, type, owner, thread, release),
                new AgentSessionKey(wrongTenant, type, owner, thread, release),
                new AgentSessionKey(scope, PrincipalType.CUSTOMER, owner, thread, release),
                new AgentSessionKey(scope, type, owner + 1, thread, release),
                new AgentSessionKey(scope, type, owner, other.threadId(), release),
                new AgentSessionKey(scope, type, owner, thread, other.agentReleaseId()))) {
            assertThat(leases.findContinuationStatus(outside)).isEmpty();
        }
    }

    @Test
    void historicalPagesKeepUserContentButSuppressAssistantContentOnSourceInvalidation() {
        var invocation = invocation(5);
        var run = invocation.run();
        var thread = threads.findById(run.scope(), run.threadId()).orElseThrow();
        var sequence = appendAssistantAnswer(invocation);
        leases.blockExecution(AgentSessionKey.forThread(thread), run.id(), "AGENT_RUN_CANCELLED");
        var visible = conversations.snapshot(viewer(invocation), thread.id(), 0L, 1);
        assertThat(visible.head().continuationBlockCode()).isEqualTo("AGENT_SESSION_EXECUTION_BLOCKED");
        assertThat(visible.head().assistantSourceUnavailable()).isFalse();
        assertThat(visible.nextBeforeSequenceExclusive()).isEqualTo((long) sequence);
        assertThat(visible.messages()).singleElement().satisfies(item ->
                assertThat(item.content().path("text").asText()).isEqualTo("source-bound answer"));
        jdbc.update("update agent_scope_session set invalidated_at=clock_timestamp() where id=?",
                invocation.lease().sessionId());

        var hidden = conversations.snapshot(viewer(invocation), thread.id(), 0L, 1);
        assertThat(hidden.head().continuationBlockCode()).isEqualTo("AGENT_SESSION_EXECUTION_BLOCKED");
        assertThat(hidden.head().assistantSourceUnavailable()).isTrue();
        assertThat(hidden.head().cursor()).isNotEqualTo(visible.head().cursor());
        assertThat(hidden.assistantContentUnavailable()).isTrue();
        assertThat(hidden.messages()).singleElement().satisfies(item -> {
            assertThat(item.summary().contentAvailable()).isFalse();
            assertThat(item.content()).isNull();
        });
        var older = conversations.snapshot(viewer(invocation), thread.id(), hidden.nextBeforeSequenceExclusive(), 1);
        assertThat(older.messages()).singleElement().satisfies(item ->
                assertThat(item.content().path("text").asText()).isEqualTo("Question"));
    }

    @Test
    void olderMessageWithInvalidDigestDoesNotBlockTheNextPageAndStillFailsWhenRequested() {
        var invocation = invocation(5);
        var run = invocation.run();
        var sequence = appendAssistantAnswer(invocation);
        assertThat(jdbc.update("""
                update agent_message set content_digest = repeat('a', 64)
                where tenant_id = ? and source_app_id = ? and thread_id = ? and id = ?
                """, run.scope().tenantId(), run.scope().sourceAppId(), run.threadId(), run.inputMessageId())).isOne();

        var current = conversations.snapshot(viewer(invocation), run.threadId(), 0L, 1);
        assertThat(current.messages()).singleElement().satisfies(item ->
                assertThat(item.content().path("text").asText()).isEqualTo("source-bound answer"));
        assertThat(current.nextBeforeSequenceExclusive()).isEqualTo((long) sequence);
        assertThatThrownBy(() -> conversations.snapshot(viewer(invocation), run.threadId(),
                current.nextBeforeSequenceExclusive(), 1)).isInstanceOf(AgentPayloadException.class);
    }

    @Test
    void historyRevalidatesEveryInputSourceWithoutReadingTheOriginalBodies() {
        var invocation = invocation(5);
        var key = invocation.lease().key();
        var context = viewer(invocation);
        var reads = Mockito.mock(AgentMessageRepository.class, AdditionalAnswers.delegatesTo(messages));
        var clock = Clock.systemUTC();
        var policy = new MybatisAgentSessionSourcePolicy(dependencies, leases,
                List.of(new AgentMessageSourceValidator(reads, clock)), new TransactionTemplate(transactionManager),
                IDS::incrementAndGet, clock);
        var first = messages.findById(key.scope(), invocation.run().inputMessageId()).orElseThrow();
        var second = appendMessage(invocation, AgentMessageRole.USER);
        var third = appendMessage(invocation, AgentMessageRole.USER);
        var sources = List.of(first, second, third).stream()
                .map(row -> new AgentSourceReference("AGENT_MESSAGE", row.id(), row.contentFingerprint().digest(),
                        row.retentionExpiresAt()))
                .toList();
        policy.register(invocation, sources);
        Mockito.clearInvocations(reads);
        policy.requireReadable(context, key);
        Mockito.verify(reads).findInputSources(key, List.of(first.id(), second.id(), third.id()));
        Mockito.verifyNoMoreInteractions(reads);
        assertThat(jdbc.update("""
                update agent_message set content_digest = repeat('b', 64)
                where tenant_id = ? and source_app_id = ? and thread_id = ? and id = ?
                """, key.scope().tenantId(), key.scope().sourceAppId(), key.threadId(), second.id())).isOne();
        assertThatThrownBy(() -> policy.requireReadable(context, key))
                .isInstanceOf(AgentRuntimePolicyException.class);
        assertThat(leases.isInvalidated(key)).isFalse();
        assertThatThrownBy(() -> policy.withAccessible(context, key, () -> {
            throw new AssertionError("changed source must block the protected read");
        })).isInstanceOf(AgentRuntimePolicyException.class);
        assertThat(leases.isInvalidated(key)).isTrue();
    }

    @Test
    void messageReadsStayWithinTheSameAppTenantThreadAndOwner() {
        var invocation = invocation(5);
        var key = invocation.lease().key();
        var scope = key.scope();
        var thread = key.threadId();
        var id = invocation.run().inputMessageId();
        var other = invocation(5).lease().key();
        var answer = appendMessage(invocation, AgentMessageRole.ASSISTANT);
        var ids = List.of(id, answer.id());
        var now = Instant.now();
        assertThat(messages.findAvailableContents(scope, thread, ids, now, true))
                .containsOnlyKeys(id, answer.id());
        assertThat(messages.findAvailableContents(scope, thread, ids, now, false)).containsOnlyKeys(id);
        assertThat(messages.findInputSources(key, ids))
                .extracting(AgentMessageRepository.InputSource::messageId).containsExactly(id);
        assertThat(threadService.getMessage(viewer(invocation), thread, answer.id()).content().path("text").asText())
                .isEqualTo("source-bound answer");
        for (var different : List.of(
                new AgentRuntimeScope(scope.tenantId(), other.scope().sourceAppId()),
                new AgentRuntimeScope(other.scope().tenantId(), scope.sourceAppId()))) {
            var differentKey = new AgentSessionKey(different, key.principalType(), key.principalId(),
                    thread, key.agentReleaseId());
            assertThat(messages.findSummaryById(different, thread, id)).isEmpty();
            assertThat(messages.findAvailableContents(different, thread, ids, now, true)).isEmpty();
            assertThat(messages.findInputSources(differentKey, ids)).isEmpty();
        }
        assertThat(messages.findSummaryById(scope, other.threadId(), id)).isEmpty();
        assertThat(messages.findAvailableContents(scope, other.threadId(), ids, now, true)).isEmpty();
        var otherThread = new AgentSessionKey(scope, key.principalType(), key.principalId(),
                other.threadId(), key.agentReleaseId());
        var otherOwner = new AgentSessionKey(scope, key.principalType(), key.principalId() + 1,
                thread, key.agentReleaseId());
        assertThat(messages.findInputSources(otherThread, ids)).isEmpty();
        assertThat(messages.findInputSources(otherOwner, ids)).isEmpty();
    }

    @Test
    void inputExpiryRedactionAndConflictingSourceVersionsFailClosed() {
        var invocation = invocation(5);
        var key = invocation.lease().key();
        var id = invocation.run().inputMessageId();
        var input = messages.findById(key.scope(), id).orElseThrow();
        var expiry = input.retentionExpiresAt();
        var valid = new AgentSourceReference("AGENT_MESSAGE", id, input.contentFingerprint().digest(),
                expiry.plusSeconds(1));
        var changed = new AgentSourceReference("AGENT_MESSAGE", id, "different-version", expiry.plusSeconds(1));
        var before = expiry.minusSeconds(1);
        var validator = new AgentMessageSourceValidator(messages, Clock.fixed(before, ZoneOffset.UTC));
        validator.requireAccessible(viewer(invocation), key, valid);
        assertThatThrownBy(() -> validator.requireAllAccessible(viewer(invocation), key, List.of(changed, valid)))
                .isInstanceOf(AgentRuntimePolicyException.class);
        var atExpiry = new AgentMessageSourceValidator(messages, Clock.fixed(expiry, ZoneOffset.UTC));
        assertThatThrownBy(() -> atExpiry.requireAccessible(viewer(invocation), key, valid))
                .isInstanceOf(AgentRuntimePolicyException.class);
        assertThat(messages.findAvailableContents(key.scope(), key.threadId(), List.of(id), expiry, true)).isEmpty();
        assertThat(jdbc.update("""
                update agent_message set content_payload = null, content_redacted_at = content_retention_expires_at
                where tenant_id = ? and source_app_id = ? and thread_id = ? and id = ?
                """, key.scope().tenantId(), key.scope().sourceAppId(), key.threadId(), id)).isOne();
        assertThat(messages.findAvailableContents(key.scope(), key.threadId(), List.of(id), before, true)).isEmpty();
        assertThatThrownBy(() -> validator.requireAccessible(viewer(invocation), key, valid))
                .isInstanceOf(AgentRuntimePolicyException.class);
        assertThatThrownBy(() -> threadService.getMessage(viewer(invocation), key.threadId(), id))
                .isInstanceOfSatisfying(ApplicationException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("AGENT_PAYLOAD_REDACTED"));
    }

    private int appendAssistantAnswer(AgentScopeInvocation invocation) {
        return appendMessage(invocation, AgentMessageRole.ASSISTANT).messageSequence();
    }

    private AgentMessage appendMessage(AgentScopeInvocation invocation, AgentMessageRole role) {
        var run = invocation.run();
        var thread = threads.findById(run.scope(), run.threadId()).orElseThrow();
        var now = Instant.now();
        var id = IDS.incrementAndGet();
        boolean assistant = role == AgentMessageRole.ASSISTANT;
        var content = JsonNodeFactory.instance.objectNode().put("text", assistant ? "source-bound answer" : "question " + id);
        var payload = AgentPayloadContexts.messageContent(run.scope(), id);
        var sequence = threads.advanceMessageSequence(run.scope(), thread.id(), thread.versionNo(),
                thread.lastMessageSequence(), now).orElseThrow().messageSequence();
        var message = AgentMessage.create(id, run.scope(), thread.id(), assistant ? run.id() : null, sequence, role,
                AgentDataClassification.CONFIDENTIAL, payloadCodec.encode(payload, content),
                payloadCodec.fingerprint(payload, content), assistant ? "Answer" : "Question", now.plusSeconds(600),
                assistant ? PrincipalType.SYSTEM : PrincipalType.SYS_USER,
                assistant ? null : thread.creatorPrincipalId(), now);
        messages.insert(message);
        return message;
    }

    private static SecurityContext viewer(AgentScopeInvocation invocation) {
        return viewer(invocation, invocation.securityContext().appContext());
    }

    private static SecurityContext viewer(AgentScopeInvocation invocation, AppContext app) {
        var context = invocation.securityContext();
        return new SecurityContext(context.tenantContext(), app, context.actor(), Set.of(),
                Set.of("agent:run:read"), List.of(new SecurityDataScope("agent:run", DataScopeType.ALL, null)),
                context.traceId()).withSessionId(context.sessionId());
    }
}
