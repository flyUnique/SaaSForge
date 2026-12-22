package io.saasforge.app.im.provider;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.web.ImRequestCodec;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.crypto.EncryptedCredential;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.function.Supplier;

final class ImProviderEnrollmentService {
    private static final String MATERIAL = "IM_PROVIDER_ENROLLMENT";
    private static final Duration MAX_DURATION = Duration.ofMinutes(15);
    private static final Duration POLL_LEASE = Duration.ofSeconds(45);
    private static final Duration POLL_RATE = Duration.ofSeconds(2);
    private final ImApplicationPolicy policy;
    private final ImUiQueries queries;
    private final ImProviderControl control;
    private final ImProviderRegistry registry;
    private final ImProviderAdapter.Transport transport;
    private final JdbcTemplate jdbc;
    private final CredentialCipherPort cipher;
    private final ObjectMapper json;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;

    ImProviderEnrollmentService(ImApplicationPolicy policy, ImUiQueries queries, ImProviderControl control,
            ImProviderRegistry registry, ImProviderAdapter.Transport transport, JdbcTemplate jdbc,
            CredentialCipherPort cipher, ObjectMapper json, TransactionOperations transactions, Supplier<Long> ids, Clock clock) {
        this.policy = policy;
        this.queries = queries;
        this.control = control;
        this.registry = registry;
        this.transport = transport;
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.json = json;
        this.transactions = transactions;
        this.ids = ids;
        this.clock = clock;
    }

    enum Phase {
        WAIT_SCAN, WAIT_PIN, WAIT_MESSAGE, EXPIRED, CANCELLED, COMPLETE;
        boolean pending() { return this == WAIT_SCAN || this == WAIT_PIN || this == WAIT_MESSAGE; }
    }

    record Start(String provider, String definitionId, String alias) { }

    record Poll(String pin) {
        @Override public String toString() { return "ImProviderEnrollmentPoll[REDACTED]"; }
    }

    record View(Long id, Phase phase, String qrContent, Instant expiresAt, ImProviderControl.View channel,
                String instruction, Long definitionId, String alias) {
        @Override public String toString() { return "ImProviderEnrollmentView[id=" + id + ", phase=" + phase + "]"; }
    }

    private record Draft(String state, String qrContent, String instruction) {
        @Override public String toString() { return "ImProviderEnrollmentDraft[REDACTED]"; }
    }

    private record Enrollment(Long id, String provider, Long definitionId, String alias, Phase phase,
                              EncryptedCredential draft, Instant expiresAt, Long channelId, Instant pollAfter, long version) { }

    View start(SecurityContext context, Start command) {
        policy.requireConfigurationManager(context);
        ImActor actor = ImActor.from(context);
        var enrollment = provider(command.provider());
        Long definition = ImRequestCodec.id(command.definitionId());
        queries.requireRoute(context, definition, command.alias());
        var existing = matchPendingRoute(context, command, definition);
        if (existing != null) { return existing; }
        expire(actor.scope());
        Instant now = clock.instant();
        var challenge = enrollment.start(transport);
        ImRules.require(challenge != null && challenge.expiresAt() != null && challenge.expiresAt().isAfter(now)
                && !challenge.expiresAt().isAfter(now.plus(MAX_DURATION)), "IM_PROVIDER_ENROLLMENT_INVALID");
        ImRules.text(challenge.qrContent(), 2900);
        ImRules.require(challenge.qrContent().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 2900,
                "IM_PROVIDER_QR_PAYLOAD_TOO_LARGE");
        ImRules.text(challenge.state(), 8192);
        Long id = ids.get();
        try {
            return transactions.execute(tx -> {
                var secret = seal(actor, id, new Draft(challenge.state(), challenge.qrContent(), null));
                jdbc.update("""
                        insert into im_provider_enrollment (tenant_id,source_app_id,id,provider_code,definition_id,route_alias,
                            requested_by,requested_session_id,requested_at,expires_at,phase,state_ciphertext,state_nonce,
                            state_key_version,poll_after,version)
                        values (?,?,?,?,?,?,?,?,?,?,'WAIT_SCAN',?,?,?,?,0)
                        """, actor.scope().tenantId(), actor.scope().sourceAppId(), id, command.provider(),
                        definition, command.alias(), actor.principalId(), actor.sessionId(), Timestamp.from(now),
                        Timestamp.from(challenge.expiresAt()), secret.ciphertext(), secret.nonce(), secret.keyVersion(),
                        Timestamp.from(now));
                return new View(id, Phase.WAIT_SCAN, challenge.qrContent(), challenge.expiresAt(), null, null, definition, command.alias());
            });
        } catch (DuplicateKeyException alreadyStarted) {
            var concurrent = matchPendingRoute(context, command, definition);
            if (concurrent == null) { throw new ImException("IM_PROVIDER_ENROLLMENT_CONFLICT"); }
            return concurrent;
        }
    }

    private View matchPendingRoute(SecurityContext context, Start command, Long definition) {
        var existing = pending(context, command.provider());
        ImRules.require(existing == null || (existing.definitionId().equals(definition)
                && existing.alias().equals(command.alias())), "IM_PROVIDER_ENROLLMENT_ROUTE_CONFLICT");
        return existing;
    }

    View pending(SecurityContext context, String provider) {
        policy.requireConfigurationManager(context);
        ImActor actor = ImActor.from(context);
        Long id = jdbc.query("""
                select id from im_provider_enrollment
                where tenant_id=? and source_app_id=? and requested_by=? and requested_session_id=? and provider_code=?
                    and phase in ('WAIT_SCAN','WAIT_PIN','WAIT_MESSAGE') and expires_at>?
                """, (row, n) -> row.getLong(1), actor.scope().tenantId(), actor.scope().sourceAppId(),
                actor.principalId(), actor.sessionId(), provider, Timestamp.from(clock.instant())).stream().findFirst().orElse(null);
        return id == null ? null : view(context, actor, require(actor, id));
    }

    View poll(SecurityContext context, Long id, Poll request) {
        policy.requireConfigurationManager(context);
        ImActor actor = ImActor.from(context);
        var row = require(actor, id);
        if (!row.phase().pending()) { return view(context, actor, row); }
        Instant now = clock.instant();
        if (!row.expiresAt().isAfter(now)) { return finish(context, actor, id, Phase.EXPIRED); }
        if (request.pin() != null) {
            ImRules.require(row.phase() == Phase.WAIT_PIN && request.pin().matches("[0-9]{4,12}"), "IM_PROVIDER_ENROLLMENT_PIN_INVALID");
        }
        if (row.pollAfter().isAfter(now) || !reserve(actor, row, now.plus(POLL_LEASE))) {
            return view(context, actor, require(actor, id));
        }
        try {
            var draft = open(actor, row);
            var enrollment = provider(row.provider());
            var result = enrollment.poll(draft.state(), request.pin(), transport);
            return transactions.execute(tx -> {
                var locked = locked(actor, id);
                if (!locked.phase().pending() || locked.version() != row.version() + 1) { return view(context, actor, locked); }
                if (!locked.expiresAt().isAfter(clock.instant()) || result.phase() == ImProviderEnrollment.Phase.EXPIRED) {
                    write(actor, locked, Phase.EXPIRED, null, null);
                    return view(context, actor, require(actor, id));
                }
                if (result.phase() == ImProviderEnrollment.Phase.COMPLETE) {
                    var channel = control.createFromEnrollment(context, row.provider(), enrollment.mode(),
                            result.accountId(), row.definitionId(), row.alias(), result.settings(), result.secrets());
                    write(actor, locked, Phase.COMPLETE, null, channel.id());
                    return new View(id, Phase.COMPLETE, null, row.expiresAt(), channel, null, row.definitionId(), row.alias());
                }
                ImRules.text(result.state(), 8192);
                Phase phase = Phase.valueOf(result.phase().name());
                String instruction = phase == Phase.WAIT_MESSAGE ? ImRules.text(result.instruction(), 256) : null;
                write(actor, locked, phase, seal(actor, id, new Draft(result.state(), draft.qrContent(), instruction)), null);
                return new View(id, phase, phase == Phase.WAIT_SCAN ? draft.qrContent() : null, row.expiresAt(), null, instruction,
                        row.definitionId(), row.alias());
            });
        } catch (RuntimeException failure) {
            release(actor, id, row.version() + 1);
            throw failure;
        }
    }

    View cancel(SecurityContext context, Long id) {
        policy.requireConfigurationManager(context);
        return finish(context, ImActor.from(context), id, Phase.CANCELLED);
    }

    private View finish(SecurityContext context, ImActor actor, Long id, Phase phase) {
        return transactions.execute(tx -> {
            var row = locked(actor, id);
            if (row.phase().pending()) { write(actor, row, phase, null, null); }
            return view(context, actor, require(actor, id));
        });
    }

    private ImProviderEnrollment provider(String providerId) {
        var adapter = registry.require(providerId);
        if (adapter instanceof ImProviderEnrollment enrollment) { return enrollment; }
        throw new ImException("IM_PROVIDER_ENROLLMENT_UNAVAILABLE");
    }

    private Enrollment require(ImActor actor, Long id) { return read(actor, id, false); }

    private Enrollment locked(ImActor actor, Long id) { return read(actor, id, true); }

    private Enrollment read(ImActor actor, Long id, boolean lock) {
        return jdbc.query("""
                select provider_code,definition_id,route_alias,phase,state_ciphertext,state_nonce,state_key_version,
                    expires_at,channel_id,poll_after,version from im_provider_enrollment
                where tenant_id=? and source_app_id=? and id=? and requested_by=? and requested_session_id=?
                """ + (lock ? " for update" : ""), (row, n) -> new Enrollment(id, row.getString(1), row.getLong(2),
                row.getString(3), Phase.valueOf(row.getString(4)), row.getString(5) == null ? null :
                        new EncryptedCredential(row.getString(5), row.getString(6), row.getString(7)),
                row.getTimestamp(8).toInstant(), row.getObject(9, Long.class), row.getTimestamp(10).toInstant(), row.getLong(11)),
                actor.scope().tenantId(), actor.scope().sourceAppId(), id, actor.principalId(), actor.sessionId())
                .stream().findFirst().orElseThrow(() -> new ImException("IM_PROVIDER_ENROLLMENT_UNAVAILABLE"));
    }

    private boolean reserve(ImActor actor, Enrollment row, Instant until) {
        return jdbc.update("""
                update im_provider_enrollment set poll_after=?,version=version+1
                where tenant_id=? and source_app_id=? and id=? and requested_by=? and requested_session_id=?
                    and version=? and phase in ('WAIT_SCAN','WAIT_PIN','WAIT_MESSAGE')
                """, Timestamp.from(until), actor.scope().tenantId(), actor.scope().sourceAppId(), row.id(),
                actor.principalId(), actor.sessionId(), row.version()) == 1;
    }

    private void write(ImActor actor, Enrollment row, Phase phase, EncryptedCredential secret, Long channelId) {
        jdbc.update("""
                update im_provider_enrollment set phase=?,state_ciphertext=?,state_nonce=?,state_key_version=?,
                    channel_id=?,poll_after=?,version=version+1
                where tenant_id=? and source_app_id=? and id=? and requested_by=? and requested_session_id=? and version=?
                """, phase.name(), secret == null ? null : secret.ciphertext(), secret == null ? null : secret.nonce(),
                secret == null ? null : secret.keyVersion(), channelId, Timestamp.from(clock.instant().plus(POLL_RATE)),
                actor.scope().tenantId(), actor.scope().sourceAppId(), row.id(), actor.principalId(), actor.sessionId(), row.version());
    }

    private void release(ImActor actor, Long id, long version) {
        jdbc.update("""
                update im_provider_enrollment set poll_after=?
                where tenant_id=? and source_app_id=? and id=? and requested_by=? and requested_session_id=? and version=?
                """, Timestamp.from(clock.instant().plus(POLL_RATE)), actor.scope().tenantId(), actor.scope().sourceAppId(),
                id, actor.principalId(), actor.sessionId(), version);
    }

    @Scheduled(initialDelay = 30000, fixedDelay = 30000)
    void expireDueEnrollments() {
        var scopes = jdbc.query("""
                select distinct tenant_id,source_app_id from im_provider_enrollment
                where expires_at<=? and phase in ('WAIT_SCAN','WAIT_PIN','WAIT_MESSAGE')
                order by tenant_id,source_app_id
                """, (row, n) -> new ImScope(row.getLong(1), row.getLong(2)), Timestamp.from(clock.instant()));
        scopes.stream().filter(policy::isActiveScope).forEach(this::expire);
    }

    private void expire(ImScope scope) {
        jdbc.update("""
                update im_provider_enrollment set phase='EXPIRED',state_ciphertext=null,state_nonce=null,
                    state_key_version=null,version=version+1
                where tenant_id=? and source_app_id=? and expires_at<=? and phase in ('WAIT_SCAN','WAIT_PIN','WAIT_MESSAGE')
                """, scope.tenantId(), scope.sourceAppId(), Timestamp.from(clock.instant()));
    }

    private View view(SecurityContext context, ImActor actor, Enrollment row) {
        Draft draft = row.phase().pending() ? open(actor, row) : null;
        return new View(row.id(), row.phase(), row.phase() == Phase.WAIT_SCAN ? draft.qrContent() : null,
                row.expiresAt(), row.channelId() == null ? null : control.channel(context, row.channelId()),
                row.phase() == Phase.WAIT_MESSAGE ? draft.instruction() : null, row.definitionId(), row.alias());
    }

    private EncryptedCredential seal(ImActor actor, Long id, Draft draft) {
        byte[] data = json.writeValueAsBytes(draft);
        try { return cipher.encrypt(scope(actor), id, 1, MATERIAL, CredentialPurpose.SHORT_LIVED_RESULT, data); }
        finally { Arrays.fill(data, (byte) 0); }
    }

    private Draft open(ImActor actor, Enrollment row) {
        byte[] data = cipher.decrypt(scope(actor), row.id(), 1, MATERIAL, CredentialPurpose.SHORT_LIVED_RESULT, row.draft());
        try { return json.readValue(data, Draft.class); }
        finally { Arrays.fill(data, (byte) 0); }
    }

    private static CredentialScope scope(ImActor actor) {
        return new CredentialScope(actor.scope().sourceAppId(), actor.scope().tenantId());
    }
}
