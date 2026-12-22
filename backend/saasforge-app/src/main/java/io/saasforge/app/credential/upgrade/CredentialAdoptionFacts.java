package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.Authorization;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.InventoryItem;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.MaterialOrigin;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.SourceCoordinate;
import io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.MaintenanceProof;
import io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.metadata.MetadataScope;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.JSON;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

/** Database facts for a single registered adoption batch. The caller owns the offline transaction. */
final class CredentialAdoptionFacts {
    enum State { STAGED, IMPORTED, VERIFIED, VERIFIED_EMPTY, CUTOVER }
    enum EntryStatus { IMPORTED, VERIFIED }
    record Batch(long id, State state, String stageVersion, String manifest, int sourceCount) { }
    record Entry(long id, long attemptId, SourceCoordinate source, String manifest, String authorizationDigest,
            MaterialOrigin origin, CredentialScope targetScope, long materialVersion, long credentialId, long bindingId,
            long bindingGeneration, CredentialConsumerRef consumer, JsonNode authorizedBinding, EntryStatus status,
            String importedBy) { }

    private static final String ENTRIES = """
            select id,adoption_attempt_id,source_kind,source_owner_scope,app_id,tenant_id,source_id,source_namespace,
                source_code,source_revision,manifest_sha256,source_authorization_sha256,source_origin,target_owner_scope,
                target_app_id,target_tenant_id,source_material_version,target_credential_id,target_binding_id,
                target_binding_generation,target_consumer_type,target_consumer_id,authorized_binding::text,
                status,upgrade_run_reference
            from credential_import_entry where adoption_batch_code=? and adoption_attempt_id=?
            """;

    private final JdbcTemplate jdbc;
    private final String batchCode;

    CredentialAdoptionFacts(JdbcTemplate jdbc, String batchCode) {
        this.jdbc = jdbc;
        this.batchCode = batchCode;
    }

    Batch batch(boolean lock) {
        return jdbc.query("""
                select id,state,stage_version,manifest_sha256,source_count
                from credential_adoption_batch where batch_code=? and execution_scope='PLATFORM'
                    and superseded_by_attempt_id is null
                """ + (lock ? "for update" : ""), (rs, row) -> new Batch(rs.getLong(1), State.valueOf(rs.getString(2)),
                rs.getString(3), rs.getString(4), rs.getInt(5)), batchCode).stream().findFirst().orElse(null);
    }

    Batch stage(long id, State state, String checkpoint, String manifest, int sourceCount, MaintenanceProof proof) {
        requireOne(jdbc.update("""
                insert into credential_adoption_batch(id,batch_code,execution_scope,stage_version,manifest_sha256,
                    source_count,state,stage_execution_reference,stage_maintenance_expires_at,staged_at)
                values(?,?,'PLATFORM',?,?,?,?,?,?,clock_timestamp())
                """, id, batchCode, checkpoint, manifest, sourceCount, state.name(), proof.executionReference(),
                Timestamp.from(proof.expiresAt())));
        return new Batch(id, state, checkpoint, manifest, sourceCount);
    }

    void supersede(Batch batch, long successor, MaintenanceProof proof) {
        requireOne(jdbc.update("""
                update credential_adoption_batch set superseded_by_attempt_id=?, superseded_execution_reference=?,
                    superseded_at=clock_timestamp()
                where id=? and batch_code=? and state=? and manifest_sha256=? and superseded_by_attempt_id is null
                    and state<>'CUTOVER'
                """, successor, proof.executionReference(), batch.id(), batchCode, batch.state().name(), batch.manifest()));
    }

    void advance(Batch batch, Phase phase, State next, MaintenanceProof proof) {
        String columns = switch (phase) {
            case IMPORT -> "import_execution_reference=?,import_maintenance_expires_at=?,imported_at=clock_timestamp()";
            case VERIFY -> "verify_execution_reference=?,verify_maintenance_expires_at=?,verified_at=clock_timestamp()";
            case CUTOVER -> "cutover_execution_reference=?,cutover_maintenance_expires_at=?,cutover_at=clock_timestamp()";
            default -> throw failure("PHASE_INVALID");
        };
        requireOne(jdbc.update("""
                update credential_adoption_batch set state=?, %s where id=? and batch_code=?
                    and execution_scope='PLATFORM' and superseded_by_attempt_id is null
                    and state=? and stage_version=? and manifest_sha256=? and source_count=?
                """.formatted(columns), next.name(), proof.executionReference(), Timestamp.from(proof.expiresAt()),
                batch.id(), batchCode, batch.state().name(), batch.stageVersion(), batch.manifest(), batch.sourceCount()));
    }

    void recordFailure(Phase phase, Long attempt, String manifest, String code, MaintenanceProof proof) {
        jdbc.update("""
                update credential_adoption_batch set last_failure_phase=?,last_failure_code=?,
                    last_failure_execution_reference=?,last_failed_at=clock_timestamp()
                where batch_code=? and superseded_by_attempt_id is null and state not in ('VERIFIED_EMPTY','CUTOVER')
                    and (?::bigint is null or id=?)
                    and (?='RESTAGE' or manifest_sha256=?)
                """, phase.name(), code, proof.executionReference(), batchCode, attempt, attempt, phase.name(), manifest);
    }

    void recordInvalidatedEmpty(Batch observed, Phase phase, String code, MaintenanceProof proof) {
        requireOne(jdbc.update("""
                update credential_adoption_batch set last_failure_phase=?,last_failure_code=?,
                    last_failure_execution_reference=?,last_failed_at=clock_timestamp()
                where id=? and batch_code=? and execution_scope='PLATFORM' and superseded_by_attempt_id is null
                    and state='VERIFIED_EMPTY' and source_count=0 and stage_version=? and manifest_sha256=?
                """, phase.name(), code, proof.executionReference(), observed.id(), batchCode, observed.stageVersion(),
                observed.manifest()));
    }

    int entryCount(Batch batch) {
        return jdbc.queryForObject("""
                select count(*) from credential_import_entry where adoption_batch_code=? and adoption_attempt_id=?
                """, Integer.class, batchCode, batch.id());
    }

    List<Entry> entries(Batch batch) {
        return jdbc.query(ENTRIES + " order by id for update", CredentialAdoptionFacts::entry, batchCode, batch.id());
    }

    Entry entry(Batch batch, Authorization grant) {
        var source = grant.source();
        var owner = source.owner();
        return jdbc.query(ENTRIES + """
                    and source_kind=? and source_owner_scope=?
                    and app_id is not distinct from ? and tenant_id is not distinct from ?
                    and source_id is not distinct from ? and source_namespace is not distinct from ?
                    and source_code is not distinct from ? and source_revision=? for update
                """, CredentialAdoptionFacts::entry, batchCode, batch.id(), source.kind(), owner.ownerScope().name(),
                owner.appId(), owner.tenantId(), source.resourceId(), source.namespace(), source.code(),
                source.revision()).stream().findFirst().orElseThrow(() -> failure("IMPORT_FACT_MISSING"));
    }

    private static Entry entry(ResultSet rs, int row) throws SQLException {
        var source = new SourceCoordinate(rs.getString("source_kind"),
                scope(rs, "source_owner_scope", "app_id", "tenant_id"), rs.getObject("source_id", Long.class),
                rs.getString("source_namespace"), rs.getString("source_code"), rs.getString("source_revision"));
        return new Entry(rs.getLong("id"), rs.getLong("adoption_attempt_id"), source, rs.getString("manifest_sha256"),
                rs.getString("source_authorization_sha256"), MaterialOrigin.valueOf(rs.getString("source_origin")),
                scope(rs, "target_owner_scope", "target_app_id", "target_tenant_id"), rs.getLong("source_material_version"),
                rs.getLong("target_credential_id"), rs.getLong("target_binding_id"), rs.getLong("target_binding_generation"),
                new CredentialConsumerRef(rs.getString("target_consumer_type"), rs.getLong("target_consumer_id")),
                JSON.readTree(rs.getString("authorized_binding")), EntryStatus.valueOf(rs.getString("status")),
                rs.getString("upgrade_run_reference"));
    }

    private static CredentialScope scope(ResultSet rs, String owner, String app, String tenant) throws SQLException {
        return new CredentialScope(MetadataScope.valueOf(rs.getString(owner)), rs.getObject(app, Long.class),
                rs.getObject(tenant, Long.class));
    }

    void insert(long id, Batch batch, InventoryItem item, CredentialBinding binding, String authorizationDigest,
            MaintenanceProof proof) {
        var grant = item.authorization();
        var source = grant.source();
        var owner = source.owner();
        var target = grant.targetScope();
        requireOne(jdbc.update("""
                insert into credential_import_entry(id,adoption_batch_code,adoption_attempt_id,app_id,tenant_id,source_kind,
                    source_owner_scope,source_id,source_namespace,source_code,source_revision,source_origin,
                    source_material_version,source_authorization_sha256,target_owner_scope,target_app_id,target_tenant_id,
                    target_credential_id,target_binding_id,target_binding_generation,target_consumer_type,target_consumer_id,
                    manifest_sha256,authorized_binding,upgrade_run_reference,status,created_at)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?,'IMPORTED',clock_timestamp())
                """, id, batchCode, batch.id(), owner.appId(), owner.tenantId(), source.kind(), owner.ownerScope().name(),
                source.resourceId(), source.namespace(), source.code(), source.revision(), grant.origin().name(),
                grant.binding().materialVersion(), authorizationDigest, target.ownerScope().name(), target.appId(),
                target.tenantId(), binding.credentialId(), binding.id(), binding.bindingGeneration(), binding.consumer().type(),
                binding.consumer().id(), batch.manifest(), JSON.writeValueAsString(grant.binding()), proof.executionReference()));
    }

    void verify(Entry entry, MaintenanceProof proof) {
        requireOne(jdbc.update("""
                update credential_import_entry set status='VERIFIED',verified_execution_reference=?,verified_at=clock_timestamp()
                where id=? and adoption_batch_code=? and adoption_attempt_id=? and manifest_sha256=? and status=?
                """, proof.executionReference(), entry.id(), batchCode, entry.attemptId(), entry.manifest(), entry.status().name()));
    }

    private static void requireOne(int changed) {
        if (changed != 1) throw failure("ADOPTION_FACT_CHANGED");
    }
}
