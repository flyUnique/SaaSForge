package io.saasforge.file.adapter.persistence.jdbc;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.StorageWriteObligation.Ownership;
import io.saasforge.file.domain.StorageWriteObligation.WireResult;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Identity;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.StorageWriteRepository;
import io.saasforge.file.port.ObjectMetadata;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Explicit scope on every obligation read/write. No file-key inference or ambient deployment lookup. */
public final class JdbcStorageWriteRepository implements StorageWriteRepository {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public JdbcStorageWriteRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
        named = new NamedParameterJdbcTemplate(jdbc);
    }

    public Instant now() { return jdbc.queryForObject("select clock_timestamp()", Timestamp.class).toInstant(); }

    public void registerTarget(Target target, Execution actor) {
        if (missingMinioBoundedRead(target)) throw new IllegalArgumentException("independent bounded-read region required");
        insertTarget(target, actor, false);
    }

    /** Offline adoption of an explicitly approved predecessor, including its known lack of bounded reads. */
    public void registerLegacyTarget(Target target, Execution actor) {
        if (actor.actorType() != FileActorType.SYSTEM || actor.sourceAppId() != null)
            throw new IllegalArgumentException("PLATFORM SYSTEM storage adoption required");
        insertTarget(target, actor, missingMinioBoundedRead(target));
    }

    private static boolean missingMinioBoundedRead(Target target) {
        return "MINIO".equals(target.provider()) && target.boundedReadRegion() == null;
    }

    private void insertTarget(Target target, Execution actor, boolean legacyBoundedReadUnavailable) {
        transaction();
        jdbc.update("""
                insert into file_storage_target_revision(id,metadata_scope,app_id,provider,bucket,endpoint,region,bounded_read_region,registered_at,
                    registered_tenant_id,registered_by_type,registered_by_id,registered_session_id,registered_execution_reference,registered_source_app_id%s)
                values(?,'GLOBAL',null,?,?,?,?,?,clock_timestamp(),?,?,?,?,?,?%s) on conflict(id) do nothing
                """.formatted(legacyBoundedReadUnavailable ? ",legacy_bounded_read_unavailable" : "",
                        legacyBoundedReadUnavailable ? ",true" : ""), target.revisionId(), target.provider(), target.bucket(), target.endpoint(), target.region(), target.boundedReadRegion(),
                actor.tenantId(), actor.actorType().name(), actor.actorId(), actor.sessionId(), actor.executionReference(), actor.sourceAppId());
        if (!globalTarget(target.revisionId()).equals(target)) throw new IllegalStateException("storage target revision conflict");
    }

    public Target globalTarget(Long revisionId) {
        return findGlobalTarget(revisionId).orElseThrow(() -> new IllegalStateException("registered storage target required"));
    }

    public Optional<Target> findGlobalTarget(Long revisionId) {
        return jdbc.query("select id,provider,bucket,endpoint,region,bounded_read_region from file_storage_target_revision where id=? and metadata_scope='GLOBAL' and app_id is null",
                (rs, index) -> target(rs), revisionId).stream().findFirst();
    }

    public void reserve(Identity identity, Execution actor) {
        transaction();
        var args = identity(identity)
                .addValue("executionTenant", actor.tenantId()).addValue("actorType", actor.actorType().name())
                .addValue("actorId", actor.actorId()).addValue("sessionId", actor.sessionId())
                .addValue("executionReference", actor.executionReference());
        named.update("""
                insert into file_storage_write_obligation(id,tenant_id,source_app_id,file_id,binding_id,target_revision_id,
                    object_key,file_code,biz_type,biz_id,biz_role,content_type,size_bytes,checksum_sha256,write_mode,presign_expires_at,
                    execution_tenant_id,requested_by_type,requested_by_id,requested_session_id,requested_execution_reference,idempotency_key,reserved_at)
                values(:id,:tenant,:app,:file,:binding,:target,:key,:code,:bizType,:bizId,:bizRole,:contentType,:size,:checksum,:mode,:expires,
                    :executionTenant,:actorType,:actorId,:sessionId,:executionReference,:idempotencyKey,clock_timestamp()) on conflict(id) do nothing
                """, args);
    }

    public Optional<StorageWriteObligation> find(Identity identity, boolean lock) {
        if (lock) transaction();
        return named.query("""
                select o.*,t.provider,t.bucket,t.endpoint,t.region,t.bounded_read_region from file_storage_write_obligation o
                join file_storage_target_revision t on t.id=o.target_revision_id and t.metadata_scope='GLOBAL' and t.app_id is null
                where o.id=:id and o.tenant_id=:tenant and o.source_app_id=:app
                """ + (lock ? " for update of o" : ""), identity(identity), (rs, index) -> row(rs)).stream().findFirst();
    }

    public Optional<StorageWriteObligation> findByIdempotency(Execution actor, String idempotencyKey) {
        return jdbc.query("""
                select o.*,t.provider,t.bucket,t.endpoint,t.region,t.bounded_read_region from file_storage_write_obligation o
                join file_storage_target_revision t on t.id=o.target_revision_id and t.metadata_scope='GLOBAL' and t.app_id is null
                where o.tenant_id=? and o.source_app_id=? and o.requested_by_type=?
                    and o.requested_by_id is not distinct from cast(? as bigint) and o.idempotency_key=?
                """, (rs, index) -> row(rs), actor.tenantId(), actor.sourceAppId(), actor.actorType().name(), actor.actorId(), idempotencyKey)
                .stream().findFirst();
    }

    public Optional<StorageWriteObligation> findOriginalByFileForInternalExecution(Long ownerTenantId, Long fileId) {
        return jdbc.query("""
                select o.*,t.provider,t.bucket,t.endpoint,t.region,t.bounded_read_region from file_storage_write_obligation o
                join file_storage_target_revision t on t.id=o.target_revision_id and t.metadata_scope='GLOBAL' and t.app_id is null
                where o.tenant_id=? and o.file_id=?
                """, (rs, index) -> row(rs), ownerTenantId, fileId).stream().findFirst();
    }

    public boolean hasOutstandingBusinessWrite(Long tenantId, Long sourceAppId, String bizType, String bizId, String bizRole) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_storage_write_obligation w
                    where w.tenant_id=? and w.source_app_id=? and w.biz_type=? and w.biz_id=? and w.biz_role=?
                      and w.ownership<>'CLEANED'
                      and (w.ownership<>'ADOPTED' or not exists(
                        select 1 from file_asset f where f.tenant_id=w.tenant_id and f.id=w.file_id
                          and f.status='DELETED' and f.object_deleted_at is not null and f.object_deletion_job_id is not null)))
                """, Boolean.class, tenantId, sourceAppId, Objects.requireNonNull(bizType),
                Objects.requireNonNull(bizId), Objects.requireNonNull(bizRole)));
    }

    @Override
    public List<String> findOpenSystemDirectReferences(Identity current, String encodedOwnerPrefix,
            String executionReferencePrefix, String directNoWireEvidence) {
        return jdbc.queryForList("""
                select w.biz_id from file_storage_write_obligation w
                where w.tenant_id=? and w.source_app_id=? and w.biz_type=? and w.biz_role=? and w.id<>?
                  and w.write_mode='DIRECT' and w.requested_by_type='SYSTEM' and w.requested_by_id is null
                  and w.requested_execution_reference=(? || w.biz_id) and starts_with(w.biz_id, ?)
                  and w.ownership in ('UNADOPTED','CLEANUP_CLAIMED') and w.wire_started_at is not null
                  and w.drain_evidence is distinct from ?
                """, String.class, current.ownerTenantId(), current.sourceAppId(), current.bizType(), current.bizRole(),
                current.obligationId(), executionReferencePrefix, encodedOwnerPrefix, directNoWireEvidence);
    }

    public List<StorageWriteObligation> findPending(Long tenantId, Long sourceAppId, Instant cutoff, Long afterId, int limit) {
        return jdbc.query("""
                select o.*,t.provider,t.bucket,t.endpoint,t.region,t.bounded_read_region from file_storage_write_obligation o
                join file_storage_target_revision t on t.id=o.target_revision_id and t.metadata_scope='GLOBAL' and t.app_id is null
                where o.tenant_id=? and o.source_app_id=? and o.ownership in ('UNADOPTED','CLEANUP_CLAIMED')
                    and o.reserved_at<=? and (cast(? as bigint) is null or o.id>?) order by o.id limit ?
                """, (rs, index) -> row(rs), tenantId, sourceAppId, Timestamp.from(cutoff), afterId, afterId, limit);
    }

    public List<StorageWriteObligation> findOrphans(Long tenantId, Long sourceAppId, Instant cutoff, Instant afterTime, Long afterFileId, int limit) {
        return jdbc.query("""
                select o.*,t.provider,t.bucket,t.endpoint,t.region,t.bounded_read_region from file_storage_write_obligation o
                join file_storage_target_revision t on t.id=o.target_revision_id and t.metadata_scope='GLOBAL' and t.app_id is null
                where o.tenant_id=? and o.source_app_id=? and o.ownership in ('UNADOPTED','CLEANUP_CLAIMED') and o.reserved_at<=?
                    and not exists(select 1 from file_asset a where a.tenant_id=o.tenant_id and a.id=o.file_id)
                    and (cast(? as timestamptz) is null or o.reserved_at>? or (o.reserved_at=? and o.file_id>?))
                order by o.reserved_at,o.file_id limit ?
                """, (rs, index) -> row(rs), tenantId, sourceAppId, Timestamp.from(cutoff),
                afterTime == null ? null : Timestamp.from(afterTime), afterTime == null ? null : Timestamp.from(afterTime),
                afterTime == null ? null : Timestamp.from(afterTime), afterFileId, limit);
    }

    public void admit(Identity identity, UUID token, Instant deadline) {
        update(identity, "dispatch_token=:token,dispatch_deadline=:deadline,admitted_at=clock_timestamp()",
                new MapSqlParameterSource().addValue("token", token).addValue("deadline", Timestamp.from(deadline)));
    }
    public void startDirectWire(Identity identity) {
        transaction();
        if (named.update("""
                update file_storage_write_obligation set wire_started_at=clock_timestamp()
                where id=:id and tenant_id=:tenant and source_app_id=:app and wire_started_at is null
                    and write_mode='DIRECT' and ownership='UNADOPTED' and wire_result='NONE'
                    and dispatch_deadline>clock_timestamp()
                """, identity(identity)) != 1) throw new IllegalStateException("original DIRECT wire permit already consumed or expired");
    }

    public void returned(Identity identity) {
        update(identity, """
                wire_result=case when wire_result='NONE' then 'RETURNED' else wire_result end,
                returned_at=coalesce(returned_at,clock_timestamp()),
                drained_at=case when write_mode='DIRECT' then coalesce(drained_at,clock_timestamp()) else drained_at end,
                drain_evidence=case when write_mode='DIRECT' then coalesce(drain_evidence,'ORIGINAL_PUT_RESPONSE') else drain_evidence end,
                drain_execution_reference=case when write_mode='DIRECT' and drained_at is null then requested_execution_reference else drain_execution_reference end,
                drain_by_type=case when write_mode='DIRECT' and drained_at is null then requested_by_type else drain_by_type end,
                drain_by_id=case when write_mode='DIRECT' and drained_at is null then requested_by_id else drain_by_id end,
                drain_session_id=case when write_mode='DIRECT' and drained_at is null then requested_session_id else drain_session_id end
                """, new MapSqlParameterSource());
    }
    public void unknown(Identity identity) {
        update(identity, "wire_result=case when wire_result='NONE' then 'UNKNOWN' else wire_result end", new MapSqlParameterSource());
    }
    public void drained(Identity identity, Execution actor, String evidence) {
        update(identity, """
                drained_at=clock_timestamp(),drain_evidence=:evidence,drain_by_type=:actorType,drain_by_id=:actorId,
                drain_session_id=:sessionId,drain_execution_reference=:executionReference
                """, actor(actor).addValue("evidence", evidence));
    }
    public void observed(Identity identity, ObjectMetadata metadata, Execution actor) {
        update(identity, """
                observed_at=clock_timestamp(),observed_by_type=:actorType,observed_by_id=:actorId,
                observed_session_id=:sessionId,observed_execution_reference=:executionReference,
                observed_content_type=:observedType,observed_size_bytes=:observedSize,observed_checksum_sha256=:observedChecksum
                """, actor(actor).addValue("observedType", metadata.contentType()).addValue("observedSize", metadata.sizeBytes())
                .addValue("observedChecksum", metadata.checksumSha256()));
    }
    public void adopt(Identity identity, Execution actor) {
        update(identity, """
                ownership='ADOPTED',adopted_at=clock_timestamp(),adopted_by_type=:actorType,adopted_by_id=:actorId,
                adopted_session_id=:sessionId,adopted_execution_reference=:executionReference
                """, actor(actor));
    }
    public void claimCleanup(Identity identity, UUID token, Long jobId) {
        update(identity, "ownership='CLEANUP_CLAIMED',cleanup_token=:token,cleanup_job_id=:job,cleanup_claimed_at=clock_timestamp()",
                new MapSqlParameterSource().addValue("token", token).addValue("job", jobId));
    }
    public void completeCleanup(Identity identity, Long executionJobId) {
        update(identity, "ownership='CLEANED',cleaned_at=coalesce(cleaned_at,clock_timestamp()),cleaned_job_id=:executionJob",
                new MapSqlParameterSource().addValue("executionJob", executionJobId));
    }

    private void update(Identity identity, String assignments, MapSqlParameterSource extra) {
        transaction();
        var args = identity(identity).addValues(extra.getValues());
        if (named.update("update file_storage_write_obligation set " + assignments
                + " where id=:id and tenant_id=:tenant and source_app_id=:app", args) != 1)
            throw new IllegalStateException("exact storage obligation unavailable");
    }
    private static void transaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new IllegalStateException("storage lifecycle requires a writable transaction");
    }
    private static MapSqlParameterSource actor(Execution actor) {
        return new MapSqlParameterSource().addValue("actorType", actor.actorType().name()).addValue("actorId", actor.actorId())
                .addValue("sessionId", actor.sessionId()).addValue("executionReference", actor.executionReference());
    }
    private static MapSqlParameterSource identity(Identity identity) {
        return new MapSqlParameterSource().addValue("id", identity.obligationId()).addValue("tenant", identity.ownerTenantId())
                .addValue("app", identity.sourceAppId()).addValue("file", identity.fileId()).addValue("binding", identity.bindingId())
                .addValue("target", identity.targetRevisionId()).addValue("key", identity.objectKey()).addValue("code", identity.fileCode())
                .addValue("bizType", identity.bizType()).addValue("bizId", identity.bizId()).addValue("bizRole", identity.bizRole())
                .addValue("contentType", identity.contentType()).addValue("size", identity.sizeBytes()).addValue("checksum", identity.checksumSha256())
                .addValue("idempotencyKey", identity.idempotencyKey()).addValue("mode", identity.mode().name()).addValue("expires", identity.presignExpiresAt() == null ? null : Timestamp.from(identity.presignExpiresAt()));
    }
    private static Target target(ResultSet rs) throws SQLException {
        return new Target(rs.getLong("id"), rs.getString("provider"), rs.getString("bucket"), rs.getString("endpoint"), rs.getString("region"), rs.getString("bounded_read_region"));
    }
    private static StorageWriteObligation row(ResultSet rs) throws SQLException {
        var identity = new Identity(rs.getLong("id"), rs.getLong("tenant_id"), rs.getLong("source_app_id"),
                rs.getLong("file_id"), rs.getLong("binding_id"), rs.getLong("target_revision_id"), rs.getString("object_key"),
                rs.getString("file_code"), rs.getString("biz_type"), rs.getString("biz_id"), rs.getString("biz_role"),
                rs.getString("content_type"), rs.getLong("size_bytes"), rs.getString("checksum_sha256"),
                Mode.valueOf(rs.getString("write_mode")), instant(rs, "presign_expires_at"), rs.getString("idempotency_key"));
        var target = new Target(identity.targetRevisionId(), rs.getString("provider"), rs.getString("bucket"), rs.getString("endpoint"), rs.getString("region"), rs.getString("bounded_read_region"));
        var actor = new Execution(rs.getLong("execution_tenant_id"), identity.sourceAppId(), FileActorType.valueOf(rs.getString("requested_by_type")),
                rs.getObject("requested_by_id", Long.class), rs.getObject("requested_session_id", Long.class), rs.getString("requested_execution_reference"));
        return new StorageWriteObligation(identity, target, actor, WireResult.valueOf(rs.getString("wire_result")), rs.getObject("dispatch_token", UUID.class),
                instant(rs, "dispatch_deadline"), instant(rs, "wire_started_at"), instant(rs, "returned_at"), instant(rs, "drained_at"), rs.getString("drain_evidence"),
                instant(rs, "observed_at"), rs.getTimestamp("observed_at") == null ? null : new ObjectMetadata(identity.objectKey(),
                        rs.getString("observed_content_type"), rs.getObject("observed_size_bytes", Long.class), rs.getString("observed_checksum_sha256")), Ownership.valueOf(rs.getString("ownership")), rs.getObject("cleanup_token", UUID.class),
                rs.getObject("cleanup_job_id", Long.class), instant(rs, "reserved_at"));
    }
    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
