package io.saasforge.app.credential.upgrade;


import io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy;
import io.saasforge.app.credential.fileparsing.FileParseDeliveryCutover;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.fileparsing.adapter.delivery.JdbcFileParseDeliverySubscriptions;
import io.saasforge.fileparsing.application.delivery.FileParseDeliveryCredentials;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;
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
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.PURPOSE;
import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.SCHEME;
import static io.saasforge.app.credential.fileparsing.FileParseDeliveryCredentialPolicy.TYPE;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

/** Standalone offline reader for the old server-owned configuration and explicitly mapped resolver material. */
public final class FileParseDeliveryAdoptionFactory implements CredentialAdoptionSource.Factory {
    public static final String INVENTORY = "SAASFORGE_FILE_PARSE_DELIVERY_LEGACY_CONFIG";
    public static final String MATERIAL_MAP = "SAASFORGE_FILE_PARSE_DELIVERY_LEGACY_MATERIAL_MAP";
    private static final int MAX_CONFIG_BYTES = 1024 * 1024;
    private static final String SOURCE_KIND = "FILE_PARSE_STATIC_SUBSCRIPTION";
    private static final String NAMESPACE = "saasforge.file-parsing.delivery.subscriptions";
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    @Override public String batchCode() { return FileParseDeliveryCutover.BATCH; }

    @Override public CredentialAdoptionSource create(Function<String, String> environment) {
        return new Source(environment, new ThreadLocal<>());
    }

    private static Path requiredPath(Function<String, String> environment, String name) {
        try {
            String value = environment.apply(name);
            if (value != null && !value.isBlank()) return Path.of(value);
        } catch (RuntimeException invalid) {
            throw failure("FILE_PARSE_LEGACY_INVENTORY_UNAVAILABLE");
        }
        throw failure("FILE_PARSE_LEGACY_INVENTORY_UNAVAILABLE");
    }

    public record LegacySubscription(Long appId, Long tenantId, String code, URI endpoint, String credentialReference,
            Set<FileParseCompletionFact.Kind> kinds, Boolean active) {
        public LegacySubscription {
            new CredentialScope(appId, tenantId);
            FileParseDeliverySubscription.requireCode(code);
            if (credentialReference == null || credentialReference.isBlank() || credentialReference.length() > 200
                    || credentialReference.chars().anyMatch(Character::isISOControl)) {
                throw failure("FILE_PARSE_LEGACY_INVENTORY_INVALID");
            }
            definition(endpoint, kinds, Objects.requireNonNull(active));
        }

        private CredentialScope scope() { return new CredentialScope(appId, tenantId); }

        private FileParseDeliverySubscription.Definition definition() { return definition(endpoint, kinds, active); }

        private static FileParseDeliverySubscription.Definition definition(URI endpoint,
                Set<FileParseCompletionFact.Kind> kinds, boolean active) {
            return new FileParseDeliverySubscription.Definition(endpoint, kinds, active,
                    "http".equalsIgnoreCase(endpoint.getScheme()));
        }

        @Override public String toString() { return "LegacyFileParseDelivery[redacted]"; }
    }

    private record Coordinate(CredentialScope owner, String code) { }
    private record Snapshot(List<LegacySubscription> subscriptions, Map<String, String> variables) { }

    private record Source(Function<String, String> environment, ThreadLocal<Snapshot> frozen)
            implements CredentialAdoptionSource {
        @Override public String batchCode() { return FileParseDeliveryCutover.BATCH; }
        @Override public String stageVersion() { return FileParseDeliveryCutover.STAGE; }

        @Override public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            var snapshot = load();
            if (TransactionSynchronizationManager.isSynchronizationActive()
                    && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
                frozen.set(snapshot);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) { frozen.remove(); }
                });
            }
            boolean staged = tableExists(jdbc, "file_parse_delivery_subscription");
            var repository = new JdbcFileParseDeliverySubscriptions(jdbc);
            return snapshot.subscriptions().stream().map(source -> {
                var variable = snapshot.variables().get(source.credentialReference());
                var previous = staged ? repository.findByCode(source.appId(), source.tenantId(), source.code()) : Optional.<FileParseDeliverySubscription>empty();
                long revision = previous.map(row -> row.definition().equals(source.definition()) ? row.versionNo()
                        : Math.addExact(row.versionNo(), 1)).orElse(0L);
                return new InventoryItem(authorization(source, variable, revision), variable != null);
            }).toList();
        }

        @Override public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("lock table async_job, file_parse_delivery_subscription in share row exclusive mode");
        }

        @Override public boolean quiescent(JdbcTemplate jdbc) {
            return !FileParseDeliveryCutover.hasLegacyWork(jdbc);
        }

        @Override public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization grant) {
            var snapshot = frozenSnapshot();
            var source = exact(snapshot, grant);
            String variable = snapshot.variables().get(source.credentialReference());
            if (variable == null) throw failure("MATERIAL_MISSING");
            String value = environment.apply(variable);
            if (value == null || value.isBlank()) throw failure("MATERIAL_MISSING");
            byte[] bytes;
            try {
                if (value.length() > 16384) throw new IllegalArgumentException();
                bytes = Base64.getDecoder().decode(value);
            } catch (IllegalArgumentException invalid) {
                throw failure("FILE_PARSE_LEGACY_MATERIAL_INVALID");
            }
            try {
                if (bytes.length < FileParseDeliveryCredentials.MINIMUM_SIGNING_KEY_BYTES) throw failure("FILE_PARSE_LEGACY_MATERIAL_INVALID");
                return new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256,
                        Base64.getEncoder().encodeToString(bytes));
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }

        @Override public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization grant) {
            var source = exact(frozenSnapshot(), grant);
            var row = previous(jdbc, source).filter(subscription -> grant.binding().policy().equals(
                    FileParseDeliveryCredentialPolicy.policy(subscription))).orElseThrow(() -> failure("TARGET_CHANGED"));
            return FileParseDeliveryCredentialPolicy.consumer(row);
        }

        @Override public CredentialConsumerRef prepareConsumer(JdbcTemplate jdbc, Authorization grant) {
            var source = exact(frozenSnapshot(), grant);
            var current = previous(jdbc, source);
            if (current.isPresent() && current.orElseThrow().bindingId() != null) throw failure("TARGET_CHANGED");
            return new CredentialConsumerRef(TYPE, current.map(FileParseDeliverySubscription::id)
                    .orElseGet(MybatisPlusIdGenerator::nextId));
        }

        @Override public void attachBinding(JdbcTemplate jdbc, Authorization grant, CredentialBinding binding) {
            var source = exact(frozenSnapshot(), grant);
            var subscriptions = new JdbcFileParseDeliverySubscriptions(jdbc);
            var before = previous(jdbc, source).orElse(null);
            var row = new FileParseDeliverySubscription(binding.consumer().id(), source.appId(), source.tenantId(),
                    source.code(), source.definition(), grant.binding().policy().revision(), binding.id(), importedLoopbackDigest(source));
            if (!FileParseDeliveryCredentialPolicy.owns(row, binding)) throw failure("TARGET_CHANGED");
            if (before == null) {
                if (!subscriptions.insert(row, binding.boundBy(), binding.boundAt())) throw failure("TARGET_CHANGED");
            } else if (before.bindingId() != null || !row.id().equals(before.id())) {
                throw failure("TARGET_CHANGED");
            } else if (row.versionNo() == before.versionNo() && row.definition().equals(before.definition())
                    && Objects.equals(row.importedLoopbackEndpointDigest(), before.importedLoopbackEndpointDigest())) {
                if (!subscriptions.changeBinding(before, null, binding.id())) throw failure("TARGET_CHANGED");
            } else if (!subscriptions.replace(row, before.versionNo(), binding.boundBy(), binding.boundAt())) {
                throw failure("TARGET_CHANGED");
            }
        }

        @Override public boolean bindingMatches(JdbcTemplate jdbc, Authorization grant, CredentialBinding binding) {
            var source = exact(frozenSnapshot(), grant);
            return previous(jdbc, source).filter(row -> FileParseDeliveryCredentialPolicy.owns(row, binding)
                    && Objects.equals(importedLoopbackDigest(source), row.importedLoopbackEndpointDigest())).isPresent();
        }

        @Override public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            var repository = new JdbcFileParseDeliverySubscriptions(jdbc);
            var row = repository.lock(source.owner().appId(), source.owner().tenantId(), binding.consumer().id());
            if (row.isEmpty()) return false;
            var current = row.orElseThrow();
            return current.code().equals(source.code()) && FileParseDeliveryCredentialPolicy.owns(current, binding)
                    && repository.changeBinding(current, binding.id(), null);
        }

        private static String importedLoopbackDigest(LegacySubscription source) {
            var definition = source.definition();
            return definition.allowLoopbackHttp() ? definition.endpointDigest() : null;
        }

        private static Optional<FileParseDeliverySubscription> previous(JdbcTemplate jdbc, LegacySubscription source) {
            return new JdbcFileParseDeliverySubscriptions(jdbc).findByCode(source.appId(), source.tenantId(), source.code());
        }

        private LegacySubscription exact(Snapshot snapshot, Authorization grant) {
            return snapshot.subscriptions().stream().filter(source -> authorization(source,
                    snapshot.variables().get(source.credentialReference()), grant.binding().policy().revision()).equals(grant))
                    .findFirst().orElseThrow(() -> failure("SOURCE_CHANGED"));
        }

        @Override public void finishCutover(JdbcTemplate jdbc) {
            if (!frozenSnapshot().equals(load())) throw failure("SOURCE_CHANGED");
        }

        private Snapshot frozenSnapshot() {
            var snapshot = frozen.get();
            if (snapshot == null) throw failure("SOURCE_INVENTORY_NOT_LOCKED");
            return snapshot;
        }

        private Snapshot load() {
            var subscriptions = read(requiredPath(environment, INVENTORY), new TypeReference<List<LegacySubscription>>() { });
            var variables = read(requiredPath(environment, MATERIAL_MAP), new TypeReference<Map<String, String>>() { });
            var identities = new HashSet<Coordinate>();
            var references = new HashSet<String>();
            for (var source : subscriptions) {
                if (source == null || !identities.add(new Coordinate(source.scope(), source.code()))) {
                    throw failure("FILE_PARSE_LEGACY_INVENTORY_INVALID");
                }
                references.add(source.credentialReference());
            }
            if (!references.containsAll(variables.keySet()) || variables.values().stream().anyMatch(variable ->
                    variable == null || !variable.matches("[A-Z][A-Z0-9_]{0,127}"))) {
                throw failure("FILE_PARSE_LEGACY_MATERIAL_MAP_INVALID");
            }
            return new Snapshot(List.copyOf(subscriptions), Map.copyOf(variables));
        }
    }

    private static CredentialAdoptionSource.Authorization authorization(LegacySubscription source, String variable, long revision) {
        var scope = source.scope();
        var definition = source.definition();
        String identity = digest(definition.digest() + "\n" + source.credentialReference() + "\n" + variable);
        var coordinate = new CredentialAdoptionSource.SourceCoordinate(SOURCE_KIND, scope, null, NAMESPACE, source.code(), identity);
        return new CredentialAdoptionSource.Authorization(coordinate, CredentialAdoptionSource.MaterialOrigin.DEPLOYMENT_VARIABLE,
                scope, new CredentialAdoptionSource.BindingPlan(scope, TYPE, PURPOSE,
                        FileParseDeliveryCredentialPolicy.policy(definition, revision), SCHEME, 1, false));
    }

    private static boolean tableExists(JdbcTemplate jdbc, String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, table));
    }

    private static String digest(String value) {
        try {
            return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8));
        } catch (IllegalStateException unavailable) {
            throw failure("FILE_PARSE_LEGACY_DIGEST_UNAVAILABLE");
        }
    }

    private static <T> T read(Path path, TypeReference<T> type) {
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(MAX_CONFIG_BYTES + 1);
            try {
                if (bytes.length > MAX_CONFIG_BYTES) throw failure("FILE_PARSE_LEGACY_INVENTORY_INVALID");
                return Objects.requireNonNull(JSON.readValue(bytes, type));
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        } catch (java.io.IOException | RuntimeException invalid) {
            throw failure("FILE_PARSE_LEGACY_INVENTORY_UNAVAILABLE");
        }
    }
}
