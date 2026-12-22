package io.saasforge.app.credential.upgrade;


import io.saasforge.app.credential.im.ImChannelCredentialCutover;
import io.saasforge.app.credential.im.ImChannelCredentialSlots;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.INGRESS;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.OUTBOUND;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.SCHEME;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.TYPE;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.consumer;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.imScope;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.owns;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.policy;
import static io.saasforge.app.credential.im.ImChannelCredentialPolicy.scope;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.digest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

/** Adopts each exact legacy signed registration into two independently authorized native HMAC bindings. */
public final class ImChannelCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    public static final String INVENTORY = "SAASFORGE_IM_LEGACY_GRANTS";
    private static final int MAX_FILE_BYTES = 1024 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    @Override public String batchCode() { return ImChannelCredentialCutover.BATCH; }

    @Override public CredentialAdoptionSource create(Function<String, String> environment) {
        return new Source(environment, new ThreadLocal<>());
    }

    private record Coordinate(String reference, Long app, Long tenant, String destination) {
        static Coordinate from(EnvironmentImSecretResolver.Grant grant) {
            return new Coordinate(grant.reference(), grant.appId(), grant.tenantId(), grant.destination());
        }
    }

    private record Candidate(ImChannel channel, EnvironmentImSecretResolver.Grant grant) { }
    private record Inventory(Map<CredentialAdoptionSource.Authorization, Candidate> candidates) { }

    private record Source(Function<String, String> environment, ThreadLocal<Inventory> frozen) implements CredentialAdoptionSource {
        @Override public String batchCode() { return ImChannelCredentialCutover.BATCH; }
        @Override public String stageVersion() { return ImChannelCredentialCutover.STAGE; }

        @Override public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            var grants = new HashMap<Coordinate, EnvironmentImSecretResolver.Grant>();
            for (var grant : configured()) {
                if (grants.putIfAbsent(Coordinate.from(grant), grant) != null) throw failure("IM_LEGACY_GRANT_AMBIGUOUS");
            }
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from im_delivery d left join im_channel c on c.id=d.channel_id
                        and c.tenant_id=d.tenant_id and c.source_app_id=d.source_app_id
                        where d.state in ('PENDING','RETRYABLE','HELD','CLAIMED') and c.id is null)
                        or exists(select 1 from im_dispatch d left join im_conversation v on v.id=d.conversation_id
                            and v.tenant_id=d.tenant_id and v.source_app_id=d.source_app_id
                            left join im_channel c on c.id=v.channel_id and c.tenant_id=v.tenant_id and c.source_app_id=v.source_app_id
                            where d.state in ('QUEUED','CLAIMED','ACTIVE') and c.id is null)
                    """, Boolean.class))) throw failure("IM_LEGACY_ELIGIBLE_CHANNEL_MISSING");
            var matched = new HashSet<Coordinate>();
            var candidates = new HashMap<Authorization, Candidate>();
            var items = new ArrayList<InventoryItem>();
            jdbc.query("""
                    select id, tenant_id, source_app_id, public_key, type, status, definition_id, alias, secret_reference,
                        destination, receiver_dedupe, created_by, updated_by, created_at, updated_at, version
                    from im_channel where type='SIGNED_HTTP' or secret_reference is not null order by source_app_id,tenant_id,id
                    """, row -> {
                var channel = channel(row);
                if (channel.type() != ImChannelType.SIGNED_HTTP) throw failure("IM_LEGACY_NATIVE_REFERENCE");
                String reference = row.getString("secret_reference");
                var coordinate = new Coordinate(reference, channel.sourceAppId(), channel.tenantId(), channel.destination());
                var deployed = grants.get(coordinate);
                matched.add(coordinate);
                var owner = scope(channel);
                for (String purpose : List.of(INGRESS, OUTBOUND)) {
                    var target = policy(channel, purpose);
                    var revision = "v" + channel.version() + "-" + digest(List.of(coordinate,
                            deployed == null ? "" : deployed.environmentVariable(), channel.status(), target));
                    var authorization = new Authorization(new SourceCoordinate(purpose, owner, channel.id(), null, null, revision),
                            MaterialOrigin.DEPLOYMENT_VARIABLE, owner, new BindingPlan(owner, TYPE, purpose, target, SCHEME, 1, false));
                    items.add(new InventoryItem(authorization, deployed != null));
                    candidates.put(authorization, new Candidate(channel, deployed));
                }
            });
            if (!matched.containsAll(grants.keySet())) throw failure("IM_LEGACY_GRANT_UNMATCHED");
            if (TransactionSynchronizationManager.isSynchronizationActive()
                    && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
                frozen.set(new Inventory(Map.copyOf(candidates)));
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) { frozen.remove(); }
                });
            }
            return List.copyOf(items);
        }

        @Override public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table async_job, im_conversation, im_dispatch, im_delivery, im_channel,
                        im_external_binding, im_channel_credential_binding in share row exclusive mode
                    """);
        }

        @Override public boolean quiescent(JdbcTemplate jdbc) { return ImChannelCredentialCutover.quiescent(jdbc); }

        @Override public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            var item = candidate(authorization);
            var grant = item.grant();
            byte[] key;
            try {
                key = new EnvironmentImSecretResolver(List.of(grant), environment)
                        .resolve(imScope(item.channel()), grant.reference(), item.channel().destination());
            } catch (io.saasforge.im.core.ImException invalid) {
                throw failure("IM_LEGACY_MATERIAL_UNAVAILABLE");
            }
            try {
                return new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256,
                        Base64.getEncoder().encodeToString(key));
            } finally {
                Arrays.fill(key, (byte) 0);
            }
        }

        @Override public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            return io.saasforge.app.credential.im.ImChannelCredentialPolicy.consumer(candidate(authorization).channel());
        }

        @Override public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var channel = candidate(authorization).channel();
            String purpose = authorization.binding().purpose();
            if (!owns(channel, purpose, binding)) throw failure("IM_LEGACY_BINDING_MISMATCH");
            new ImChannelCredentialSlots(jdbc).insert(channel, purpose, binding.id());
        }

        @Override public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var channel = candidate(authorization).channel();
            String purpose = authorization.binding().purpose();
            return owns(channel, purpose, binding)
                    && new ImChannelCredentialSlots(jdbc).find(channel, purpose).filter(binding.id()::equals).isPresent();
        }

        @Override public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            var owner = source.owner();
            if (!owner.equals(binding.scope()) || !owner.equals(binding.consumerScope())
                    || !new CredentialConsumerRef(TYPE, source.resourceId()).equals(binding.consumer())
                    || !source.kind().equals(binding.purpose())) return false;
            return jdbc.update("""
                    delete from im_channel_credential_binding where tenant_id=? and source_app_id=?
                        and channel_id=? and purpose=? and binding_id=?
                    """, owner.tenantId(), owner.appId(), source.resourceId(), source.kind(), binding.id()) == 1;
        }

        @Override public void finishCutover(JdbcTemplate jdbc) {
            jdbc.update("update im_channel set secret_reference=null where type='SIGNED_HTTP' and secret_reference is not null");
        }

        private Candidate candidate(Authorization authorization) {
            var inventory = Objects.requireNonNull(frozen.get(), "IM_LEGACY_INVENTORY_UNFENCED");
            var item = inventory.candidates().get(authorization);
            if (item == null || item.grant() == null) throw failure("IM_LEGACY_GRANT_DENIED");
            return item;
        }

        private List<EnvironmentImSecretResolver.Grant> configured() {
            try (var input = Files.newInputStream(Path.of(environment.apply(INVENTORY)))) {
                byte[] data = input.readNBytes(MAX_FILE_BYTES + 1);
                if (data.length > MAX_FILE_BYTES) throw failure("IM_LEGACY_INVENTORY_INVALID");
                return Objects.requireNonNull(JSON.readValue(data, new TypeReference<>() { }));
            } catch (Exception invalid) {
                throw failure("IM_LEGACY_INVENTORY_UNAVAILABLE");
            }
        }

        private static ImChannel channel(ResultSet row) throws SQLException {
            return new ImChannel(row.getLong("id"), row.getLong("tenant_id"), row.getLong("source_app_id"),
                    row.getString("public_key"), ImChannelType.valueOf(row.getString("type")),
                    ImChannelStatus.valueOf(row.getString("status")), row.getLong("definition_id"),
                    row.getString("alias"), row.getString("destination"), row.getBoolean("receiver_dedupe"),
                    row.getLong("created_by"), row.getLong("updated_by"), row.getTimestamp("created_at").toInstant(),
                    row.getTimestamp("updated_at").toInstant(), row.getLong("version"));
        }
    }
}
