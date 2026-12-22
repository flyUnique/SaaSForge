package io.saasforge.app.im.stream;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImContentCodec;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Authorized replay uses current membership/assignment and reveals only unexpired provisional text.
 */
public final class ImEventService {
    @io.swagger.v3.oas.annotations.media.Schema(name = "ImStreamEvent")
    public record Event(
            Long cursor,
            String kind,
            Long referenceId,
            Long runId,
            String state,
            Long invocationId,
            Integer attemptNo,
            Long sequence,
            String text,
            String lifecycle,
            Instant occurredAt,
            Instant bodyExpiresAt,
            Long ttftMillis,
            String authority) {}

    @io.swagger.v3.oas.annotations.media.Schema(name = "ImEventPage")
    public record Page(List<Event> items, Long nextCursor, boolean hasMore) {
        public Page {
            items = List.copyOf(items);
        }
    }

    public record TextPreview(long cursor, String text) {
        @Override
        public String toString() { return "TextPreview[cursor=" + cursor + "]"; }
    }

    private record Row(Event event, String body) {
        @Override
        public String toString() {
            return "Row[cursor=" + (event == null ? null : event.cursor()) + "]";
        }
    }

    private final JdbcTemplate jdbc;
    private final ImApplicationPolicy policy;
    private final ImAccess access;
    private final ImIdentityPort identities;
    private final ImContentCodec payloads;
    private final ImMessageRepository messages;
    private final Clock clock;

    @FunctionalInterface
    public interface SourceAuthorization {
        void validate(SecurityContext context, ImScope scope, Long run, Long modelStep);
    }

    private final SourceAuthorization sources;

    public ImEventService(
            JdbcTemplate jdbc,
            ImApplicationPolicy policy,
            ImAccess access,
            ImIdentityPort identities,
            ImContentCodec payloads,
            ImMessageRepository messages,
            Clock clock) {
        this(jdbc, policy, access, identities, payloads, messages, clock, (c, s, r, m) -> {});
    }

    public ImEventService(
            JdbcTemplate jdbc,
            ImApplicationPolicy policy,
            ImAccess access,
            ImIdentityPort identities,
            ImContentCodec payloads,
            ImMessageRepository messages,
            Clock clock,
            SourceAuthorization sources) {
        this.sources = sources;
        this.jdbc = jdbc;
        this.policy = policy;
        this.access = access;
        this.identities = identities;
        this.payloads = payloads;
        this.messages = messages;
        this.clock = clock;
    }

    public ImExecutionIdentity capture(SecurityContext context, Long conversation) {
        var identity = identities.capture(context);
        authorize(identities.validate(identity), conversation);
        return identity;
    }

    public long head(SecurityContext context, Long conversation) {
        authorize(context, conversation);
        var scope = ImActor.from(context).scope();
        Long cursor = jdbc.queryForObject("""
                select cursor from im_event_cursor where tenant_id=? and source_app_id=? and conversation_id=?
                """, Long.class, scope.tenantId(), scope.sourceAppId(), conversation);
        ImRules.require(cursor != null, "IM_STREAM_UNAVAILABLE");
        return cursor;
    }

    SecurityContext validate(ImExecutionIdentity identity, Long conversation) {
        var context = identities.validate(identity);
        authorize(context, conversation);
        return context;
    }

    public Page replay(ImExecutionIdentity identity, Long conversation, long after, int limit) {
        return replay(identities.validate(identity), conversation, after, limit);
    }

    /** Reads the same authorized visible text projected to AG-UI, for one exact Run. */
    public TextPreview latestText(SecurityContext context, Long conversation, Long run, long after) {
        authorize(context, conversation);
        ImScope scope = ImActor.from(context).scope();
        Long cursor = jdbc.queryForObject("""
                select max(cursor) from im_event where tenant_id=? and source_app_id=? and conversation_id=?
                    and run_id=? and kind='STREAM_DELTA' and cursor>?
                """, Long.class, scope.tenantId(), scope.sourceAppId(), conversation, run, after);
        if (cursor == null) { return null; }
        // A native output batch contains at most 64 adjacent deltas for one attempt.
        var events = replay(context, conversation, Math.max(0, cursor - 64), 64).items();
        Event tail = events.stream().filter(event -> cursor.equals(event.cursor())).findFirst().orElse(null);
        if (tail == null || tail.text() == null || tail.sequence() == null
                || tail.invocationId() == null || tail.attemptNo() == null) {
            return null;
        }
        var text = new StringBuilder();
        long sequence = 0;
        for (Event event : events) {
            if (event.cursor() > cursor || !"STREAM_DELTA".equals(event.kind()) || !run.equals(event.runId())
                    || !tail.invocationId().equals(event.invocationId()) || !tail.attemptNo().equals(event.attemptNo())) {
                continue;
            }
            if (event.text() == null || event.sequence() == null || event.sequence() != sequence + 1) { return null; }
            sequence++;
            text.append(event.text());
        }
        return sequence == tail.sequence() ? new TextPreview(cursor, text.toString()) : null;
    }

    public Page replay(SecurityContext context, Long conversation, long after, int limit) {
        ImRules.require(after >= 0, "IM_INVALID_CURSOR");
        limit = ImRules.limit(limit);
        boolean handler = authorize(context, conversation);
        ImActor actor = ImActor.from(context);
        Instant now = clock.instant();
        var rows =
                jdbc.query(
                        """
select e.tenant_id,e.source_app_id,e.conversation_id,e.cursor,e.kind,e.reference_id,e.run_id,e.state,
    e.occurred_at,e.invocation_id,e.attempt_no,
    case when e.kind='MODE' then v.mode || ':' || coalesce(cast(v.handler_id as text),'null') else null end as authority,
    case when e.kind='MESSAGE' then m.sequence_no else e.sequence_no end as sequence_no,e.body_expires_at,
    case when i.status='FAILED' or i.attempt_count<>e.attempt_no or s.status='ABORTED' then 'ABORTED'
        when c.run_id is not null then 'CANONICAL' else s.status end as lifecycle,
    case when s.first_text_at is null then null else greatest(0,cast(extract(epoch from(s.first_text_at-s.started_at))*1000 as bigint)) end as ttft,
    case when c.run_id is null and e.body_expires_at>? and s.status in ('ACTIVE','VALIDATED') and i.status<>'FAILED' and i.attempt_count=e.attempt_no
        and not exists(select 1 from agent_run r where r.tenant_id=e.tenant_id and r.source_app_id=e.source_app_id
            and r.id=e.run_id and r.status in ('FAILED','CANCEL_REQUESTED','CANCELLED','EXPIRED'))
        and not exists(select 1 from agent_message m where m.tenant_id=e.tenant_id and m.source_app_id=e.source_app_id
            and m.run_id=e.run_id and m.role='ASSISTANT' and (m.content_redacted_at is not null or m.content_retention_expires_at<=?))
        then e.body else null end as readable_body
from im_event e join im_conversation v on v.tenant_id=e.tenant_id and v.source_app_id=e.source_app_id
    and v.id=e.conversation_id
left join im_message m on e.kind='MESSAGE' and m.tenant_id=e.tenant_id
    and m.source_app_id=e.source_app_id and m.conversation_id=e.conversation_id and m.id=e.reference_id
left join im_stream_attempt s on s.tenant_id=e.tenant_id and s.source_app_id=e.source_app_id
    and s.invocation_id=e.invocation_id and s.attempt_no=e.attempt_no
left join ai_invocation i on i.tenant_id=e.tenant_id and i.source_app_id=e.source_app_id and i.id=e.invocation_id
left join im_canonical_stream_run c on c.tenant_id=e.tenant_id and c.source_app_id=e.source_app_id
    and c.conversation_id=e.conversation_id and c.run_id=e.run_id
where e.tenant_id=? and e.source_app_id=? and e.conversation_id=? and e.cursor>?
order by e.cursor limit ?
""",
                        (r, n) ->
                                new Row(
                                        new Event(
                                                r.getLong("cursor"),
                                                r.getString("kind"),
                                                (Long) r.getObject("reference_id"),
                                                (Long) r.getObject("run_id"),
                                                r.getString("state"),
                                                (Long) r.getObject("invocation_id"),
                                                (Integer) r.getObject("attempt_no"),
                                                (Long) r.getObject("sequence_no"),
                                                null,
                                                r.getString("lifecycle"),
                                                r.getTimestamp("occurred_at").toInstant(),
                                                instant(r.getTimestamp("body_expires_at")),
                                                (Long) r.getObject("ttft"),
                                                r.getString("authority")),
                                        r.getString("readable_body")),
                        Timestamp.from(now),
                        Timestamp.from(now),
                        actor.scope().tenantId(),
                        actor.scope().sourceAppId(),
                        conversation,
                        after,
                        limit + 1);
        boolean more = rows.size() > limit;
        if (more) {
            rows = rows.subList(0, limit);
        }
        long cursor = after;
        var result = new ArrayList<Event>();
        for (Row row : rows) {
            Event e = row.event();
            cursor = e.cursor();
            if (!visible(actor, conversation, handler, e)) {
                continue;
            }
            boolean sourceReadable = true;
            if (row.body() != null) {
                try {
                    sources.validate(context, actor.scope(), e.runId(), e.referenceId());
                } catch (io.saasforge.agent.application.runtime.AgentRuntimePolicyException denied) {
                    sourceReadable = false;
                }
            }
            String text =
                    row.body() == null || !sourceReadable
                            ? null
                            : payloads.decode(row.body())
                                    .parts()
                                    .getFirst()
                                    .text()
                                    .substring(2);
            result.add(
                    new Event(
                            e.cursor(),
                            e.kind(),
                            e.referenceId(),
                            e.runId(),
                            e.state(),
                            e.invocationId(),
                            e.attemptNo(),
                            e.sequence(),
                            text,
                            !sourceReadable
                                    ? "SOURCE_UNAVAILABLE"
                                    : e.bodyExpiresAt() != null && !e.bodyExpiresAt().isAfter(now)
                                            ? "EXPIRED"
                                            : e.lifecycle(),
                            e.occurredAt(),
                            e.bodyExpiresAt(),
                            e.ttftMillis(),
                            e.authority()));
        }
        return new Page(result, cursor, more);
    }

    private boolean authorize(SecurityContext context, Long conversation) {
        policy.require(context, "im:conversation:read");
        ImRules.require(context.hasDataScope("im", DataScopeType.ALL), "IM_PERMISSION_DENIED");
        return access.handler(context, access.member(ImActor.from(context), conversation));
    }

    private boolean visible(ImActor actor, Long conversation, boolean handler, Event event) {
        ImScope scope = actor.scope();
        if ("MODE".equals(event.kind())) {
            return true;
        }
        if ("MESSAGE".equals(event.kind())) {
            var message = messages.findMessage(scope, event.referenceId());
            return message != null
                    && message.conversationId().equals(conversation)
                    && access.visible(message, actor.principalId(), handler);
        }
        if ("ACTION".equals(event.kind())) {
            return handler
                    || count(
                                    "select count(*) from im_action where tenant_id=? and"
                                        + " source_app_id=? and conversation_id=? and id=? and"
                                        + " subject_id=?",
                                    scope.tenantId(),
                                    scope.sourceAppId(),
                                    conversation,
                                    event.referenceId(),
                                    actor.principalId())
                            > 0;
        }
        if ("DELIVERY".equals(event.kind())) {
            return handler
                    || count(
                                    "select count(*) from im_delivery v join im_dispatch d on"
                                        + " d.tenant_id=v.tenant_id and"
                                        + " d.source_app_id=v.source_app_id and d.id=v.dispatch_id"
                                        + " where v.tenant_id=? and v.source_app_id=? and"
                                        + " v.conversation_id=? and v.id=? and d.requested_by=?",
                                    scope.tenantId(),
                                    scope.sourceAppId(),
                                    conversation,
                                    event.referenceId(),
                                    actor.principalId())
                            > 0;
        }
        if (handler) {
            return true;
        }
        // Held drafts are visible only to the currently assigned HUMAN. Queue metadata remains
        // sender-visible.
        String mode = event.kind().startsWith("STREAM_") ? " and c.mode='BOT'" : "";
        return count(
                        "select count(*) from im_dispatch d join im_conversation c on"
                            + " c.tenant_id=d.tenant_id and c.source_app_id=d.source_app_id and"
                            + " c.id=d.conversation_id where d.tenant_id=? and d.source_app_id=?"
                            + " and d.conversation_id=? and d.requested_by=? and "
                                + ("QUEUE".equals(event.kind()) ? "d.id=?" : "d.run_id=?")
                                + mode,
                        scope.tenantId(),
                        scope.sourceAppId(),
                        conversation,
                        actor.principalId(),
                        "QUEUE".equals(event.kind()) ? event.referenceId() : event.runId())
                > 0;
    }

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

}
