package io.saasforge.app.im.provider;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImDeliveryPort;
import io.saasforge.security.crypto.EncryptedCredential;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

final class ImProviderStore {
    static final String ADDRESS = "IM_PROVIDER_REPLY_ADDRESS";
    private static final TypeReference<Map<String, String>> FIELDS = new TypeReference<>() { };
    private static final TypeReference<Set<String>> GROUPS = new TypeReference<>() { };
    private final JdbcTemplate jdbc;
    private final CredentialCipherPort cipher;
    private final ObjectMapper json;
    private final Supplier<ImProviderCredentials> credentials;
    private final TransactionOperations transactions;

    ImProviderStore(JdbcTemplate jdbc, CredentialCipherPort cipher, ObjectMapper json,
            Supplier<ImProviderCredentials> credentials, TransactionOperations transactions) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.json = json;
        this.credentials = credentials;
        this.transactions = transactions;
    }

    record Key(ImScope scope, Long channelId) {
        static Key of(ImChannel channel) { return new Key(new ImScope(channel.tenantId(), channel.sourceAppId()), channel.id()); }
    }

    record Connection(Key key, String provider, ImProviderAdapter.Mode mode, String accountId,
                      Map<String, String> settings, Set<String> groups, boolean legacyCredentials, long secretGeneration) {
        @Override public String toString() { return "ImProviderConnection[provider=" + provider + ", mode=" + mode + "]"; }
    }

    record State(String cursor, Instant lastEventAt, Instant leaseUntil, String leaseToken, String failureCode) {
        @Override public String toString() { return "ImProviderState[failureCode=" + failureCode + "]"; }
    }

    private record ReceiverLease(Key key, String token, Instant until) {
        boolean liveAt(Instant now) { return token != null && until.isAfter(now); }
    }

    void insert(ImChannel channel, String provider, ImProviderAdapter.Config config, Set<String> groups) {
        Key key = Key.of(channel);
        jdbc.update("""
                insert into im_provider_channel
                    (tenant_id,source_app_id,channel_id,provider_code,transport_mode,account_id,settings,allowed_groups,
                     upstream_key,secret_generation,created_by,updated_by,created_at,updated_at)
                values (?,?,?,?,?,?,?::jsonb,?::jsonb,?,1,?,?,?,?)
                """, key.scope().tenantId(), key.scope().sourceAppId(), key.channelId(), provider, config.mode().name(),
                config.accountId(), json.writeValueAsString(config.settings()), json.writeValueAsString(groups),
                upstreamKey(provider, config), channel.createdBy(), channel.updatedBy(),
                Timestamp.from(channel.createdAt()), Timestamp.from(channel.updatedAt()));
        jdbc.update("""
                insert into im_provider_runtime (tenant_id,source_app_id,channel_id,lease_until) values (?,?,?,?)
                """, key.scope().tenantId(), key.scope().sourceAppId(), key.channelId(),
                Timestamp.from(channel.createdAt()));
    }

    void update(ImChannel channel, String provider, ImProviderAdapter.Config config, Set<String> groups, long generation) {
        Key key = Key.of(channel);
        // An exiting receiver retains ownership of its fingerprint until release or lease expiry.
        jdbc.update("""
                update im_provider_runtime set
                    lease_until=case when lease_token is null then ? else lease_until end,failure_code=null
                where tenant_id=? and source_app_id=? and channel_id=?
                """, Timestamp.from(channel.updatedAt()),
                key.scope().tenantId(), key.scope().sourceAppId(), key.channelId());
        int changed = jdbc.update("""
                update im_provider_channel set settings=?::jsonb,allowed_groups=?::jsonb,upstream_key=?,
                    secret_generation=secret_generation+1,updated_by=?,updated_at=?
                where tenant_id=? and source_app_id=? and channel_id=? and secret_generation=? and secret_ciphertext is null
                """, json.writeValueAsString(config.settings()), json.writeValueAsString(groups),
                upstreamKey(provider, config), channel.updatedBy(), Timestamp.from(channel.updatedAt()),
                key.scope().tenantId(), key.scope().sourceAppId(), key.channelId(), generation);
        ImRules.require(changed == 1, "IM_CONCURRENT_CHANGE");
    }

    Connection find(Key key) {
        return jdbc.query("""
                select provider_code,transport_mode,account_id,settings,allowed_groups,
                       secret_ciphertext is not null,secret_generation
                from im_provider_channel where tenant_id=? and source_app_id=? and channel_id=?
                """, (row, n) -> new Connection(key, row.getString(1), ImProviderAdapter.Mode.valueOf(row.getString(2)),
                row.getString(3), Map.copyOf(json.readValue(row.getString(4), FIELDS)),
                Set.copyOf(json.readValue(row.getString(5), GROUPS)), row.getBoolean(6), row.getLong(7)),
                key.scope().tenantId(), key.scope().sourceAppId(), key.channelId()).stream().findFirst().orElse(null);
    }

    ImProviderAdapter.Config config(Connection channel) {
        return credentials.get().open(channel);
    }

    void reserveReceiver(Connection connection, ImProviderAdapter.Config config, String lease, Instant now) {
        String fingerprint = receiverCredentialDigest(connection.provider(), config);
        if (fingerprint == null) { return; }
        var key = connection.key();
        try {
            transactions.executeWithoutResult(tx -> {
                // Runtime rows serialize reservation changes with acquire, renew and release in every App.
                var relevantLeases = jdbc.query("""
                        select r.tenant_id,r.source_app_id,r.channel_id,r.lease_token,r.lease_until
                        from im_provider_channel p join im_provider_runtime r using (tenant_id,source_app_id,channel_id)
                        where (p.tenant_id,p.source_app_id,p.channel_id)=(?,?,?) or p.receiver_credential_digest=?
                        order by r.tenant_id,r.source_app_id,r.channel_id for update of r
                        """, (row, index) -> new ReceiverLease(
                                new Key(new ImScope(row.getLong(1), row.getLong(2)), row.getLong(3)),
                                row.getString(4), row.getTimestamp(5).toInstant()),
                        key.scope().tenantId(), key.scope().sourceAppId(), key.channelId(), fingerprint);
                ImRules.require(relevantLeases.stream().anyMatch(candidate -> candidate.key().equals(key)
                        && lease.equals(candidate.token()) && candidate.liveAt(now)), "IM_PROVIDER_CONNECTION_STALE");
                for (var candidate : relevantLeases) {
                    if (!candidate.key().equals(key)) {
                        ImRules.require(!candidate.liveAt(now), "IM_PROVIDER_ACCOUNT_IN_USE");
                        clearReceiver(candidate.key(), fingerprint);
                    }
                }
                int changed = jdbc.update("""
                        update im_provider_channel set receiver_credential_digest=?
                        where tenant_id=? and source_app_id=? and channel_id=? and secret_generation=?
                            and (receiver_credential_digest is null or receiver_credential_digest=?)
                        """, fingerprint, key.scope().tenantId(), key.scope().sourceAppId(), key.channelId(),
                        connection.secretGeneration(), fingerprint);
                ImRules.require(changed == 1, "IM_PROVIDER_CONNECTION_STALE");
            });
        } catch (DuplicateKeyException concurrentReservation) {
            throw new ImException("IM_PROVIDER_ACCOUNT_IN_USE");
        }
    }

    private void clearReceiver(Key key, String expectedFingerprint) {
        jdbc.update("""
                update im_provider_channel set receiver_credential_digest=null
                where tenant_id=? and source_app_id=? and channel_id=?
                    and receiver_credential_digest=coalesce(?, receiver_credential_digest)
                """, key.scope().tenantId(), key.scope().sourceAppId(), key.channelId(), expectedFingerprint);
    }

    void recordAddress(Key key, Long originMessageId, String groupId, JsonNode address, Instant now) {
        var sealed = encrypt(key, originMessageId, 1, ADDRESS, address);
        jdbc.update("""
                insert into im_provider_reply_address (tenant_id,source_app_id,input_message_id,channel_id,
                    group_id,address_ciphertext,address_nonce,address_key_version,received_at) values (?,?,?,?,?,?,?,?,?)
                """, key.scope().tenantId(), key.scope().sourceAppId(), originMessageId, key.channelId(), groupId,
                sealed.ciphertext(), sealed.nonce(), sealed.keyVersion(), Timestamp.from(now));
    }

    JsonNode deliveryAddress(ImDeliveryPort.Delivery delivery, Instant now) {
        Key key = Key.of(delivery.channel());
        var claim = delivery.claim();
        if (claim == null || delivery.externalBindingId() == null || !now.isBefore(claim.until())
                || !key.scope().equals(delivery.scope())) { return null; }
        var scope = key.scope();
        var address = jdbc.query("""
                select a.input_message_id,a.address_ciphertext,a.address_nonce,a.address_key_version
                from im_delivery d join im_dispatch s
                    on s.tenant_id=d.tenant_id and s.source_app_id=d.source_app_id and s.id=d.dispatch_id
                join im_provider_reply_address a
                    on a.tenant_id=d.tenant_id and a.source_app_id=d.source_app_id and a.channel_id=d.channel_id
                    and a.input_message_id=s.message_id
                where d.tenant_id=? and d.source_app_id=? and d.id=? and d.channel_id=? and d.conversation_id=?
                    and d.message_id=? and d.version=? and d.attempts=? and d.claim_token=? and d.claim_until>?
                    and d.state='CLAIMED' and s.external_binding_id=? and s.requested_by=? and s.session_id=?
                """, (row, n) -> new SealedAddress(row.getLong(1),
                        new EncryptedCredential(row.getString(2), row.getString(3), row.getString(4))),
                scope.tenantId(), scope.sourceAppId(), claim.id(), key.channelId(), delivery.conversationId(),
                delivery.messageId(), claim.version(), claim.attempt(), claim.token(), Timestamp.from(now),
                delivery.externalBindingId(), delivery.recipientId(), delivery.recipientSessionId()).stream().findFirst();
        return address.map(value -> decode(key, value.inputMessageId(), 1, ADDRESS, value.envelope(), json::readTree)).orElse(null);
    }

    JsonNode cardAddress(Key key, Long inputMessageId) {
        var scope = key.scope();
        return jdbc.query("""
                select address_ciphertext,address_nonce,address_key_version
                from im_provider_reply_address
                where tenant_id=? and source_app_id=? and channel_id=? and input_message_id=?
                """, (row, n) -> new EncryptedCredential(row.getString(1), row.getString(2), row.getString(3)),
                scope.tenantId(), scope.sourceAppId(), key.channelId(), inputMessageId).stream().findFirst()
                .map(value -> decode(key, inputMessageId, 1, ADDRESS, value, json::readTree)).orElse(null);
    }

    private record SealedAddress(Long inputMessageId, EncryptedCredential envelope) { }

    /** The IM conversation, channel and binding lock order is shared with authenticated ingress. */
    boolean admitDelivery(ImDeliveryPort.Delivery delivery, Clock clock) {
        var scope = delivery.scope();
        var claim = delivery.claim();
        if (jdbc.queryForList("""
                    select id from im_conversation where tenant_id=? and source_app_id=? and id=? for update
                    """, Long.class, scope.tenantId(), scope.sourceAppId(), delivery.conversationId()).isEmpty()
                || jdbc.queryForList("""
                    select id from im_channel where tenant_id=? and source_app_id=? and id=?
                        and type='PROVIDER' and status='ACTIVE' and version=? for share
                    """, Long.class, scope.tenantId(), scope.sourceAppId(), delivery.channel().id(), delivery.channel().version()).isEmpty()
                || jdbc.queryForList("""
                    select id from im_external_binding where tenant_id=? and source_app_id=? and id=? and channel_id=?
                        and status='ACTIVE' and principal_id=? and session_id=? for share
                    """, Long.class, scope.tenantId(), scope.sourceAppId(), delivery.externalBindingId(), delivery.channel().id(),
                    delivery.recipientId(), delivery.recipientSessionId()).isEmpty()) { return false; }
        var now = clock.instant();
        if (!now.isBefore(claim.until())) { return false; }
        return jdbc.update("""
                update im_delivery d set provider_dispatched_attempt=d.attempts
                from im_dispatch s, im_provider_reply_address a, im_provider_channel p
                where d.tenant_id=? and d.source_app_id=? and d.id=? and d.channel_id=? and d.conversation_id=?
                    and d.message_id=? and d.version=? and d.attempts=? and d.claim_token=? and d.claim_until>?
                    and d.state='CLAIMED' and (d.provider_dispatched_attempt is null or d.provider_dispatched_attempt<d.attempts)
                    and s.tenant_id=d.tenant_id and s.source_app_id=d.source_app_id and s.id=d.dispatch_id
                    and s.conversation_id=d.conversation_id and s.external_binding_id=? and s.requested_by=? and s.session_id=?
                    and a.tenant_id=d.tenant_id and a.source_app_id=d.source_app_id and a.channel_id=d.channel_id
                    and a.input_message_id=s.message_id
                    and p.tenant_id=d.tenant_id and p.source_app_id=d.source_app_id and p.channel_id=d.channel_id
                    and (a.group_id is null or p.allowed_groups @> jsonb_build_array(a.group_id))
                """, scope.tenantId(), scope.sourceAppId(), claim.id(), delivery.channel().id(), delivery.conversationId(),
                delivery.messageId(), claim.version(), claim.attempt(), claim.token(), Timestamp.from(now),
                delivery.externalBindingId(), delivery.recipientId(), delivery.recipientSessionId()) == 1;
    }

    List<Key> list(ImScope scope, long after, int limit) {
        return jdbc.query("""
                select channel_id from im_provider_channel
                where tenant_id=? and source_app_id=? and channel_id>? order by channel_id limit ?
                """, (row, n) -> new Key(scope, row.getLong(1)), scope.tenantId(), scope.sourceAppId(), after, limit);
    }

    List<Key> available(Instant now, int limit) {
        return jdbc.query("""
                select r.tenant_id,r.source_app_id,r.channel_id from im_provider_runtime r
                join im_provider_channel p using (tenant_id,source_app_id,channel_id)
                join im_channel c on c.tenant_id=r.tenant_id and c.source_app_id=r.source_app_id and c.id=r.channel_id
                join sys_tenant_app g on g.tenant_id=r.tenant_id and g.app_id=r.source_app_id and g.status='ACTIVE'
                join sys_tenant t on t.id=g.tenant_id and t.status='ACTIVE'
                join sys_app a on a.id=g.app_id and a.status='ACTIVE'
                where c.type='PROVIDER' and c.status='ACTIVE' and p.transport_mode in ('POLLING','STREAM') and r.lease_until<=?
                order by r.lease_until,r.channel_id limit ?
                """, (row, n) -> new Key(new ImScope(row.getLong(1), row.getLong(2)), row.getLong(3)),
                Timestamp.from(now), limit);
    }

    State state(Key key) {
        return jdbc.query("""
                select polling_cursor,last_event_at,lease_until,lease_token,failure_code
                from im_provider_runtime where tenant_id=? and source_app_id=? and channel_id=?
                """, (row, n) -> new State(row.getString(1), instant(row.getTimestamp(2)), instant(row.getTimestamp(3)),
                row.getString(4), row.getString(5)), key.scope().tenantId(), key.scope().sourceAppId(), key.channelId())
                .stream().findFirst().orElse(null);
    }

    boolean acquire(Key key, String lease, Instant now, Instant until) {
        return Boolean.TRUE.equals(transactions.execute(tx -> {
            int changed = jdbc.update("""
                    update im_provider_runtime set lease_token=?,lease_until=?
                    where tenant_id=? and source_app_id=? and channel_id=? and lease_until<=?
                    """, lease, Timestamp.from(until), key.scope().tenantId(), key.scope().sourceAppId(), key.channelId(),
                    Timestamp.from(now));
            if (changed != 1) { return false; }
            clearReceiver(key, null);
            return true;
        }));
    }

    boolean renew(Key key, String lease, Instant now, Instant until) {
        return jdbc.update("""
                update im_provider_runtime set lease_until=?
                where tenant_id=? and source_app_id=? and channel_id=? and lease_token=? and lease_until>?
                """, Timestamp.from(until), key.scope().tenantId(), key.scope().sourceAppId(), key.channelId(), lease,
                Timestamp.from(now)) == 1;
    }

    boolean checkpoint(Key key, String lease, String cursor, Instant now) {
        return jdbc.update("""
                update im_provider_runtime set polling_cursor=?,failure_code=null
                where tenant_id=? and source_app_id=? and channel_id=? and lease_token=? and lease_until>?
                """, cursor, key.scope().tenantId(), key.scope().sourceAppId(), key.channelId(), lease, Timestamp.from(now)) == 1;
    }

    void release(Key key, String lease, Instant retryAt, String failure) {
        transactions.executeWithoutResult(tx -> {
            int changed = jdbc.update("""
                    update im_provider_runtime set lease_token=null,lease_until=?,failure_code=?
                    where tenant_id=? and source_app_id=? and channel_id=? and lease_token=?
                    """, Timestamp.from(retryAt), failure, key.scope().tenantId(), key.scope().sourceAppId(), key.channelId(), lease);
            if (changed == 1) { clearReceiver(key, null); }
        });
    }

    void observed(Key key, Instant now) {
        jdbc.update("""
                update im_provider_runtime set last_event_at=?,failure_code=null
                where tenant_id=? and source_app_id=? and channel_id=? and (last_event_at is null or last_event_at<=?)
                """, Timestamp.from(now), key.scope().tenantId(), key.scope().sourceAppId(), key.channelId(), Timestamp.from(now));
    }

    static String upstreamKey(String provider, ImProviderAdapter.Config config) {
        if (config.mode() == ImProviderAdapter.Mode.WEBHOOK) { return null; }
        String account = "slack".equals(provider) ? config.setting("appId") : config.accountId();
        return Sha256Digests.framed(provider, account);
    }

    private static String receiverCredentialDigest(String provider, ImProviderAdapter.Config config) {
        if (config.mode() == ImProviderAdapter.Mode.WEBHOOK) { return null; }
        String credential = switch (provider) {
            case "slack" -> config.secret("appToken");
            case "wechat" -> config.secret("bot_token");
            default -> "";
        };
        return credential.isEmpty() ? null : Sha256Digests.framed(provider, credential);
    }

    private EncryptedCredential encrypt(Key key, Long owner, long generation, String type, Object value) {
        byte[] plaintext = json.writeValueAsBytes(value);
        try { return cipher.encrypt(credentialScope(key), owner, generation, type, CredentialPurpose.LONG_TERM, plaintext); }
        finally { Arrays.fill(plaintext, (byte) 0); }
    }

    private <T> T decode(Key key, Long owner, long generation, String type, EncryptedCredential envelope, Function<byte[], T> read) {
        byte[] plaintext = cipher.decrypt(credentialScope(key), owner, generation, type, CredentialPurpose.LONG_TERM, envelope);
        try { return read.apply(plaintext); }
        finally { Arrays.fill(plaintext, (byte) 0); }
    }

    private static CredentialScope credentialScope(Key key) {
        return new CredentialScope(key.scope().sourceAppId(), key.scope().tenantId());
    }

    private static Instant instant(Timestamp value) { return value == null ? null : value.toInstant(); }
}
