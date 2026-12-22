package io.saasforge.app.credential.upgrade;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.saasforge.app.credential.upgrade.CredentialAdoptionFacts.Batch;
import io.saasforge.app.credential.upgrade.CredentialAdoptionFacts.Entry;
import io.saasforge.app.credential.upgrade.CredentialAdoptionFacts.EntryStatus;
import io.saasforge.app.credential.upgrade.CredentialAdoptionFacts.State;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.Authorization;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.BindingPlan;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.InventoryItem;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.SourceCoordinate;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.adapter.transaction.SpringCredentialUnitOfWork;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Explicit offline coordinator. The application runtime does not construct this command. */
final class CredentialConsumerAdoptionCommand {
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .build();
    private static final int MAX_SOURCES = 10_000;

    enum Phase {
        PREFLIGHT, STAGE, RESTAGE, IMPORT, VERIFY, CUTOVER;

        boolean requiresAttempt() { return this != PREFLIGHT && this != STAGE; }
    }

    record MaintenanceProof(String executionReference, Instant expiresAt) {
        MaintenanceProof {
            if (executionReference == null || !executionReference.matches("credential-adoption:[A-Za-z0-9._:/-]{1,170}")
                    || expiresAt == null) {
                throw failure("MAINTENANCE_REQUIRED");
            }
        }
    }

    record Manifest(List<Authorization> authorizations) {
        Manifest {
            if (authorizations == null || authorizations.size() > MAX_SOURCES) throw failure("MANIFEST_INVALID");
            authorizations = authorizations.stream().sorted(Comparator.comparing(JSON::writeValueAsString)).toList();
            var coordinates = new HashSet<SourceCoordinate>();
            for (var item : authorizations) {
                if (!coordinates.add(item.source())) throw failure("MANIFEST_DUPLICATE_SOURCE");
            }
        }

        String digest() { return CredentialConsumerAdoptionCommand.digest(authorizations); }
    }

    record Report(String state, String code, List<InventoryItem> inventory, int affected, boolean reentry, String attemptId) {
        @JsonProperty("ready")
        public boolean ready() { return code == null; }
    }

    // A permit is minted only for an exact source in the locked offline import transaction.
    static final class ImportPermit {
        private final Authorization authorization;
        private final String authorizationDigest;
        private final long attemptId;
        private final MetadataMaintenanceActor actor;

        private ImportPermit(Authorization authorization, String authorizationDigest, long attemptId, MetadataMaintenanceActor actor) {
            this.authorization = authorization;
            this.authorizationDigest = authorizationDigest;
            this.attemptId = attemptId;
            this.actor = actor;
        }

        static ImportPermit forLockedSource(Authorization authorization, long attemptId, MaintenanceProof proof) {
            return new ImportPermit(authorization, digest(authorization), attemptId,
                    MetadataMaintenanceActor.system(proof.executionReference()));
        }

        Authorization authorization() { return authorization; }
        String authorizationDigest() { return authorizationDigest; }
        long attemptId() { return attemptId; }
        MetadataMaintenanceActor actor() { return actor; }
    }

    private final DataSource source;
    private final CredentialAdoptionSource adapter;
    private final String stage;
    private final Map<String, String> keys;
    private final String activeKey;
    private final Clock clock;
    private final Supplier<Long> ids;

    CredentialConsumerAdoptionCommand(DataSource source, CredentialAdoptionSource adapter, Map<String, String> keys,
            String activeKey, Clock clock, Supplier<Long> ids) {
        this.source = Objects.requireNonNull(source);
        this.adapter = Objects.requireNonNull(adapter);
        this.keys = Map.copyOf(keys);
        this.activeKey = activeKey;
        this.clock = Objects.requireNonNull(clock);
        this.ids = Objects.requireNonNull(ids);
        CredentialConsumerRef.requireType(adapter.batchCode());
        stage = adapter.stageVersion();
        if (stage == null || !stage.matches("[0-9]{14}")) {
            throw failure("SCHEMA_STAGE_INVALID");
        }
    }

    Report run(Phase phase, Manifest manifest, MaintenanceProof proof, Long attemptId) {
        try {
            Objects.requireNonNull(phase);
            Objects.requireNonNull(manifest);
            if (phase == Phase.PREFLIGHT) return preflight(manifest);
            if (proof == null) throw failure("MAINTENANCE_REQUIRED");
            return CredentialUpgradeLock.exclusiveOnConnection(source, connection -> {
                var session = new Session(source, new SingleConnectionDataSource(connection, true),
                        adapter, stage, keys, activeKey, clock, ids);
                return session.run(phase, manifest, proof, attemptId);
            }, () -> failure("ADOPTION_ALREADY_RUNNING"), () -> failure("ADOPTION_DATABASE_LOCK_FAILED"));
        } catch (Throwable denied) {
            return rejected(safeCode(denied));
        }
    }

    private Report preflight(Manifest manifest) {
        var manager = new DataSourceTransactionManager(source);
        manager.setEnforceReadOnly(true);
        var readOnly = new TransactionTemplate(manager);
        readOnly.setReadOnly(true);
        readOnly.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var jdbc = new JdbcTemplate(source);
        try (var preparation = adapter.prepareInventory(jdbc)) {
            return executeSanitized(readOnly, () -> {
                var inventory = inventory(adapter, jdbc);
                Batch batch = Boolean.TRUE.equals(jdbc.queryForObject(
                        "select to_regclass('credential_adoption_batch') is not null", Boolean.class))
                        ? new CredentialAdoptionFacts(jdbc, adapter.batchCode()).batch(false) : null;
                return new Report("PREFLIGHT", inventoryIssue(inventory, manifest), inventory, 0, false,
                        batch == null ? null : Long.toString(batch.id()));
            });
        }
    }

    static <T> T executeSanitized(TransactionTemplate template, Supplier<T> action) {
        return template.execute(status -> sanitized(action));
    }

    private static <T> T sanitized(Supplier<T> action) {
        try {
            return action.get();
        } catch (Throwable denied) {
            // TransactionTemplate logs the throwable used for rollback at DEBUG.
            throw failure(safeCode(denied));
        }
    }

    static List<InventoryItem> inventory(CredentialAdoptionSource adapter, JdbcTemplate jdbc) {
        var items = adapter.inventory(jdbc);
        if (items == null || items.size() > MAX_SOURCES) throw failure("SOURCE_INVENTORY_INVALID");
        var coordinates = new HashSet<SourceCoordinate>();
        for (var item : items) {
            if (!coordinates.add(item.authorization().source())) throw failure("SOURCE_INVENTORY_INVALID");
        }
        return items.stream().sorted(Comparator.comparing(item -> JSON.writeValueAsString(item.authorization()))).toList();
    }

    static String inventoryIssue(List<InventoryItem> inventory, Manifest manifest) {
        if (!inventory.stream().map(InventoryItem::authorization).toList().equals(manifest.authorizations())) {
            return "MANIFEST_MISMATCH";
        }
        return inventory.stream().anyMatch(item -> !item.materialAvailable()) ? "MATERIAL_MISSING" : null;
    }

    static String digest(Object metadata) {
        byte[] data = JSON.writeValueAsString(metadata).getBytes(StandardCharsets.UTF_8);
        try {
            return Sha256Digests.bytes(data);
        } catch (IllegalStateException unavailable) {
            throw new IllegalStateException("SHA256_UNAVAILABLE");
        }
    }

    static Report rejected(String code) {
        return new Report(null, code, List.of(), 0, false, null);
    }

    static String safeCode(Throwable denied) {
        if (denied instanceof InterruptedException) Thread.currentThread().interrupt();
        return denied instanceof AdoptionFailure failure ? failure.getMessage() : "ADOPTION_FAILED";
    }

    static RuntimeException failure(String code) {
        return new AdoptionFailure(code);
    }

    static void requireCurrent(JdbcTemplate jdbc, MaintenanceProof proof) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("select clock_timestamp() < ?", Boolean.class,
                Timestamp.from(proof.expiresAt())))) {
            throw failure("MAINTENANCE_EXPIRED");
        }
    }

    static void requireRegisteredOwner(JdbcTemplate jdbc, CredentialScope owner) {
        if (owner.appId() != null && jdbc.queryForList("select id from sys_app where id=? for key share",
                Long.class, owner.appId()).isEmpty()
                || owner.tenantId() != null && jdbc.queryForList("select id from sys_tenant where id=? for key share",
                        Long.class, owner.tenantId()).isEmpty()) {
            throw failure("OWNER_NOT_REGISTERED");
        }
    }

    private static final class AdoptionFailure extends RuntimeException {
        private AdoptionFailure(String code) {
            super(code, null, false, false);
        }
    }
    /** The lock session is the only connection used by the adoption transaction and owning adapter. */
    private static final class Session {
        private final JdbcTemplate jdbc;
        private final CredentialAdoptionSource adapter;
        private final String stage;
        private final CredentialAdoptionSchema schema;
        private final CredentialAdoptionFacts facts;
        private final CredentialAdoptionMaterialStore materialStore;
        private final TransactionTemplate transactions;
        private final SpringCredentialUnitOfWork credentialWork;
        private final Supplier<Long> ids;

        Session(DataSource migrationSource, SingleConnectionDataSource lockSession,
                CredentialAdoptionSource adapter, String stage, Map<String, String> keys, String activeKey, Clock clock,
                Supplier<Long> ids) {
            this.adapter = adapter;
            this.stage = stage;
            this.ids = ids;
            jdbc = new JdbcTemplate(lockSession);
            schema = new CredentialAdoptionSchema(migrationSource, jdbc);
            facts = new CredentialAdoptionFacts(jdbc, adapter.batchCode());
            var manager = new DataSourceTransactionManager(lockSession);
            transactions = new TransactionTemplate(manager);
            credentialWork = new SpringCredentialUnitOfWork(manager);
            materialStore = new CredentialAdoptionMaterialStore(jdbc, credentialWork, keys, activeKey, clock, ids);
        }

        Report run(Phase phase, Manifest manifest, MaintenanceProof proof, Long attemptId) {
            String manifestDigest = manifest.digest();
            requireCurrent(proof);
            try (var preparation = adapter.prepareInventory(jdbc)) {
                return executeSanitized(transactions, () -> mutate(phase, manifest, manifestDigest, proof, attemptId));
            } catch (RuntimeException denied) {
                String code = safeCode(denied);
                if (!schemaDenied(code)) {
                    try {
                        transactions.executeWithoutResult(status -> {
                            schema.lockAndValidate();
                            facts.recordFailure(phase, attemptId, manifestDigest, code, proof);
                        });
                    } catch (RuntimeException storageFailure) {
                        if (!schemaDenied(safeCode(storageFailure))) {
                            return rejected("ADOPTION_FAILURE_RECORD_UNAVAILABLE");
                        }
                    }
                }
                return rejected(code);
            }
        }

        private static boolean schemaDenied(String code) {
            return "SCHEMA_STAGE_INVALID".equals(code) || "SCHEMA_STAGE_BUSY".equals(code) || "STAGE_REQUIRED".equals(code);
        }

        private Report mutate(Phase phase, Manifest manifest, String manifestDigest, MaintenanceProof proof, Long attemptId) {
            schema.lockAndValidate();
            requireCurrent(proof);
            var batch = facts.batch(true);
            if (phase == Phase.CUTOVER && batch != null && batch.state() == State.CUTOVER) {
                requireIdentity(phase, batch, manifest, manifestDigest, attemptId);
                return completed(batch, State.CUTOVER, 0, true);
            }
            requirePhase(phase, batch);
            if (batch != null) requireIdentity(phase, batch, manifest, manifestDigest, attemptId);

            if (batch == null || batch.state() != State.VERIFIED_EMPTY) {
                return mutateOwner(phase, manifest, manifestDigest, proof, batch, null);
            }

            // Keep the schema and active-attempt locks above the savepoint used for the owner segment.
            var observation = new EmptyInventoryObservation();
            try {
                return credentialWork.nested(() -> sanitized(
                        () -> mutateOwner(phase, manifest, manifestDigest, proof, batch, observation)));
            } catch (RuntimeException denied) {
                if (!observation.invalidated) throw denied;
                String code = safeCode(denied);
                facts.recordInvalidatedEmpty(batch, phase, code, proof);
                return rejected(code);
            }
        }

        private Report mutateOwner(Phase phase, Manifest manifest, String manifestDigest, MaintenanceProof proof,
                Batch batch, EmptyInventoryObservation emptyObservation) {
            adapter.lockInventory(jdbc);
            requireQuiescence();
            requireCurrent(proof);
            var inventory = observeInventory(emptyObservation);
            String issue = inventoryIssue(inventory, manifest);
            if (issue != null) throw failure(issue);
            for (var item : inventory) {
                requireRegisteredOwner(jdbc, item.authorization().source().owner());
                requireRegisteredOwner(jdbc, item.authorization().targetScope());
                requireRegisteredOwner(jdbc, item.authorization().binding().consumerScope());
            }
            requireCurrent(proof);
            if (phase == Phase.STAGE || phase == Phase.RESTAGE) {
                return stage(phase, batch, inventory, manifestDigest, proof);
            }

            boolean importing = phase == Phase.IMPORT && batch.state() == State.STAGED;
            if (facts.entryCount(batch) != (importing ? 0 : batch.sourceCount())) throw failure("IMPORT_FACT_CHANGED");
            for (var item : inventory) {
                var grant = item.authorization();
                requireCurrent(proof);
                var material = adapter.readMaterial(jdbc, grant);
                if (material == null) throw failure("MATERIAL_MISSING");
                if (importing) importOne(batch, item, material, proof);
                else verifyOne(phase, batch, item, material, proof);
            }
            if (phase == Phase.CUTOVER) adapter.finishCutover(jdbc, batch.id(), proof.executionReference());
            requireQuiescence();
            requireCurrent(proof);
            State next = switch (phase) {
                case IMPORT -> State.IMPORTED;
                case VERIFY -> State.VERIFIED;
                case CUTOVER -> State.CUTOVER;
                default -> throw failure("PHASE_INVALID");
            };
            if (phase == Phase.IMPORT && !importing) return completed(batch, batch.state(), 0, true);
            facts.advance(batch, phase, next, proof);
            requireCurrent(proof);
            return completed(batch, next, inventory.size(), false);
        }

        private List<InventoryItem> observeInventory(EmptyInventoryObservation observation) {
            if (observation == null) return inventory(adapter, jdbc);
            try {
                var inventory = inventory(adapter, jdbc);
                observation.invalidated = !inventory.isEmpty();
                return inventory;
            } catch (Throwable denied) {
                observation.invalidated = true;
                throw failure(safeCode(denied));
            }
        }

        private static final class EmptyInventoryObservation {
            private boolean invalidated;
        }

        private Report stage(Phase phase, Batch batch, List<InventoryItem> inventory, String manifestDigest, MaintenanceProof proof) {
            if (phase == Phase.STAGE && batch != null) {
                if (batch.state() == State.VERIFIED_EMPTY) {
                    facts.advance(batch, Phase.VERIFY, State.VERIFIED_EMPTY, proof);
                    requireCurrent(proof);
                }
                return completed(batch, batch.state(), 0, true);
            }
            long nextId = ids.get();
            if (phase == Phase.RESTAGE) {
                retirePriorBindings(batch, proof);
                requireQuiescence();
                requireCurrent(proof);
                facts.supersede(batch, nextId, proof);
            }
            var state = inventory.isEmpty() ? State.VERIFIED_EMPTY : State.STAGED;
            var next = facts.stage(nextId, state, stage, manifestDigest, inventory.size(), proof);
            requireCurrent(proof);
            return completed(next, state, 0, false);
        }

        private void retirePriorBindings(Batch batch, MaintenanceProof proof) {
            var entries = facts.entries(batch);
            boolean imported = batch.state() == State.IMPORTED || batch.state() == State.VERIFIED;
            if (entries.size() != (imported ? batch.sourceCount() : 0)) throw failure("IMPORT_FACT_CHANGED");
            var actor = MetadataMaintenanceActor.system(proof.executionReference());
            for (var entry : entries) {
                requireCurrent(proof);
                var plan = JSON.treeToValue(entry.authorizedBinding(), BindingPlan.class);
                var grant = new Authorization(entry.source(), entry.origin(), entry.targetScope(), plan);
                requireEntry(batch, grant, entry);
                materialStore.retireStagedBinding(entry, plan, actor,
                        binding -> adapter.retireStagedBinding(jdbc, entry.source(), binding));
            }
        }

        private void importOne(Batch batch, InventoryItem item, CredentialMaterial material, MaintenanceProof proof) {
            var grant = item.authorization();
            var consumer = adapter.prepareConsumer(jdbc, grant, proof.executionReference());
            requireCurrent(proof);
            var permit = ImportPermit.forLockedSource(grant, batch.id(), proof);
            var binding = materialStore.create(permit, consumer, material);
            adapter.attachBinding(jdbc, grant, binding);
            var actual = materialStore.verify(grant, binding.credentialId(), binding.id(), binding.bindingGeneration(),
                    consumer, material, proof.executionReference());
            requireNativeBinding(grant, actual);
            facts.insert(ids.get(), batch, item, actual, permit.authorizationDigest(), proof);
        }

        private void verifyOne(Phase phase, Batch batch, InventoryItem item, CredentialMaterial material, MaintenanceProof proof) {
            var grant = item.authorization();
            var entry = facts.entry(batch, grant);
            requireEntry(batch, grant, entry);
            var binding = materialStore.verify(grant, entry.credentialId(), entry.bindingId(), entry.bindingGeneration(),
                    entry.consumer(), material, entry.importedBy());
            requireNativeBinding(grant, binding);
            if (phase == Phase.VERIFY) facts.verify(entry, proof);
        }

        private void requireNativeBinding(Authorization grant, CredentialBinding binding) {
            if (!binding.consumer().equals(adapter.consumer(jdbc, grant)) || !adapter.bindingMatches(jdbc, grant, binding)) {
                throw failure("TARGET_CHANGED");
            }
        }

        private static void requireEntry(Batch batch, Authorization grant, Entry entry) {
            if (entry.attemptId() != batch.id() || !entry.manifest().equals(batch.manifest())
                    || !entry.authorizationDigest().equals(digest(grant)) || !entry.targetScope().equals(grant.targetScope())
                    || entry.origin() != grant.origin() || !entry.source().equals(grant.source())
                    || entry.materialVersion() != grant.binding().materialVersion()
                    || !entry.authorizedBinding().equals(JSON.readTree(JSON.writeValueAsString(grant.binding())))
                    || batch.state() == State.VERIFIED && entry.status() != EntryStatus.VERIFIED) {
                throw failure("IMPORT_FACT_CHANGED");
            }
        }

        private void requireIdentity(Phase phase, Batch batch, Manifest manifest, String manifestDigest, Long attemptId) {
            if (!stage.equals(batch.stageVersion())) throw failure("SCHEMA_STAGE_INVALID");
            if (phase.requiresAttempt() && (attemptId == null || attemptId != batch.id())) {
                throw failure("ADOPTION_ATTEMPT_MISMATCH");
            }
            if (phase == Phase.RESTAGE) {
                if (batch.manifest().equals(manifestDigest)) throw failure("RESTAGE_MANIFEST_UNCHANGED");
            } else if (!batch.manifest().equals(manifestDigest) || batch.sourceCount() != manifest.authorizations().size()) {
                throw failure("MANIFEST_MISMATCH");
            }
        }

        private static void requirePhase(Phase phase, Batch batch) {
            if (phase == Phase.STAGE && (batch == null || batch.state() != State.CUTOVER)) return;
            if (batch == null) throw failure("STAGE_REQUIRED");
            boolean allowed = switch (phase) {
                case RESTAGE -> batch.state() != State.CUTOVER;
                case IMPORT -> batch.state() == State.STAGED || batch.state() == State.IMPORTED || batch.state() == State.VERIFIED;
                case VERIFY -> batch.state() == State.IMPORTED || batch.state() == State.VERIFIED;
                case CUTOVER -> batch.state() == State.VERIFIED;
                default -> false;
            };
            if (!allowed) throw failure("PHASE_INVALID");
        }

        private void requireQuiescence() {
            if (!adapter.quiescent(jdbc)) throw failure("SOURCE_NOT_QUIESCENT");
        }

        private void requireCurrent(MaintenanceProof proof) {
            CredentialConsumerAdoptionCommand.requireCurrent(jdbc, proof);
        }

        private static Report completed(Batch batch, State state, int affected, boolean reentry) {
            return new Report(state.name(), null, List.of(), affected, reentry, Long.toString(batch.id()));
        }
    }
}
