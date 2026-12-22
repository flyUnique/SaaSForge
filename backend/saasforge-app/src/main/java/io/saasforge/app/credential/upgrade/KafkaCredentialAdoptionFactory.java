package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.broker.BrokerCredentialPolicy.Slot;
import io.saasforge.app.credential.broker.BrokerCredentialSlots;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.crypto.AesGcmCredentialCipher;
import io.saasforge.security.crypto.EncryptedCredential;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static io.saasforge.app.credential.broker.BrokerCredentialPolicy.TYPE;
import static io.saasforge.app.credential.broker.BrokerCredentialPolicy.owner;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

/** Imports frozen Broker envelopes using the original revision coordinates and the owning protocol purpose. */
public final class KafkaCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    static final String KEY_FILE = "SAASFORGE_MESSAGING_LEGACY_CREDENTIAL_KEY_FILE";
    private static final int MAX_KEY_FILE_BYTES = 64 * 1024;
    private static final tools.jackson.databind.ObjectMapper JSON = JsonContractSupport.strictMapper();
    private static final String SELECT = """
            select r.id,r.scope,r.app_id,r.connection_id,r.revision_no,r.settings_payload,r.changed_by,r.created_at,c.broker_type,
                   r.credential_ciphertext,r.credential_nonce,r.credential_key_version
            from messaging_connection_revision r join messaging_connection c
                on c.id=r.connection_id and c.scope=r.scope and c.app_id is not distinct from r.app_id
            where
            """;

    @Override public String batchCode() { return TYPE; }

    @Override
    public CredentialAdoptionSource create(Function<String, String> environment) { return new Source(environment, false); }

    public static final class Native implements CredentialAdoptionSource.Factory {
        @Override public String batchCode() { return BrokerCredentialSlots.NATIVE_BATCH; }
        @Override public CredentialAdoptionSource create(Function<String, String> environment) { return new Source(environment, true); }
    }

    private record Keys(String activeKeyVersion, Map<String, String> keys) { }

    private record Source(Function<String, String> environment, boolean nativeProtocols) implements CredentialAdoptionSource {
        @Override public String batchCode() { return nativeProtocols ? BrokerCredentialSlots.NATIVE_BATCH : TYPE; }
        @Override public String stageVersion() { return nativeProtocols ? BrokerCredentialSlots.NATIVE_STAGE : BrokerCredentialSlots.STAGE; }

        private String eligible() { return nativeProtocols ? BrokerCredentialSlots.NATIVE_ELIGIBLE : BrokerCredentialSlots.LEGACY_ELIGIBLE; }

        private String code(String suffix) { return (nativeProtocols ? "NATIVE_BROKER" : "KAFKA") + "_LEGACY_" + suffix; }

        private Slot slot(String type) {
            return Arrays.stream(Slot.values())
                    .filter(slot -> (slot != Slot.KAFKA) == nativeProtocols && slot.consumerType().equals(type))
                    .findFirst().orElseThrow(() -> failure(code("SOURCE_CHANGED")));
        }

        @Override
        public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            var revisions = jdbc.query(SELECT + eligible() + " order by r.id", Source::read);
            var file = keyFile();
            boolean available = file != null && Files.isRegularFile(file) && Files.isReadable(file);
            return revisions.stream().flatMap(revision -> Arrays.stream(Slot.values())
                    .filter(slot -> (slot != Slot.KAFKA) == nativeProtocols && slot.applies(revision.settings()))
                    .map(slot -> new InventoryItem(authorization(revision, slot), available && revision.credential() != null))).toList();
        }

        @Override
        public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table async_job,messaging_connection,messaging_connection_revision,messaging_configuration_action,
                        messaging_binding,messaging_binding_revision,messaging_subscription,messaging_subscription_revision,
                        messaging_async_job_target,messaging_outbox_message,messaging_consume_log,
                        messaging_subscription_observation,messaging_broker_credential_revision in share row exclusive mode
                    """);
        }

        @Override
        public boolean quiescent(JdbcTemplate jdbc) {
            return Boolean.TRUE.equals(jdbc.queryForObject("""
                    select not exists(select 1 from messaging_outbox_message m join messaging_connection c on c.id=m.connection_id
                        where c.broker_type in (%s) and m.status='SENDING')
                    and not exists(select 1 from messaging_consume_log m join messaging_connection c on c.id=m.connection_id
                        where c.broker_type in (%s) and m.status='PROCESSING')
                    and not exists(select 1 from messaging_async_job_target t join messaging_connection c on c.id=t.connection_id
                        join async_job j on j.job_id=t.job_id and j.tenant_id=t.tenant_id and j.source_app_id is not distinct from t.source_app_id where c.broker_type in (%s) and j.status='RUNNING')
                    and not exists(select 1 from messaging_subscription_observation o join messaging_subscription_revision r
                        on r.id=o.subscription_revision_id join messaging_connection c on c.id=r.connection_id
                        where c.broker_type in (%s) and o.state in ('STARTING','RUNNING','DRAINING','STOPPING')
                            and o.heartbeat_at > current_timestamp - interval '1 minute')
                    """.formatted(protocols(), protocols(), protocols(), protocols()), Boolean.class));
        }

        private String protocols() { return nativeProtocols ? "'ROCKETMQ','RABBITMQ'" : "'KAFKA'"; }

        @Override
        public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization grant) {
            var revision = requireRevision(jdbc, grant);
            var keys = new LinkedHashMap<String, byte[]>();
            try {
                var file = keyFile();
                if (file == null || revision.credential() == null) throw failure(code("MATERIAL_UNAVAILABLE"));
                try (var input = Files.newInputStream(file)) {
                    var bytes = input.readNBytes(MAX_KEY_FILE_BYTES + 1);
                    try {
                        if (bytes.length > MAX_KEY_FILE_BYTES) throw failure(code("MATERIAL_UNAVAILABLE"));
                        var config = JSON.readValue(bytes, Keys.class);
                        config.keys().forEach((version, value) -> keys.put(version, Base64.getDecoder().decode(value)));
                        var cipher = new AesGcmMessagingCredentialCipher(new AesGcmCredentialCipher(keys,
                                config.activeKeyVersion(), new SecureRandom()));
                        var material = cipher.decrypt(revision.owner(), revision.connectionId(), revision.id(), revision.settings().brokerType(),
                                revision.credential());
                        return slot(grant.source().kind()).adopt(material);
                    } finally { Arrays.fill(bytes, (byte) 0); }
                }
            } catch (IOException | RuntimeException unavailable) {
                throw failure(code("MATERIAL_UNAVAILABLE"));
            } finally { keys.values().forEach(key -> Arrays.fill(key, (byte) 0)); }
        }

        @Override
        public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization grant) {
            return slot(grant.source().kind()).consumer(requireRevision(jdbc, grant));
        }

        @Override
        public void attachBinding(JdbcTemplate jdbc, Authorization grant, CredentialBinding binding) {
            var revision = requireRevision(jdbc, grant);
            var slot = slot(grant.source().kind());
            if (!matches(revision, slot, binding)) throw failure(code("BINDING_MISMATCH"));
            new BrokerCredentialSlots(jdbc).insert(revision, slot, binding.id());
        }

        @Override
        public boolean bindingMatches(JdbcTemplate jdbc, Authorization grant, CredentialBinding binding) {
            var revision = requireRevision(jdbc, grant);
            var slot = slot(grant.source().kind());
            return matches(revision, slot, binding)
                    && new BrokerCredentialSlots(jdbc).find(revision, slot).filter(binding.id()::equals).isPresent();
        }

        @Override
        public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            var slot = slot(source.kind());
            if (!source.owner().equals(binding.scope()) || !source.owner().equals(binding.consumerScope())
                    || !slot.consumerType().equals(binding.consumer().type()) || !slot.purpose().equals(binding.purpose())
                    || !source.resourceId().equals(binding.consumer().id())) return false;
            // An aborted pre-cutover link is invisible to the old runtime. Keep the legacy envelope and every native pin.
            String base = """
                    delete from messaging_broker_credential_revision
                    where scope=? and app_id is not distinct from cast(? as bigint) and broker_type=?
                        and connection_revision_id=? and binding_id=?
                    """;
            if (slot == Slot.KAFKA) {
                return jdbc.update(base, source.owner().ownerScope().name(), source.owner().appId(), slot.broker().name(),
                        source.resourceId(), binding.id()) == 1;
            }
            return jdbc.update(base + " and binding_purpose=?", source.owner().ownerScope().name(), source.owner().appId(),
                    slot.broker().name(), source.resourceId(), binding.id(), slot.purpose()) == 1;
        }

        private Path keyFile() {
            String reference = environment.apply(KEY_FILE);
            if (reference == null || reference.isBlank()) return null;
            var file = Path.of(reference);
            if (!file.isAbsolute()) throw failure(code("KEY_FILE_INVALID"));
            return file;
        }

        private MessagingConnectionRevision requireRevision(JdbcTemplate jdbc, Authorization grant) {
            var slot = slot(grant.source().kind());
            return jdbc.query(SELECT + eligible() + """
                    and r.scope=? and r.app_id is not distinct from cast(? as bigint) and r.id=?
                    """, Source::read, grant.source().owner().ownerScope().name(), grant.source().owner().appId(),
                    grant.source().resourceId()).stream().findFirst()
                    .filter(revision -> slot.applies(revision.settings()) && authorization(revision, slot).equals(grant))
                    .orElseThrow(() -> failure(code("SOURCE_CHANGED")));
        }

        private static Authorization authorization(MessagingConnectionRevision revision, Slot slot) {
            var scope = owner(revision);
            var policy = slot.policy(revision);
            String version = revision.credential() == null ? "missing" : revision.credential().keyVersion();
            // Preserve the already delivered Kafka manifest coordinate.
            String coordinate = slot == Slot.KAFKA
                    ? Sha256Digests.framed("messaging-kafka-legacy-v1", revision.connectionId().toString(), revision.id().toString(),
                            policy.securityConfigurationDigest(), version)
                    : Sha256Digests.framed("messaging-broker-legacy-v1", slot.consumerType(), revision.connectionId().toString(),
                            revision.id().toString(), policy.securityConfigurationDigest(), version);
            return new Authorization(new SourceCoordinate(slot.consumerType(), scope, revision.id(), null, null, coordinate),
                    MaterialOrigin.ENCRYPTED_RECORD, scope,
                    new BindingPlan(scope, slot.consumerType(), slot.purpose(), policy, slot.scheme(), 1, true));
        }

        private static boolean matches(MessagingConnectionRevision revision, Slot slot, CredentialBinding binding) {
            return owner(revision).equals(binding.scope()) && binding.scope().equals(binding.consumerScope())
                    && slot.consumer(revision).equals(binding.consumer())
                    && slot.purpose().equals(binding.purpose()) && slot.scheme() == binding.scheme()
                    && Long.valueOf(1).equals(binding.fixedMaterialVersion()) && slot.policy(revision).equals(binding.consumerPolicy());
        }

        private static MessagingConnectionRevision read(ResultSet row, int index) throws SQLException {
            String ciphertext = row.getString("credential_ciphertext");
            var encrypted = ciphertext == null ? null : new EncryptedCredential(ciphertext, row.getString("credential_nonce"),
                    row.getString("credential_key_version"));
            var metadata = new MetadataOwner(MetadataScope.valueOf(row.getString("scope")), row.getObject("app_id", Long.class), null);
            var settings = JSON.readValue(row.getString("settings_payload"), BrokerConnectionSettings.class);
            if (settings.brokerType() != MessageBrokerType.valueOf(row.getString("broker_type"))) {
                throw failure("BROKER_LEGACY_SOURCE_CHANGED");
            }
            return new MessagingConnectionRevision(row.getLong("id"), metadata, row.getLong("connection_id"),
                    row.getLong("revision_no"), settings, encrypted, row.getLong("changed_by"), row.getTimestamp("created_at").toInstant());
        }
    }
}
