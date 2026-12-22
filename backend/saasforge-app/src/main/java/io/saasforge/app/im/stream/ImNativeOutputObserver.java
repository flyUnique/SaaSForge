package io.saasforge.app.im.stream;

import io.saasforge.agent.core.run.AgentOutputEvent;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.runtime.AgentProvisionalOutputObserver;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImContentCodec;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;

/** Atomic IM projection of the native display answer, before canonical acceptance. */
public final class ImNativeOutputObserver implements AgentProvisionalOutputObserver {
    private final JdbcTemplate jdbc;
    private final ImUiQueries queries;
    private final ImIdentityPort identities;
    private final ImApplicationPolicy policy;
    private final ImAccess access;
    private final ImContentCodec payloads;
    private final Clock clock;

    public ImNativeOutputObserver(
            JdbcTemplate jdbc,
            ImUiQueries queries,
            ImIdentityPort identities,
            ImApplicationPolicy policy,
            ImAccess access,
            ImContentCodec payloads,
            Clock clock) {
        this.jdbc = jdbc;
        this.queries = queries;
        this.identities = identities;
        this.policy = policy;
        this.access = access;
        this.payloads = payloads;
        this.clock = clock;
    }

    @Override
    public void persisted(
            AgentScopeInvocation invocation, AgentOutputEvent event, Instant expiresAt) {
        ImRules.require(
                TransactionSynchronizationManager.isActualTransactionActive(),
                "IM_OUTPUT_TRANSACTION_REQUIRED");
        var run = invocation.run();
        var scope = new ImScope(run.scope().tenantId(), run.scope().sourceAppId());
        var dispatch = queries.dispatchByRun(scope, run.id());
        if (dispatch == null) return;
        var current =
                identities.validate(
                        new ImExecutionIdentity(
                                dispatch.identityReference(),
                                scope,
                                dispatch.requestedBy(),
                                dispatch.sessionId()));
        invocation.requireCurrentIdentity(current);
        policy.requireSend(current);
        access.member(ImActor.from(current), dispatch.conversationId());
        ImRules.require(
                event.runId().equals(run.id())
                        && event.kind() == AgentOutputEvent.Kind.ANSWER_DELTA
                        && event.sequence() == 1,
                "IM_OUTPUT_IDENTITY_INVALID");
        String[] identity = event.attemptId().split(":");
        Long modelInvocation = Long.valueOf(identity[0]);
        int attempt = Integer.parseInt(identity[1]);
        var now = clock.instant();
        ImRules.require(expiresAt.isAfter(now), "IM_OUTPUT_EXPIRED");
        // The caller holds session -> Run locks. No conversation lock or network is taken here;
        // attempt and cursor writes join the same transaction as the native durable output.
        int inserted =
                jdbc.update(
                        """
insert into im_stream_attempt(tenant_id,source_app_id,conversation_id,run_id,step_id,invocation_id,
attempt_no,status,started_at,first_text_at,body_expires_at) values(?,?,?,?,?,?,?,'ACTIVE',?,?,?)
on conflict(tenant_id,source_app_id,invocation_id,attempt_no) do nothing
""",
                        scope.tenantId(),
                        scope.sourceAppId(),
                        dispatch.conversationId(),
                        run.id(),
                        event.observationId(),
                        modelInvocation,
                        attempt,
                        Timestamp.from(run.startedAt()),
                        null, // Buffered native output is not a measured first-token timestamp.
                        Timestamp.from(expiresAt));
        ImRules.require(inserted == 1, "IM_OUTPUT_ATTEMPT_CONFLICT");
        var pending = new java.util.ArrayList<ImEventBatchWriter.Event>();
        append(pending, event, modelInvocation, attempt, "STREAM_STARTED", 0, null, expiresAt);
        long sequence = 0;
        for (int offset = 0; offset < event.text().length(); ) {
            int end = Math.min(offset + 1024, event.text().length());
            if (end < event.text().length()
                    && Character.isHighSurrogate(event.text().charAt(end - 1))) end--;
            String text = event.text().substring(offset, end);
            sequence++;
            String body =
                    payloads.encode(ImContent.text("t:" + text));
            append(
                    pending,
                    event,
                    modelInvocation,
                    attempt,
                    "STREAM_DELTA",
                    sequence,
                    body,
                    expiresAt);
            offset = end;
        }
        jdbc.update(
                """
update im_stream_attempt set status='VALIDATED',last_sequence=?,total_bytes=?
where tenant_id=? and source_app_id=? and invocation_id=? and attempt_no=? and status='ACTIVE'
""",
                sequence,
                event.text().getBytes(StandardCharsets.UTF_8).length,
                scope.tenantId(),
                scope.sourceAppId(),
                modelInvocation,
                attempt);
        append(pending, event, modelInvocation, attempt, "STREAM_VALIDATED", sequence, null, null);
        new ImEventBatchWriter(jdbc).append(scope, dispatch.conversationId(), pending);
    }

    private void append(
            java.util.List<ImEventBatchWriter.Event> pending,
            AgentOutputEvent event,
            Long invocation,
            int attempt,
            String kind,
            long sequence,
            String body,
            Instant expires) {
        pending.add(
                new ImEventBatchWriter.Event(
                        kind,
                        event.observationId(),
                        event.runId(),
                        clock.instant(),
                        invocation,
                        attempt,
                        sequence,
                        body,
                        expires));
    }
}
