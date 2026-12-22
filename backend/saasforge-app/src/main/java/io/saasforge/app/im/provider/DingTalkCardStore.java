package io.saasforge.app.im.provider;

import io.saasforge.app.im.provider.device.DingTalkCardProtocol;
import io.saasforge.app.im.provider.device.DingTalkCardProtocol.Operation;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImDeliveryPort.Delivery;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

final class DingTalkCardStore {
    enum State { NEW, ACTIVE, FALLBACK, FINALIZED, FAILED, UNKNOWN }

    record Route(ImScope scope, Long dispatch, Long run, Long conversation, Long input, Long channel,
                 String group, Long binding, Long user, Long session, String identityReference,
                 long channelVersion, long secretGeneration, String template, String runStatus, String mode,
                 boolean currentDispatch, boolean complete, boolean hasDelivery) {
        ImExecutionIdentity identity() { return new ImExecutionIdentity(identityReference, scope, user, session); }
        @Override public String toString() { return "DingTalkCardRoute[dispatch=" + dispatch + "]"; }
    }

    record Card(UUID track, State state, long channelVersion, long secretGeneration,
                String projection, String receipt, String resultCode, UUID attempt, Instant dueAt, Instant leaseUntil) {
        boolean sameConnection(Route route) {
            return channelVersion == route.channelVersion() && secretGeneration == route.secretGeneration();
        }

        @Override public String toString() { return "DingTalkCard[state=" + state + "]"; }
    }

    record Claim(Route route, UUID track, UUID attempt, Operation operation, String projection, Instant until) { }

    private static final Duration LEASE = Duration.ofSeconds(35);
    private static final Duration LIFETIME = Duration.ofHours(24);
    private static final Duration RETRY_DELAY = Duration.ofSeconds(5);
    private static final String ROUTE = """
            select d.tenant_id,d.source_app_id,d.id as dispatch_id,d.run_id,d.conversation_id,d.message_id,
                   c.channel_id,a.group_id,d.external_binding_id,d.requested_by,d.session_id,d.identity_reference,
                   ch.version,p.secret_generation,p.settings->>'card_template_id' as template,r.status as run_status,c.mode,
                   coalesce(c.active_dispatch_id=d.id and d.state='ACTIVE',false) as current_dispatch,
                   d.state='COMPLETE' as complete,
                   exists (select 1 from im_delivery delivery where delivery.tenant_id=d.tenant_id
                       and delivery.source_app_id=d.source_app_id and delivery.dispatch_id=d.id) as has_delivery
            from im_dispatch d
            join im_conversation c on c.tenant_id=d.tenant_id and c.source_app_id=d.source_app_id and c.id=d.conversation_id
            join im_channel ch on ch.tenant_id=d.tenant_id and ch.source_app_id=d.source_app_id and ch.id=c.channel_id
                and ch.type='PROVIDER' and ch.status='ACTIVE'
            join im_provider_channel p on p.tenant_id=d.tenant_id and p.source_app_id=d.source_app_id and p.channel_id=c.channel_id
                and p.provider_code='dingtalk' and p.transport_mode='STREAM'
            join im_provider_reply_address a on a.tenant_id=d.tenant_id and a.source_app_id=d.source_app_id
                and a.channel_id=c.channel_id and a.input_message_id=d.message_id
                and (a.group_id is null or p.allowed_groups @> jsonb_build_array(a.group_id))
            join im_external_binding b on b.tenant_id=d.tenant_id and b.source_app_id=d.source_app_id and b.id=d.external_binding_id
                and b.channel_id=c.channel_id and b.status='ACTIVE' and b.principal_id=d.requested_by and b.session_id=d.session_id
            join im_participant member on member.tenant_id=d.tenant_id and member.source_app_id=d.source_app_id
                and member.conversation_id=c.id and member.principal_id=d.requested_by and member.active
            join agent_run r on r.tenant_id=d.tenant_id and r.source_app_id=d.source_app_id and r.id=d.run_id and r.thread_id=d.thread_id
            """;
    private static final String CARD_COLUMNS = """
            k.track_id,k.state,k.channel_version,k.secret_generation,k.last_projection,k.receipt,k.result_code,
            k.attempt_id,k.due_at,k.lease_until
            """;
    private static final RowMapper<Card> CARD_ROW = (row, n) -> new Card(row.getObject("track_id", UUID.class),
            State.valueOf(row.getString("state")), row.getLong("channel_version"), row.getLong("secret_generation"),
            row.getString("last_projection"), row.getString("receipt"), row.getString("result_code"),
            row.getObject("attempt_id", UUID.class), row.getTimestamp("due_at").toInstant(),
            row.getTimestamp("lease_until") == null ? null : row.getTimestamp("lease_until").toInstant());
    private static final RowMapper<Route> ROUTE_ROW = (row, n) -> new Route(
            new ImScope(row.getLong("tenant_id"), row.getLong("source_app_id")), row.getLong("dispatch_id"),
            row.getLong("run_id"), row.getLong("conversation_id"), row.getLong("message_id"), row.getLong("channel_id"),
            row.getString("group_id"), row.getLong("external_binding_id"), row.getLong("requested_by"),
            row.getLong("session_id"), row.getString("identity_reference"), row.getLong("version"),
            row.getLong("secret_generation"), row.getString("template"), row.getString("run_status"), row.getString("mode"),
            row.getBoolean("current_dispatch"), row.getBoolean("complete"), row.getBoolean("has_delivery"));

    private final JdbcTemplate jdbc;

    DingTalkCardStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    boolean eligibleDispatch(ImScope scope, Long dispatch) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from im_dispatch d
                    join im_conversation c on c.tenant_id=d.tenant_id and c.source_app_id=d.source_app_id and c.id=d.conversation_id
                    join im_provider_channel p on p.tenant_id=c.tenant_id and p.source_app_id=c.source_app_id and p.channel_id=c.channel_id
                    where d.tenant_id=? and d.source_app_id=? and d.id=? and c.mode='BOT'
                      and c.active_dispatch_id=d.id and p.provider_code='dingtalk' and p.transport_mode='STREAM'
                      and p.settings->>'card_template_id'<>'')
                """, Boolean.class, scope.tenantId(), scope.sourceAppId(), dispatch));
    }

    List<Route> recoveryCandidates(Instant now, long afterDispatch, int limit) {
        return jdbc.query(ROUTE + """
                left join im_provider_dingtalk_card k on k.tenant_id=d.tenant_id and k.source_app_id=d.source_app_id
                    and k.dispatch_id=d.id and k.run_id=d.run_id and k.conversation_id=c.id and k.channel_id=c.channel_id
                where c.mode='BOT' and p.settings->>'card_template_id'<>'' and d.id>?
                    and ((k.dispatch_id is null and d.state='ACTIVE' and c.active_dispatch_id=d.id
                          and d.created_at>? and r.status in ('QUEUED','RUNNING','WAITING_APPROVAL'))
                        or (k.state in ('NEW','ACTIVE') and k.due_at<=? and k.expires_at>? and k.attempt_id is null
                            and k.channel_version=ch.version and k.secret_generation=p.secret_generation
                            and ((d.state='ACTIVE' and c.active_dispatch_id=d.id and
                                  (k.state='NEW' and r.status in ('QUEUED','RUNNING','WAITING_APPROVAL')
                                  or r.status='WAITING_APPROVAL' and k.last_projection is distinct from 'PAUSED'
                                  or r.status in ('RUNNING','SUCCEEDED') and exists (
                                      select 1 from im_event e where e.tenant_id=d.tenant_id and e.source_app_id=d.source_app_id
                                          and e.conversation_id=c.id and e.run_id=d.run_id and e.kind='STREAM_DELTA'
                                          and e.body_expires_at>? and k.last_projection is distinct from
                                              ('TEXT:' || (select max(tail.cursor) from im_event tail
                                               where tail.tenant_id=d.tenant_id and tail.source_app_id=d.source_app_id
                                                   and tail.conversation_id=c.id and tail.run_id=d.run_id
                                                   and tail.kind='STREAM_DELTA')))))
                              or (k.state='ACTIVE' and d.state='COMPLETE' and r.status in ('SUCCEEDED','FAILED','CANCELLED','EXPIRED')
                                  and not exists (select 1 from im_delivery v where v.tenant_id=d.tenant_id
                                      and v.source_app_id=d.source_app_id and v.dispatch_id=d.id)))))
                    and not exists (select 1 from async_job j where j.execution_scope='APP'
                        and j.tenant_id=d.tenant_id and j.source_app_id=d.source_app_id
                        and j.job_type='IM_DINGTALK_CARD' and j.biz_type=j.job_type and j.biz_id=d.id::text
                        and j.status not in ('FAILED','TIMEOUT','SUCCEEDED'))
                order by d.id limit ?
                """, ROUTE_ROW, afterDispatch, timestamp(now.minus(LIFETIME)), timestamp(now),
                timestamp(now), timestamp(now), limit);
    }

    Route route(ImScope scope, Long dispatch) {
        return jdbc.query(ROUTE + " where d.tenant_id=? and d.source_app_id=? and d.id=?", ROUTE_ROW,
                scope.tenantId(), scope.sourceAppId(), dispatch).stream().findFirst().orElse(null);
    }

    Route route(Delivery delivery, Instant now) {
        var scope = delivery.scope();
        var claim = delivery.claim();
        return jdbc.query(ROUTE + """
                join im_delivery v on v.tenant_id=d.tenant_id and v.source_app_id=d.source_app_id
                    and v.dispatch_id=d.id and v.conversation_id=c.id and v.channel_id=c.channel_id
                join im_message m on m.tenant_id=d.tenant_id and m.source_app_id=d.source_app_id
                    and m.id=v.message_id and m.conversation_id=c.id and m.run_id=d.run_id and m.reply_to_id=d.message_id
                    and m.role='BOT' and m.recipient_id=d.requested_by and not m.draft
                join im_canonical_stream_run accepted on accepted.tenant_id=d.tenant_id and accepted.source_app_id=d.source_app_id
                    and accepted.conversation_id=c.id and accepted.run_id=d.run_id and accepted.message_id=m.id
                where d.tenant_id=? and d.source_app_id=? and v.id=? and d.conversation_id=? and c.channel_id=?
                    and v.message_id=? and d.requested_by=? and d.session_id=? and d.external_binding_id=?
                    and d.identity_reference=? and ch.version=? and v.delivery_key=?
                    and v.state='CLAIMED' and v.version=? and v.attempts=? and v.claim_token=? and v.claim_until>?
                    and (c.mode='BOT' or v.released_by is not null)
                """, ROUTE_ROW, scope.tenantId(), scope.sourceAppId(), claim.id(), delivery.conversationId(),
                delivery.channel().id(), delivery.messageId(), delivery.recipientId(), delivery.recipientSessionId(),
                delivery.externalBindingId(), delivery.identityReference(), delivery.channel().version(), delivery.deliveryKey(),
                claim.version(), claim.attempt(), claim.token(), timestamp(now)).stream().findFirst().orElse(null);
    }

    Card card(Route route) {
        return jdbc.query("select " + CARD_COLUMNS + """
                 from im_provider_dingtalk_card k where k.tenant_id=? and k.source_app_id=? and k.dispatch_id=?
                    and k.run_id=? and k.conversation_id=? and k.channel_id=?
                """, CARD_ROW, route.scope().tenantId(), route.scope().sourceAppId(), route.dispatch(),
                route.run(), route.conversation(), route.channel()).stream()
                .findFirst().orElse(null);
    }

    Card card(ImScope scope, Long dispatch) {
        return jdbc.query("select " + CARD_COLUMNS + """
                 from im_provider_dingtalk_card k where k.tenant_id=? and k.source_app_id=? and k.dispatch_id=?
                """, CARD_ROW, scope.tenantId(), scope.sourceAppId(), dispatch).stream().findFirst().orElse(null);
    }

    Card card(Delivery delivery) {
        var scope = delivery.scope();
        return jdbc.query("select " + CARD_COLUMNS + """
                 from im_provider_dingtalk_card k join im_delivery v on v.tenant_id=k.tenant_id
                     and v.source_app_id=k.source_app_id and v.dispatch_id=k.dispatch_id
                     and v.conversation_id=k.conversation_id and v.channel_id=k.channel_id
                 join im_message m on m.tenant_id=v.tenant_id and m.source_app_id=v.source_app_id and m.id=v.message_id
                     and m.run_id=k.run_id and m.role='BOT'
                 where v.tenant_id=? and v.source_app_id=? and v.id=? and v.conversation_id=? and v.channel_id=?
                     and v.message_id=? and v.delivery_key=?
                """, CARD_ROW, scope.tenantId(), scope.sourceAppId(), delivery.claim().id(), delivery.conversationId(),
                delivery.channel().id(), delivery.messageId(), delivery.deliveryKey()).stream().findFirst().orElse(null);
    }

    boolean lockTarget(Route route) {
        var scope = route.scope();
        // Follow the same conversation, channel, binding lock order as IM provider delivery.
        return !jdbc.queryForList("""
                select id from im_conversation where tenant_id=? and source_app_id=? and id=? for update
                """, Long.class, scope.tenantId(), scope.sourceAppId(), route.conversation()).isEmpty()
                && !jdbc.queryForList("""
                select id from im_channel where tenant_id=? and source_app_id=? and id=?
                    and type='PROVIDER' and status='ACTIVE' and version=? for share
                """, Long.class, scope.tenantId(), scope.sourceAppId(), route.channel(), route.channelVersion()).isEmpty()
                && !jdbc.queryForList("""
                select id from im_external_binding where tenant_id=? and source_app_id=? and id=? and channel_id=?
                    and status='ACTIVE' and principal_id=? and session_id=? for share
                """, Long.class, scope.tenantId(), scope.sourceAppId(), route.binding(), route.channel(), route.user(),
                route.session()).isEmpty();
    }

    Claim reserve(Route route, Card card, Operation operation, String projection, Instant now, Instant maxUntil) {
        ImScope scope = route.scope();
        if (card == null && operation == Operation.CREATE) {
            jdbc.update("""
                    insert into im_provider_dingtalk_card (tenant_id,source_app_id,dispatch_id,run_id,conversation_id,
                        channel_id,channel_version,secret_generation,track_id,state,expires_at,due_at)
                    values (?,?,?,?,?,?,?,?,?,'NEW',?,?)
                    on conflict (tenant_id,source_app_id,dispatch_id) do nothing
                    """, scope.tenantId(), scope.sourceAppId(), route.dispatch(), route.run(), route.conversation(),
                    route.channel(), route.channelVersion(), route.secretGeneration(), UUID.randomUUID(),
                    timestamp(now.plus(LIFETIME)), timestamp(now));
            card = card(route);
        }
        if (card == null || !card.sameConnection(route) || card.attempt() != null
                || (operation != Operation.CREATE && Objects.equals(projection, card.projection()))
                || (operation == Operation.CREATE ? card.state() != State.NEW : card.state() != State.ACTIVE)) {
            return null;
        }
        Instant until = now.plus(LEASE);
        if (maxUntil != null && until.isAfter(maxUntil)) { until = maxUntil; }
        if (!until.isAfter(now)) { return null; }
        UUID attempt = UUID.randomUUID();
        int updated = jdbc.update("""
                update im_provider_dingtalk_card set attempt_id=?,operation=?,lease_until=?
                where tenant_id=? and source_app_id=? and dispatch_id=? and run_id=? and track_id=?
                    and state=? and attempt_id is null and (? or due_at<=?) and expires_at>?
                """, attempt, operation.name(), timestamp(until), scope.tenantId(), scope.sourceAppId(), route.dispatch(),
                route.run(), card.track(), card.state().name(), maxUntil != null, timestamp(now), timestamp(now));
        return updated == 1 ? new Claim(route, card.track(), attempt, operation, projection, until) : null;
    }

    boolean start(Claim claim, Instant now) {
        var route = claim.route();
        var scope = route.scope();
        return jdbc.update("""
                update im_provider_dingtalk_card set wire_started=true
                where tenant_id=? and source_app_id=? and dispatch_id=? and run_id=? and track_id=?
                    and attempt_id=? and operation=? and not wire_started and lease_until>? and expires_at>?
                """, scope.tenantId(), scope.sourceAppId(), route.dispatch(), route.run(), claim.track(), claim.attempt(),
                claim.operation().name(), timestamp(now), timestamp(now)) == 1;
    }

    void finish(Claim claim, ImProviderAdapter.SendResult outcome, boolean started, Instant now) {
        var route = claim.route();
        var scope = route.scope();
        State before = claim.operation() == Operation.CREATE ? State.NEW : State.ACTIVE;
        State state = switch (outcome.outcome()) {
            case UNKNOWN -> started ? State.UNKNOWN : before;
            case RETRYABLE -> started ? State.UNKNOWN : before;
            case REJECTED -> claim.operation() == Operation.CREATE ? State.FALLBACK : State.FAILED;
            case ACCEPTED -> !started ? before : claim.operation() == Operation.FINAL ? State.FINALIZED : State.ACTIVE;
        };
        boolean accepted = outcome.outcome() == io.saasforge.im.port.ImDeliveryPort.Outcome.ACCEPTED && started;
        jdbc.update("""
                update im_provider_dingtalk_card set state=?,result_code=?,receipt=coalesce(?,receipt),
                    last_projection=coalesce(?,last_projection),attempt_id=null,operation=null,lease_until=null,
                    wire_started=false,due_at=?
                where tenant_id=? and source_app_id=? and dispatch_id=? and run_id=? and track_id=?
                    and attempt_id=? and operation=? and wire_started=?
                """, state.name(), outcome.failureCode(), accepted ? outcome.receipt() : null,
                accepted ? claim.projection() : null, timestamp(state == before && !accepted ? now.plus(RETRY_DELAY) : now),
                scope.tenantId(), scope.sourceAppId(), route.dispatch(), route.run(), claim.track(), claim.attempt(),
                claim.operation().name(), started);
    }

    private static final String EXPIRED = """
            state in ('NEW','ACTIVE') and (lease_until<=? or (expires_at<=? and (lease_until is null or not wire_started)))
            """;

    void recover(ImScope scope, Long dispatch, Instant now) {
        jdbc.update("""
                update im_provider_dingtalk_card k
                   set state=case when k.wire_started then 'UNKNOWN'
                                  when k.expires_at>? then k.state
                                  when k.state='NEW' then 'FALLBACK' else 'FAILED' end,
                       result_code=case when k.wire_started then 'IM_DINGTALK_CARD_ATTEMPT_UNCONFIRMED'
                                        when k.expires_at<=? then 'IM_DINGTALK_CARD_EXPIRED' else k.result_code end,
                       lease_until=null,
                       attempt_id=case when k.wire_started then k.attempt_id else null end,
                       operation=case when k.wire_started then k.operation else null end
                 where (k.tenant_id,k.source_app_id,k.dispatch_id) in (
                     select tenant_id,source_app_id,dispatch_id from im_provider_dingtalk_card
                     where tenant_id=? and source_app_id=? and dispatch_id=? and
                """ + EXPIRED + "for update skip locked)", timestamp(now), timestamp(now), scope.tenantId(),
                scope.sourceAppId(), dispatch, timestamp(now), timestamp(now));
    }

    record ExpiredCard(ImScope scope, Long dispatch) { }

    List<ExpiredCard> expiredCards(Instant now, long afterDispatch, int limit) {
        return jdbc.query("""
                select tenant_id,source_app_id,dispatch_id from im_provider_dingtalk_card
                where dispatch_id>? and
                """ + EXPIRED + " order by dispatch_id limit ?",
                (row, index) -> new ExpiredCard(new ImScope(row.getLong(1), row.getLong(2)), row.getLong(3)),
                afterDispatch, timestamp(now), timestamp(now), limit);
    }

    private static Timestamp timestamp(Instant value) { return Timestamp.from(value); }
}
