package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.storage.StorageCredentialPolicy;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.file.adapter.persistence.jdbc.JdbcStorageWriteRepository;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.retention.adapter.asynctask.DataRetentionAsyncJobHandler;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.JSON;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

/** Offline File owner registration. Never constructs an application storage client from predecessor secrets. */
public final class StorageCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    public static final String STAGE = "20261110230500";
    static final String INVENTORY = "SAASFORGE_STORAGE_LEGACY_INVENTORY_FILE";
    private static final int MAX_INVENTORY_BYTES = 8 * 1024 * 1024;
    private static final int MAX_MATERIAL_BYTES = 8192;

    @Override public String batchCode() { return StorageCredentialPolicy.TYPE; }

    @Override public CredentialAdoptionSource create(Function<String, String> environment) {
        String configured = environment.apply(INVENTORY);
        var deployment = configured == null ? new Deployment(List.of(), List.of())
                : readFile(configured, MAX_INVENTORY_BYTES, Deployment.class, "STORAGE_LEGACY_INVENTORY_INVALID");
        return new Source(deployment, environment);
    }

    record Deployment(List<TargetReference> targets, List<Origin> origins) {
        Deployment {
            targets = List.copyOf(targets);
            origins = List.copyOf(origins);
            if (targets.size() > 100 || origins.size() > 100_000
                    || targets.stream().filter(TargetReference::current).count() != (targets.isEmpty() ? 0 : 1)) {
                throw failure("STORAGE_LEGACY_INVENTORY_INVALID");
            }
        }
    }

    record Origin(long fileId, long tenantId, long sourceAppId, long bindingId, long targetRevisionId) {
        Origin {
            if (fileId <= 0 || tenantId <= 0 || sourceAppId <= 0 || bindingId <= 0 || targetRevisionId <= 0)
                throw failure("STORAGE_ORIGIN_UNPROVEN");
        }
    }

    record TargetReference(long revisionId, String provider, String bucket, String endpoint, String region,
            String boundedReadRegion, long platformTenantId, boolean current, String accessKeyEnv, String secretKeyEnv,
            String materialFile) {
        TargetReference {
            boolean environment = accessKeyEnv != null && secretKeyEnv != null;
            if (platformTenantId <= 0 || environment == (materialFile != null)
                    || (accessKeyEnv == null) != (secretKeyEnv == null)
                    || environment && (!envName(accessKeyEnv) || !envName(secretKeyEnv) || accessKeyEnv.equals(secretKeyEnv))) {
                throw failure("STORAGE_LEGACY_MATERIAL_REFERENCE_INVALID");
            }
            if (materialFile != null) controlledPath(materialFile, "STORAGE_LEGACY_MATERIAL_REFERENCE_INVALID");
            if ("MINIO".equals(provider) && boundedReadRegion != null && boundedReadRegion.isBlank()) boundedReadRegion = null;
        }

        Target target() {
            return new Target(revisionId, provider, bucket, endpoint, region, boundedReadRegion);
        }

        private static boolean envName(String value) {
            return value.matches("[A-Z_][A-Z0-9_]{0,127}");
        }

        CredentialAdoptionSource.MaterialOrigin materialOrigin() {
            return materialFile == null ? CredentialAdoptionSource.MaterialOrigin.DEPLOYMENT_VARIABLE
                    : CredentialAdoptionSource.MaterialOrigin.CONTROLLED_FILE;
        }

        boolean materialAvailable(Function<String, String> environment) {
            return materialFile == null ? available(environment.apply(accessKeyEnv)) && available(environment.apply(secretKeyEnv))
                    : Files.isRegularFile(Path.of(materialFile), LinkOption.NOFOLLOW_LINKS);
        }

        CredentialMaterial material(Function<String, String> environment) {
            var material = materialFile == null ? new Material(environment.apply(accessKeyEnv), environment.apply(secretKeyEnv))
                    : readFile(materialFile, MAX_MATERIAL_BYTES, Material.class, "STORAGE_LEGACY_MATERIAL_UNAVAILABLE");
            try {
                if (!available(material.accessKey()) || !available(material.secretKey())) return null;
                return "MINIO".equals(provider)
                        ? new CredentialMaterial.AwsAccessKey(material.accessKey(), material.secretKey(), null, null)
                        : new CredentialMaterial.CloudAccessKey(CredentialMaterial.CloudVendor.TENCENT,
                                material.accessKey(), material.secretKey(), null, null);
            } catch (RuntimeException invalid) {
                throw failure("STORAGE_LEGACY_MATERIAL_INVALID");
            }
        }
    }

    record Material(String accessKey, String secretKey) { }

    private static boolean available(String value) { return value != null && !value.isBlank(); }

    private static Path controlledPath(String name, String code) {
        try {
            var path = Path.of(name);
            if (path.isAbsolute() && path.equals(path.normalize())) return path;
        } catch (RuntimeException invalid) {
            throw failure(code);
        }
        throw failure(code);
    }

    private static <T> T readFile(String name, int limit, Class<T> type, String code) {
        var path = controlledPath(name, code);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw failure(code);
        try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = stream.readNBytes(limit + 1);
            try {
                if (bytes.length > limit) throw failure(code);
                return JSON.readValue(bytes, type);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        } catch (RuntimeException | IOException invalid) {
            throw failure(code);
        }
    }

    private static final class Source implements CredentialAdoptionSource {
        private final Deployment deployment;
        private final Function<String, String> environment;
        private final ThreadLocal<Map<Long, StorageLegacyInventory.Candidate>> snapshot = new ThreadLocal<>();

        Source(Deployment deployment, Function<String, String> environment) {
            this.deployment = deployment;
            this.environment = environment;
        }

        @Override public String batchCode() { return StorageCredentialPolicy.TYPE; }
        @Override public String stageVersion() { return STAGE; }

        @Override public InventoryPreparation prepareInventory(JdbcTemplate jdbc) {
            return snapshot::remove;
        }

        @Override public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table file_asset, file_binding, data_retention_hold, sys_app, sys_tenant, async_job,
                        file_storage_write_obligation, file_storage_target_selection, file_storage_target_revision
                    in share row exclusive mode nowait
                    """);
        }

        @Override public boolean quiescent(JdbcTemplate jdbc) {
            // The shared PLATFORM maintenance proof attests stopped predecessor processes. The inventory
            // fence prevents SQL state changes during verification. Issued upload grants remain explicit pins.
            return !Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from async_job where job_type=? and status='RUNNING')
                    """, Boolean.class, DataRetentionAsyncJobHandler.JOB_TYPE));
        }

        @Override public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            var items = StorageLegacyInventory.load(jdbc, deployment);
            var repository = new JdbcStorageWriteRepository(jdbc);
            for (var item : items.values()) {
                var registered = repository.findGlobalTarget(item.target().revisionId());
                if (registered.isPresent()) requireStagedTarget(jdbc, item, registered.orElseThrow(), false);
            }
            snapshot.set(items);
            return items.values().stream().map(candidate -> new InventoryItem(candidate.authorization(),
                    candidate.reference().materialAvailable(environment))).toList();
        }

        private StorageLegacyInventory.Candidate candidate(Authorization authorization) {
            var items = snapshot.get();
            var item = items == null ? null : items.get(authorization.source().resourceId());
            if (item == null || !item.authorization().equals(authorization)) throw failure("STORAGE_LEGACY_SOURCE_CHANGED");
            return item;
        }

        @Override public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            return candidate(authorization).reference().material(environment);
        }

        @Override public CredentialConsumerRef prepareConsumer(JdbcTemplate jdbc, Authorization authorization, String executionReference) {
            var item = candidate(authorization);
            var repository = new JdbcStorageWriteRepository(jdbc);
            var existing = repository.findGlobalTarget(item.target().revisionId());
            if (existing.isPresent()) {
                requireStagedTarget(jdbc, item, existing.orElseThrow(), true);
            } else {
                repository.registerLegacyTarget(item.target(),
                        Execution.platform(item.reference().platformTenantId(), executionReference));
            }
            return consumer(jdbc, authorization);
        }

        private void requireStagedTarget(JdbcTemplate jdbc, StorageLegacyInventory.Candidate item, Target registered,
                boolean importing) {
            // An operator registration or a matching endpoint alone does not establish this attempt's authority.
            // During reimport the original registration must be witnessed by a retired, superseded import.
            if (!registered.equals(item.target()) || !Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from file_storage_target_revision t
                        join credential_import_entry i on i.source_id=t.id and i.target_consumer_id=t.id
                            and i.adoption_batch_code=? and i.source_kind=i.adoption_batch_code
                            and i.source_owner_scope='GLOBAL' and i.target_owner_scope='GLOBAL'
                            and i.target_consumer_type=i.adoption_batch_code
                            and i.upgrade_run_reference=t.registered_execution_reference
                        join credential_adoption_batch a on a.id=i.adoption_attempt_id and a.batch_code=i.adoption_batch_code
                            and a.stage_version=? and a.execution_scope='PLATFORM' and a.state in ('IMPORTED','VERIFIED')
                            and a.manifest_sha256=i.manifest_sha256
                        join credential_binding b on b.id=i.target_binding_id and b.credential_id=i.target_credential_id
                            and b.binding_generation=i.target_binding_generation
                            and b.consumer_type=i.target_consumer_type and b.consumer_id=t.id and b.use_purpose=?
                            and b.owner_scope='GLOBAL' and b.consumer_owner_scope='GLOBAL'
                            and b.consumer_policy_revision=t.id and b.security_configuration_digest=?
                            and b.fixed_material_version=i.source_material_version and b.authentication_scheme=?
                            and b.bound_by_type='SYSTEM' and b.bound_execution_reference=i.upgrade_run_reference
                        where t.id=? and t.registered_tenant_id=? and t.registered_by_type='SYSTEM'
                            and (not ? or (a.superseded_by_attempt_id is not null and b.status='UNBOUND')))
                    """, Boolean.class, batchCode(), STAGE, StorageCredentialPolicy.OBJECTS,
                    item.authorization().binding().policy().securityConfigurationDigest(),
                    item.authorization().binding().scheme().name(), registered.revisionId(), item.reference().platformTenantId(), importing))) {
                throw failure("STORAGE_LEGACY_TARGET_CONFLICT");
            }
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from credential_binding live
                        where live.consumer_type=? and live.consumer_id=? and live.status='ACTIVE'
                            and (? or not exists(select 1 from credential_import_entry i
                                join credential_adoption_batch a on a.id=i.adoption_attempt_id and a.batch_code=i.adoption_batch_code
                                    and a.stage_version=? and a.execution_scope='PLATFORM' and a.state in ('IMPORTED','VERIFIED')
                                    and a.superseded_by_attempt_id is null and a.manifest_sha256=i.manifest_sha256
                                where i.adoption_batch_code=live.consumer_type and i.target_consumer_type=live.consumer_type
                                    and i.target_consumer_id=live.consumer_id and i.target_binding_id=live.id
                                    and i.target_credential_id=live.credential_id and i.target_binding_generation=live.binding_generation
                                    and i.upgrade_run_reference=live.bound_execution_reference and live.use_purpose=?)))
                    """, Boolean.class, batchCode(), registered.revisionId(), importing, STAGE, StorageCredentialPolicy.OBJECTS))) {
                throw failure("STORAGE_LEGACY_TARGET_CONFLICT");
            }
        }

        @Override public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            var target = candidate(authorization).target();
            if (!new JdbcStorageWriteRepository(jdbc).globalTarget(target.revisionId()).equals(target)) throw failure("TARGET_CHANGED");
            return StorageCredentialPolicy.consumer(target);
        }

        @Override public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            for (var pin : candidate(authorization).pins()) {
                var origin = pin.origin();
                if (jdbc.update("""
                        insert into file_storage_legacy_pin(credential_binding_id,file_id,tenant_id,source_app_id,binding_id,
                            target_revision_id,file_code,object_key,native_object_path,idempotency_key,source_status,upload_mode,upload_expires_at,source_fingerprint)
                        values(?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                        """, binding.id(), origin.fileId(), origin.tenantId(), origin.sourceAppId(), origin.bindingId(), origin.targetRevisionId(),
                        pin.fileCode(), pin.objectKey(), pin.nativeObjectPath(), pin.idempotencyKey(), pin.status(), pin.mode(), pin.uploadExpiresAt(), pin.fingerprint()) != 1)
                    throw failure("STORAGE_LEGACY_PIN_CONFLICT");
            }
        }

        @Override public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var item = candidate(authorization);
            var stored = jdbc.query("""
                    select file_id,tenant_id,source_app_id,binding_id,target_revision_id,file_code,object_key,native_object_path,
                        idempotency_key,source_status,upload_mode,upload_expires_at,source_fingerprint
                    from file_storage_legacy_pin where credential_binding_id=? order by file_id
                    """, (rs, row) -> new StorageLegacyInventory.Pin(
                    new Origin(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)),
                    rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11),
                    rs.getObject(12, java.time.OffsetDateTime.class), rs.getString(13)), binding.id());
            return item.pins().equals(stored);
        }

        @Override public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            // Staged pins remain evidence for this attempt. Reimport can reuse an exact retired target
            // registration under a new binding. Never retire anything used by actual File storage.
            return CredentialScope.global().equals(source.owner()) && Objects.equals(source.resourceId(), binding.consumer().id())
                    && !Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists(select 1 from file_storage_target_selection where selected_binding_id=? or selected_revision_id=?)
                            or exists(select 1 from file_storage_write_obligation where target_revision_id=?)
                        """, Boolean.class, binding.id(), binding.consumer().id(), binding.consumer().id()));
        }

        @Override public void finishCutover(JdbcTemplate jdbc) {
            // No stage can attest old network effects or activate File owner support for this proof.
            throw failure("STORAGE_OWNER_CUTOVER_REQUIRED");
        }
    }
}
