package io.saasforge.app.im.provider;

import io.saasforge.app.im.web.ImIngressService.ProviderOrigin;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImVerifiedChannelProof;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.crypto.EncryptedCredential;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Durable admission before acknowledging a provider event that requires binary I/O. */
final class ImProviderAttachmentInbox {
    private static final String MATERIAL = "IM_PROVIDER_PENDING_EVENT";
    private static final CredentialPurpose PURPOSE = CredentialPurpose.SHORT_LIVED_RESULT;
    private static final Duration LEASE = Duration.ofMinutes(4);
    private static final Duration MAX_AGE = Duration.ofMinutes(15);
    private static final Duration RECEIPT_RETENTION = Duration.ofDays(7);
    private final JdbcTemplate jdbc;
    private final ImConfigurationRepository channels;
    private final TransactionOperations tx;
    private final CredentialCipherPort cipher;
    private final ObjectMapper json;
    private final Supplier<Long> ids;
    private final ImProviderJobScheduler jobs;

    ImProviderAttachmentInbox(JdbcTemplate jdbc, ImConfigurationRepository channels, TransactionOperations tx,
            CredentialCipherPort cipher, ObjectMapper json, Supplier<Long> ids, ImProviderJobScheduler jobs) {
        this.jdbc = jdbc;
        this.channels = channels;
        this.tx = tx;
        this.cipher = cipher;
        this.json = json;
        this.ids = ids;
        this.jobs = jobs;
    }

    record Work(Long id, ImProviderStore.Key key, long version, long secretGeneration, Long bindingId, Long sessionId,
                String route, String message, String token, Instant receivedAt, boolean containsMedia,
                int attempts, EncryptedCredential event) {
        @Override public String toString() { return "ImProviderPendingEvent[id=" + id + "]"; }
    }

    boolean stage(ImChannel channel, long secretGeneration, String route, String message,
            ImProviderAdapter.Inbound inbound, Supplier<ProviderOrigin> verifyOrigin, Instant now) {
        var key = ImProviderStore.Key.of(channel);
        var scope = key.scope();
        return Boolean.TRUE.equals(tx.execute(status -> {
            var locked = channels.lockChannel(scope, key.channelId());
            ImRules.require(channel.equals(locked), "IM_PROVIDER_CONNECTION_STALE");
            if (contains(channel, message)) {
                return true;
            }
            boolean behindPending = hasPending(channel, route);
            if (inbound.attachments().isEmpty() && !behindPending) {
                return false;
            }
            if (accepted(channel, message)) {
                return true;
            }
            var origin = verifyOrigin.get();
            origin.proof().requireCurrent(origin.context(), locked);
            var pending = jdbc.queryForObject("""
                    select count(*) from im_provider_attachment_inbox
                    where tenant_id=? and source_app_id=? and channel_id=? and completed_at is null
                    """, Long.class, scope.tenantId(), scope.sourceAppId(), key.channelId());
            ImRules.require(pending != null && pending < 128, "IM_PROVIDER_ATTACHMENT_QUEUE_FULL");
            Long id = ids.get();
            byte[] data = json.writeValueAsBytes(inbound);
            ImRules.require(data.length <= 256 * 1024, "IM_PROVIDER_ATTACHMENT_INVALID");
            try {
                var event = cipher.encrypt(credentialScope(scope), id, 1, MATERIAL, PURPOSE, data);
                jdbc.update("""
                        insert into im_provider_attachment_inbox (id,tenant_id,source_app_id,channel_id,channel_version,
                            secret_generation,external_binding_id,external_session_id,route_key,message_key,received_at,
                            contains_media,next_attempt_at,attempts,event_ciphertext,event_nonce,event_key_version)
                        values (?,?,?,?,?,?,?,?,?,?,?,?,?,0,?,?,?)
                        """, id, scope.tenantId(), scope.sourceAppId(), key.channelId(), channel.version(),
                        secretGeneration, origin.binding().id(), origin.binding().sessionId(), route, message,
                        Timestamp.from(now), !inbound.attachments().isEmpty(), Timestamp.from(now),
                        event.ciphertext(), event.nonce(), event.keyVersion());
                if (!behindPending) {
                    jobs.ensure(ImProviderJobScheduler.Kind.IM_PROVIDER_ATTACHMENT, scope, id, now);
                }
            } finally {
                Arrays.fill(data, (byte) 0);
            }
            return true;
        }));
    }

    boolean accepted(ImChannel channel, String message) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from im_inbox
                    where tenant_id=? and source_app_id=? and channel_id=? and external_message_key=?)
                """, Boolean.class, channel.tenantId(), channel.sourceAppId(), channel.id(), message));
    }

    boolean contains(ImChannel channel, String message) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from im_provider_attachment_inbox
                    where tenant_id=? and source_app_id=? and channel_id=? and message_key=?)
                """, Boolean.class, channel.tenantId(), channel.sourceAppId(), channel.id(), message));
    }

    boolean hasPending(ImChannel channel, String route) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from im_provider_attachment_inbox
                    where tenant_id=? and source_app_id=? and channel_id=? and route_key=? and completed_at is null)
                """, Boolean.class, channel.tenantId(), channel.sourceAppId(), channel.id(), route));
    }

    record Pending(ImScope scope, Long id, Instant readyAt) { }

    List<Pending> recoveryCandidates(Instant now, long afterId, int limit) {
        return jdbc.query("""
                select q.tenant_id,q.source_app_id,q.id,q.next_attempt_at from im_provider_attachment_inbox q
                where q.completed_at is null and q.id>? and q.next_attempt_at<=?
                    and not exists (select 1 from im_provider_attachment_inbox earlier
                        where earlier.tenant_id=q.tenant_id and earlier.source_app_id=q.source_app_id
                          and earlier.channel_id=q.channel_id and earlier.route_key=q.route_key
                          and earlier.id<q.id and earlier.completed_at is null)
                    and not exists (select 1 from async_job j where j.execution_scope='APP'
                        and j.tenant_id=q.tenant_id and j.source_app_id=q.source_app_id
                        and j.job_type='IM_PROVIDER_ATTACHMENT' and j.biz_type=j.job_type and j.biz_id=q.id::text
                        and j.status not in ('FAILED','TIMEOUT','CANCELLED'))
                order by q.id limit ?
                """, (row, index) -> new Pending(new ImScope(row.getLong(1), row.getLong(2)), row.getLong(3),
                        row.getTimestamp(4).toInstant()), afterId, Timestamp.from(now), limit);
    }

    Instant pendingAt(ImScope scope, Long id) {
        return jdbc.query("""
                select next_attempt_at from im_provider_attachment_inbox
                where tenant_id=? and source_app_id=? and id=? and completed_at is null
                """, (row, index) -> row.getTimestamp(1).toInstant(), scope.tenantId(), scope.sourceAppId(), id)
                .stream().findFirst().orElse(null);
    }

    Work claim(ImScope scope, Long id, Instant now) {
        String token = UUID.randomUUID().toString();
        return jdbc.query("""
                update im_provider_attachment_inbox set lease_token=?,next_attempt_at=?,attempts=attempts+1
                where tenant_id=? and source_app_id=? and id=(
                    select q.id from im_provider_attachment_inbox q
                    where q.tenant_id=? and q.source_app_id=? and q.id=? and q.completed_at is null and q.next_attempt_at<=?
                    and not exists (select 1 from im_provider_attachment_inbox earlier
                        where earlier.tenant_id=q.tenant_id and earlier.source_app_id=q.source_app_id
                            and earlier.channel_id=q.channel_id and earlier.route_key=q.route_key
                            and earlier.id<q.id and earlier.completed_at is null)
                    for update of q skip locked)
                returning id,channel_id,channel_version,secret_generation,external_binding_id,external_session_id,
                    route_key,message_key,received_at,contains_media,attempts,event_ciphertext,event_nonce,event_key_version
                """, (row, index) -> new Work(row.getLong(1), new ImProviderStore.Key(scope, row.getLong(2)),
                row.getLong(3), row.getLong(4), row.getLong(5), row.getLong(6), row.getString(7), row.getString(8),
                token, row.getTimestamp(9).toInstant(), row.getBoolean(10), row.getInt(11),
                new EncryptedCredential(row.getString(12), row.getString(13), row.getString(14))),
                token, Timestamp.from(now.plus(LEASE)), scope.tenantId(), scope.sourceAppId(),
                scope.tenantId(), scope.sourceAppId(), id, Timestamp.from(now)).stream().findFirst().orElse(null);
    }

    void requireCurrent(ImChannel channel, SecurityContext context, ImVerifiedChannelProof proof) {
        var key = ImProviderStore.Key.of(channel);
        tx.executeWithoutResult(status -> {
            var locked = channels.lockChannel(key.scope(), key.channelId());
            ImRules.require(channel.equals(locked), "IM_PROVIDER_CONNECTION_STALE");
            proof.requireCurrent(context, locked);
        });
    }

    boolean current(Work work, Instant now) {
        return !jdbc.queryForList("""
                select id from im_provider_attachment_inbox
                where tenant_id=? and source_app_id=? and id=? and lease_token=? and next_attempt_at>? for update
                """, Long.class, work.key().scope().tenantId(), work.key().scope().sourceAppId(), work.id(),
                work.token(), Timestamp.from(now)).isEmpty();
    }

    ImProviderAdapter.Inbound event(Work work) {
        byte[] data = cipher.decrypt(credentialScope(work.key().scope()), work.id(), 1, MATERIAL, PURPOSE, work.event());
        try { return json.readValue(data, ImProviderAdapter.Inbound.class); }
        finally { Arrays.fill(data, (byte) 0); }
    }

    boolean expired(Work work, Instant now) {
        return work.containsMedia() && !now.isBefore(work.receivedAt().plus(MAX_AGE));
    }

    boolean canRetry(Work work, Instant now) {
        return !work.containsMedia() || (work.attempts() < 5 && !expired(work, now));
    }

    Instant finish(Work work, Instant now, String failure, boolean retry) {
        var scope = work.key().scope();
        if (retry && canRetry(work, now)) {
            int released = jdbc.update("""
                    update im_provider_attachment_inbox set lease_token=null,next_attempt_at=?,failure_code=?
                    where tenant_id=? and source_app_id=? and id=? and lease_token=?
                    """, Timestamp.from(now), failure,
                    scope.tenantId(), scope.sourceAppId(), work.id(), work.token());
            return released == 1 ? now.plusSeconds(5L << Math.min(4, work.attempts() - 1)) : now.plusSeconds(1);
        }
        tx.executeWithoutResult(status -> {
            channels.lockChannel(scope, work.key().channelId());
            int completed = jdbc.update("""
                    update im_provider_attachment_inbox set lease_token=null,completed_at=?,failure_code=?,
                        event_ciphertext=null,event_nonce=null,event_key_version=null
                    where tenant_id=? and source_app_id=? and id=? and lease_token=?
                    """, Timestamp.from(now), failure, scope.tenantId(), scope.sourceAppId(), work.id(), work.token());
            if (completed == 1) {
                jdbc.query("""
                        select id,next_attempt_at from im_provider_attachment_inbox
                        where tenant_id=? and source_app_id=? and channel_id=? and route_key=? and completed_at is null
                        order by id limit 1
                        """, (row, index) -> new Pending(scope, row.getLong(1), row.getTimestamp(2).toInstant()),
                        scope.tenantId(), scope.sourceAppId(), work.key().channelId(), work.route()).stream().findFirst()
                        .ifPresent(next -> jobs.ensure(ImProviderJobScheduler.Kind.IM_PROVIDER_ATTACHMENT,
                                next.scope(), next.id(), next.readyAt()));
            }
        });
        return pendingAt(scope, work.id());
    }

    List<ImScope> cleanupScopes(Instant now) {
        return jdbc.query("""
                select distinct tenant_id,source_app_id from im_provider_attachment_inbox where completed_at<?
                order by tenant_id,source_app_id
                """, (row, index) -> new ImScope(row.getLong(1), row.getLong(2)),
                Timestamp.from(now.minus(RECEIPT_RETENTION)));
    }

    void cleanup(ImScope scope, Instant now) {
        jdbc.update("""
                delete from im_provider_attachment_inbox where tenant_id=? and source_app_id=? and id in (
                    select id from im_provider_attachment_inbox where tenant_id=? and source_app_id=? and completed_at<?
                    order by completed_at,id limit 128)
                """, scope.tenantId(), scope.sourceAppId(), scope.tenantId(), scope.sourceAppId(),
                Timestamp.from(now.minus(RECEIPT_RETENTION)));
    }

    private static CredentialScope credentialScope(ImScope scope) {
        return new CredentialScope(scope.sourceAppId(), scope.tenantId());
    }
}
