package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.dingtalk.DingTalkRobotCredentialCutover;
import io.saasforge.common.http.BoundedDnsLookup;
import io.saasforge.app.credential.dingtalk.DingTalkRobotCredentialSlots;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.Authorization;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.InventoryItem;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.notification.adapter.binding.ConfiguredNotificationProviderBindingCatalog;
import io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotTarget;
import io.saasforge.notification.adapter.crypto.AesGcmMessageChannelCredentialCipher;
import io.saasforge.notification.port.DingTalkRobotCredential;
import io.saasforge.notification.port.DingTalkRobotCredentialCodec;
import io.saasforge.notification.port.EncryptedMessageChannelCredential;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import static io.saasforge.app.credential.dingtalk.DingTalkRobotCredentialSlots.Route;
import static io.saasforge.app.credential.dingtalk.DingTalkRobotCredentialSlots.Slot;
import static io.saasforge.app.credential.dingtalk.DingTalkRobotCredentialSlots.TYPE;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

/** Offline-only reader of authorized exact notification robot ciphertext. */
public final class DingTalkRobotCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    public static final String GRANTS = "SAASFORGE_DINGTALK_ROBOT_LEGACY_GRANTS";
    public static final String KEYRING = "SAASFORGE_DINGTALK_ROBOT_LEGACY_KEYRING_FILE";
    private static final String DEFAULT_TARGET = "https://oapi.dingtalk.com/robot/send";
    private static final int MAX_FILE_BYTES = 1024 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    private final DingTalkRobotTarget.DnsLookup dns;

    public DingTalkRobotCredentialAdoptionFactory() {
        this(BoundedDnsLookup::resolve);
    }

    DingTalkRobotCredentialAdoptionFactory(DingTalkRobotTarget.DnsLookup dns) {
        this.dns = Objects.requireNonNull(dns);
    }

    @Override public String batchCode() { return DingTalkRobotCredentialCutover.BATCH; }

    @Override public CredentialAdoptionSource create(Function<String, String> environment) {
        return new Source(environment, dns, new ThreadLocal<>(), new ThreadLocal<>());
    }

    public record Grant(Long appId, Long tenantId, Long accountId, long accountVersion, String oldKeyVersion,
            String ciphertextDigest, String publicEndpoint, boolean signingRequired) {
        public Grant {
            if (accountId == null || accountId <= 0 || accountVersion < 0 || oldKeyVersion == null
                    || !oldKeyVersion.matches("[A-Za-z0-9._-]{1,64}") || ciphertextDigest == null
                    || !ciphertextDigest.matches("[0-9a-f]{64}")) throw failure("DINGTALK_LEGACY_GRANT_INVALID");
            new CredentialScope(appId, tenantId);
            publicEndpoint = DingTalkRobotTarget.publicEndpoint(publicEndpoint).toASCIIString();
        }
    }

    private record Account(CredentialScope owner, Long id, long version, String ciphertext, String keyVersion, String legacyNativeDigest) {
        boolean matches(Grant grant) {
            return grant != null && ciphertext != null && version == grant.accountVersion()
                    && Objects.equals(keyVersion, grant.oldKeyVersion())
                    && DingTalkRobotCredentialSlots.digest(ciphertext).equals(grant.ciphertextDigest());
        }

        String revision() {
            return "v" + version + "-" + CredentialConsumerAdoptionCommand.digest(List.of(
                    Objects.toString(keyVersion, ""), Objects.toString(ciphertext, ""), legacyNativeDigest));
        }

        @Override public String toString() { return "DingTalkLegacyAccount[REDACTED]"; }
    }

    private record Candidate(Account account, Grant grant, Route route, Slot slot) { }

    private record Inventory(List<InventoryItem> items, Map<Authorization, Candidate> candidates) { }

    private record NetworkEvidence(Set<Authorization> approved, long expiresAt) {
        boolean permits(Authorization authorization) {
            return System.nanoTime() - expiresAt < 0 && approved.contains(authorization);
        }
    }

    private record Source(Function<String, String> environment, DingTalkRobotTarget.DnsLookup dns,
            ThreadLocal<Map<Authorization, Candidate>> frozen, ThreadLocal<NetworkEvidence> evidence)
            implements CredentialAdoptionSource {
        @Override public String batchCode() { return DingTalkRobotCredentialCutover.BATCH; }
        @Override public String stageVersion() { return DingTalkRobotCredentialCutover.STAGE; }

        @Override public InventoryPreparation prepareInventory(JdbcTemplate jdbc) {
            var approved = new HashSet<Authorization>();
            try {
                if (Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists(select 1 from message_channel_account
                            where channel='DINGTALK' and credential_ciphertext is not null)
                        """, Boolean.class))) {
                    var hosts = new HashMap<String, Boolean>();
                    long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
                    scan(jdbc).candidates().forEach((authorization, item) -> {
                        if (item.account().matches(item.grant()) && hosts.computeIfAbsent(item.route().endpoint().getHost(),
                                host -> publicHost(host, deadline))) approved.add(authorization);
                    });
                }
            } catch (RuntimeException indeterminate) {
                // The locked inventory owns failure handling and any verified-empty invalidation.
                approved.clear();
            }
            evidence.set(new NetworkEvidence(Set.copyOf(approved), System.nanoTime() + Duration.ofSeconds(30).toNanos()));
            return evidence::remove;
        }

        private boolean publicHost(String host, long deadline) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return false;
            try {
                DingTalkRobotTarget.publicAddresses(host, Duration.ofNanos(Math.min(remaining, Duration.ofSeconds(2).toNanos())), dns);
                return true;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            } catch (Exception unavailable) {
                return false;
            }
        }

        @Override public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            var inventory = scan(jdbc);
            var network = evidence.get();
            if (network != null && inventory.items().stream().anyMatch(item ->
                    item.materialAvailable() && !network.permits(item.authorization()))) {
                throw failure("DINGTALK_LEGACY_TARGET_UNAVAILABLE");
            }
            if (TransactionSynchronizationManager.isSynchronizationActive()
                    && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
                frozen.set(inventory.candidates());
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) { frozen.remove(); }
                });
            }
            return inventory.items();
        }

        private Inventory scan(JdbcTemplate jdbc) {
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from message_delivery d
                        left join message_request r on r.id=d.request_id and r.tenant_id=d.tenant_id
                        left join message_channel_account a on a.id=d.channel_account_id and a.app_id=r.source_app_id
                            and a.tenant_id=d.tenant_id and a.channel='DINGTALK'
                        where d.channel='DINGTALK' and d.status in ('PENDING','SENDING','RETRYING') and a.id is null)
                    """, Boolean.class))) throw failure("DINGTALK_LEGACY_QUEUED_ACCOUNT_MISSING");

            var grants = new HashMap<List<Long>, Grant>();
            String grantFile = environment.apply(GRANTS);
            if (grantFile != null && !grantFile.isBlank()) {
                for (var grant : read(grantFile, new TypeReference<List<Grant>>() { })) {
                    var key = List.of(grant.appId(), grant.tenantId(), grant.accountId());
                    if (grants.putIfAbsent(key, grant) != null) throw failure("DINGTALK_LEGACY_GRANT_AMBIGUOUS");
                }
            }
            var seen = new HashSet<List<Long>>();
            var items = new ArrayList<InventoryItem>();
            var candidates = new HashMap<Authorization, Candidate>();
            jdbc.query("""
                    select a.app_id,a.tenant_id,a.id,a.version_no,a.credential_ciphertext,a.credential_key_version,
                           a.config_payload::text,a.secret_ref,a.sender_name,a.sender_address,a.priority,a.daily_quota,a.monthly_quota
                    from message_channel_account a where a.channel='DINGTALK' and
                        (a.credential_ciphertext is not null or a.credential_key_version is not null
                         or a.status='ENABLED' or exists (
                            select 1 from message_delivery d join message_request r on r.id=d.request_id and r.tenant_id=d.tenant_id
                            where d.channel='DINGTALK' and d.status in ('PENDING','SENDING','RETRYING')
                                and d.channel_account_id=a.id and d.tenant_id=a.tenant_id and r.source_app_id=a.app_id))
                    order by a.app_id,a.tenant_id,a.id
                    """, row -> {
                var owner = new CredentialScope(row.getLong(1), row.getLong(2));
                var accountId = row.getLong(3);
                var version = row.getLong(4);
                var nativeDigest = ConfiguredNotificationProviderBindingCatalog.legacyDingTalkRevisionDigest(accountId, version,
                        row.getString(7), row.getString(8), row.getString(6), row.getString(9), row.getString(10),
                        row.getObject(11, Integer.class), row.getObject(12, Integer.class), row.getObject(13, Integer.class));
                var account = new Account(owner, accountId, version, row.getString(5), row.getString(6), nativeDigest);
                var key = List.of(owner.appId(), owner.tenantId(), account.id());
                var grant = grants.get(key);
                seen.add(key);
                var route = new Route(owner, account.id(), URI.create(grant == null ? DEFAULT_TARGET : grant.publicEndpoint()),
                        1, null, null);
                var slots = grant != null && grant.signingRequired() ? List.of(Slot.TOKEN, Slot.SIGNING) : List.of(Slot.TOKEN);
                for (var slot : slots) {
                    var authorization = new Authorization(new SourceCoordinate(slot.purpose, owner, account.id(), null, null, account.revision()),
                            MaterialOrigin.ENCRYPTED_RECORD, owner,
                            new BindingPlan(owner, TYPE, slot.purpose, route.policy(slot), slot.scheme, 1, false));
                    items.add(new InventoryItem(authorization, account.matches(grant)));
                    candidates.put(authorization, new Candidate(account, grant, route, slot));
                }
            });
            if (!seen.containsAll(grants.keySet())) throw failure("DINGTALK_LEGACY_GRANT_UNMATCHED");
            return new Inventory(List.copyOf(items), Map.copyOf(candidates));
        }

        @Override public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table async_job, message_request, message_delivery, message_channel_account,
                        notification_dingtalk_robot_credential in share row exclusive mode
                    """);
        }

        @Override public boolean quiescent(JdbcTemplate jdbc) { return DingTalkRobotCredentialCutover.quiescent(jdbc); }

        @Override public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            var item = candidate(authorization);
            var account = item.account();
            var grant = item.grant();
            String keyring = environment.apply(KEYRING);
            var keys = read(keyring, new TypeReference<Map<String, String>>() { });
            String oldKey = keys.get(account.keyVersion());
            if (oldKey == null) throw failure("DINGTALK_LEGACY_KEY_UNAVAILABLE");
            DingTalkRobotCredential legacy;
            DingTalkRobotTarget.LegacyTarget extracted;
            try {
                var cipher = new AesGcmMessageChannelCredentialCipher(account.keyVersion(), oldKey, Map.of());
                legacy = DingTalkRobotCredentialCodec.deserialize(cipher.decrypt(
                        new EncryptedMessageChannelCredential(account.ciphertext(), account.keyVersion())));
                extracted = DingTalkRobotTarget.legacyEndpoint(legacy.webhookUrl().toString());
            } catch (RuntimeException rejected) {
                throw failure("DINGTALK_LEGACY_MATERIAL_INVALID");
            }
            if (!extracted.endpoint().equals(item.route().endpoint())
                    || (legacy.signingSecret() != null) != grant.signingRequired()) {
                throw failure("DINGTALK_LEGACY_TARGET_OR_SIGNING_CHANGED");
            }
            if (item.slot() == Slot.TOKEN) return new CredentialMaterial.ApiKey(extracted.accessToken());
            byte[] key = legacy.signingSecret().getBytes(StandardCharsets.UTF_8);
            try {
                if (key.length > 1024) throw failure("DINGTALK_LEGACY_SIGNING_KEY_INVALID");
                return new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256,
                        Base64.getEncoder().encodeToString(key));
            } finally {
                Arrays.fill(key, (byte) 0);
            }
        }

        @Override public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            return candidate(authorization).route().consumer();
        }

        @Override public CredentialConsumerRef prepareConsumer(JdbcTemplate jdbc, Authorization authorization) {
            var route = candidate(authorization).route();
            var slots = new DingTalkRobotCredentialSlots(jdbc);
            var present = slots.find(route.owner(), route.accountId()).orElse(null);
            if (present == null || present.tokenId() == null && present.signingId() == null) {
                slots.stage(route);
            } else if (!present.endpoint().equals(route.endpoint()) || present.revision() != route.revision()) {
                throw failure("DINGTALK_LEGACY_TARGET_CHANGED");
            }
            return route.consumer();
        }

        @Override public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var item = candidate(authorization);
            if (!item.route().matches(item.slot(), binding)
                    || !new DingTalkRobotCredentialSlots(jdbc).attach(item.route(), item.slot(), binding.id())) {
                throw failure("DINGTALK_LEGACY_BINDING_MISMATCH");
            }
        }

        @Override public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var item = candidate(authorization);
            return new DingTalkRobotCredentialSlots(jdbc).find(item.route().owner(), item.route().accountId())
                    .filter(route -> route.matches(item.slot(), binding) && binding.id().equals(route.bindingId(item.slot())))
                    .isPresent();
        }

        @Override public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            if (!source.owner().equals(binding.scope()) || !source.owner().equals(binding.consumerScope())
                    || !new CredentialConsumerRef(TYPE, source.resourceId()).equals(binding.consumer())
                    || !source.kind().equals(binding.purpose())) return false;
            var slot = Arrays.stream(Slot.values()).filter(value -> value.purpose.equals(source.kind())).findFirst().orElse(null);
            return slot != null && new DingTalkRobotCredentialSlots(jdbc).detach(source.owner(), source.resourceId(), slot, binding.id());
        }

        @Override public void finishCutover(JdbcTemplate jdbc) {
            for (var entry : Objects.requireNonNull(frozen.get()).entrySet()) {
                if (evidence.get() == null || !evidence.get().permits(entry.getKey())) {
                    throw failure("DINGTALK_LEGACY_TARGET_UNAVAILABLE");
                }
                var item = entry.getValue();
                if (item.slot() != Slot.TOKEN) continue;
                var account = item.account();
                new DingTalkRobotCredentialSlots(jdbc).recordLegacyNativeReference(item.route(), account.version(), account.legacyNativeDigest());
                if (jdbc.update("""
                        update message_channel_account set credential_ciphertext=null,credential_key_version=null
                        where channel='DINGTALK' and id=? and app_id=? and tenant_id=? and version_no=?
                            and credential_ciphertext=? and credential_key_version=?
                        """, account.id(), account.owner().appId(), account.owner().tenantId(), account.version(),
                        account.ciphertext(), account.keyVersion()) != 1) throw failure("DINGTALK_LEGACY_SOURCE_CHANGED");
            }
        }

        private Candidate candidate(Authorization authorization) {
            var inventory = frozen.get();
            var item = inventory == null ? null : inventory.get(authorization);
            if (item == null || !item.account().matches(item.grant())) throw failure("DINGTALK_LEGACY_GRANT_DENIED");
            return item;
        }
    }

    private static <T> T read(String file, TypeReference<T> type) {
        if (file == null || file.isBlank()) throw failure("DINGTALK_LEGACY_SOURCE_FILE_UNAVAILABLE");
        try (var input = Files.newInputStream(Path.of(file))) {
            byte[] bytes = input.readNBytes(MAX_FILE_BYTES + 1);
            try {
                if (bytes.length > MAX_FILE_BYTES) throw failure("DINGTALK_LEGACY_SOURCE_FILE_INVALID");
                return Objects.requireNonNull(JSON.readValue(bytes, type));
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        } catch (Exception failure) {
            throw failure("DINGTALK_LEGACY_SOURCE_FILE_UNAVAILABLE");
        }
    }
}
