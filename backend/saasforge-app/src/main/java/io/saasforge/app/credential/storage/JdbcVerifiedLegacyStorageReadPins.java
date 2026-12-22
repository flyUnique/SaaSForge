package io.saasforge.app.credential.storage;

import io.saasforge.app.credential.upgrade.StorageCredentialAdoptionFactory;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileUploadMode;
import io.saasforge.file.domain.LegacyStorageReadPin;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.LegacyStorageReadPins;
import io.saasforge.file.port.LegacyUploadVerification;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/** Explicit composition for one verified, inactive adoption attempt in an owned fixture. */
final class JdbcVerifiedLegacyStorageReadPins implements LegacyStorageReadPins {
    private static final String SOURCE_FACTS_SQL = """
            to_jsonb(asset)::text asset_fact,
            (select jsonb_agg(to_jsonb(fb) order by fb.id)::text from file_binding fb where fb.file_id=asset.id) binding_facts,
            """ + StorageLegacySourceFingerprint.HOLD_FACTS_SQL + " as hold_facts\n";

    private final JdbcTemplate jdbc;
    private final Long verifiedAttempt;
    private final TransactionTemplate lookup;
    private final ObjectProvider<ManagedStorageCredentials> credentials;

    JdbcVerifiedLegacyStorageReadPins(JdbcTemplate jdbc, PlatformTransactionManager manager, Long verifiedAttempt,
            ObjectProvider<ManagedStorageCredentials> credentials) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.lookup = new TransactionTemplate(manager);
        this.lookup.setReadOnly(true);
        if (verifiedAttempt == null || verifiedAttempt <= 0) throw new IllegalArgumentException("Verified storage attempt required");
        this.verifiedAttempt = verifiedAttempt;
        this.credentials = Objects.requireNonNull(credentials);
    }

    @Override public Optional<LegacyStorageReadPin> find(Long ownerTenantId, Long fileId, boolean lock) {
        if (lock) requireWriteTransaction();
        if (!lock) return lookup.execute(status -> findInTransaction(ownerTenantId, fileId, false));
        return findInTransaction(ownerTenantId, fileId, true);
    }

    private Optional<LegacyStorageReadPin> findInTransaction(Long ownerTenantId, Long fileId, boolean lock) {
        String originalZone = jdbc.queryForObject("select current_setting('TimeZone')", String.class);
        if (!"UTC".equals(originalZone)) setLocalTimeZone("UTC");
        // Hold rows are observed at this statement's snapshot. Physical cleanup takes its own retention lock.
        List<Snapshot> matches = jdbc.query("""
                select a.id attempt_id, i.target_credential_id, i.target_binding_generation, i.source_material_version,
                    p.credential_binding_id,p.tenant_id,p.source_app_id,p.file_id,p.binding_id,p.file_code,p.object_key,p.native_object_path,
                    t.id target_revision_id,t.provider,t.bucket,t.endpoint,t.region,t.bounded_read_region,
                    b.biz_type,b.biz_id,b.biz_role,p.source_status,p.upload_mode,p.upload_expires_at,
                    e.native_object_version,asset.object_version,asset.checksum_sha256,e.verified_sha256,
                    coalesce(e.completed_fingerprint,p.source_fingerprint) source_fingerprint,
                    """ + SOURCE_FACTS_SQL + """

                from credential_adoption_batch a
                join credential_import_entry i on i.adoption_attempt_id=a.id and i.adoption_batch_code=a.batch_code
                    and i.manifest_sha256=a.manifest_sha256 and i.status='VERIFIED'
                    and i.source_kind=a.batch_code and i.target_consumer_type=a.batch_code
                    and i.source_owner_scope='GLOBAL' and i.target_owner_scope='GLOBAL'
                join file_storage_legacy_pin p on p.credential_binding_id=i.target_binding_id
                    and p.target_revision_id=i.source_id and p.target_revision_id=i.target_consumer_id
                join file_storage_target_revision t on t.id=p.target_revision_id and t.metadata_scope='GLOBAL' and t.app_id is null
                join file_asset asset on asset.id=p.file_id and asset.tenant_id=p.tenant_id
                join file_binding b on b.id=p.binding_id and b.file_id=p.file_id
                    and b.tenant_id=p.tenant_id and b.source_app_id=p.source_app_id
                left join file_storage_legacy_completion e on e.credential_binding_id=p.credential_binding_id and e.file_id=p.file_id
                    and e.tenant_id=p.tenant_id and e.source_app_id=p.source_app_id and e.original_binding_id=p.binding_id
                where a.id=? and a.batch_code=? and a.stage_version=? and a.execution_scope='PLATFORM'
                    and a.superseded_by_attempt_id is null and a.state='VERIFIED'
                    and (a.last_failed_at is null or a.last_failed_at<=a.verified_at)
                    and p.tenant_id=? and p.file_id=? and (
                        (p.source_status='AVAILABLE' and p.upload_mode='DIRECT' and p.upload_expires_at is null)
                        or (p.source_status='PENDING_UPLOAD' and p.upload_mode='PRESIGNED'
                            and p.upload_expires_at is not null and t.provider='MINIO'))
                """ + (lock ? " for share of a,i,p" : ""), JdbcVerifiedLegacyStorageReadPins::snapshot,
                verifiedAttempt, StorageCredentialPolicy.TYPE, StorageCredentialAdoptionFactory.STAGE, ownerTenantId, fileId);
        // A failed SQL statement rolls back the transaction-local setting with the caller's transaction.
        if (!"UTC".equals(originalZone)) setLocalTimeZone(originalZone);
        if (matches.size() > 1) throw StorageExecutionAuthority.denied();
        return matches.stream().findFirst().map(snapshot -> {
            if (!snapshot.matches()) {
                if (lock) throw StorageExecutionAuthority.denied();
                throw new FileAccessDeniedException("Predecessor source snapshot changed");
            }
            return snapshot.pin();
        });
    }

    @Override public void requireCompletedUpload(FileStorageOperation operation) {
        requireWriteTransaction();
        if (operation.action() != FileStorageOperation.Action.READ) throw StorageExecutionAuthority.denied();
        credentials.getObject().lockPredecessorCompletion(operation, null);
    }

    @Override public FileAsset publishCompletion(FileStorageOperation operation, LegacyUploadVerification verification,
            Supplier<FileAsset> publish) {
        requireWriteTransaction();
        if (operation.action() != FileStorageOperation.Action.VERIFY_LEGACY_UPLOAD) throw StorageExecutionAuthority.denied();
        credentials.getObject().lockPredecessorCompletion(operation, verification);
        var completed = publish.get();
        if (!verification.nativeVersion().equals(completed.objectVersion())) throw StorageExecutionAuthority.denied();
        recordCompletion(operation, completed);
        return completed;
    }

    private void recordCompletion(FileStorageOperation operation, FileAsset completed) {
        var pin = operation.legacyRead().pin();
        var original = operation.legacyRead().asset();
        if (!original.completeVerifiedPredecessorUpload(completed.objectVersion(), completed.updatedAt()).equals(completed))
            throw StorageExecutionAuthority.denied();
        String originalZone = jdbc.queryForObject("select current_setting('TimeZone')", String.class);
        if (!"UTC".equals(originalZone)) setLocalTimeZone("UTC");
        var projection = jdbc.queryForObject("select " + SOURCE_FACTS_SQL + """
                from file_asset asset where asset.id=? and asset.tenant_id=? and asset.status='AVAILABLE'
                    and asset.object_version=? and asset.checksum_sha256=?
                """, (rs, row) -> new Projection(StorageLegacySourceFingerprint.digest(rs),
                        StorageLegacySourceFingerprint.relatedDigest(rs)), pin.fileId(), pin.tenantId(),
                completed.objectVersion(), completed.checksumSha256());
        if (!"UTC".equals(originalZone)) setLocalTimeZone(originalZone);
        if (projection == null || !pin.relatedFingerprint().equals(projection.relatedFingerprint()))
            throw StorageExecutionAuthority.denied();
        if (jdbc.update("""
                insert into file_storage_legacy_completion(credential_binding_id,file_id,tenant_id,source_app_id,
                    original_binding_id,native_object_version,verified_sha256,completed_fingerprint,
                    completed_by_type,completed_by_id,completed_at)
                values(?,?,?,?,?,?,?,?,?,?,?)
                """, pin.credentialBindingId(), pin.fileId(), pin.tenantId(), pin.sourceAppId(), pin.bindingId(),
                completed.objectVersion(), completed.checksumSha256().toLowerCase(Locale.ROOT), projection.fingerprint(),
                operation.execution().actorType().name(),
                operation.execution().actorId(), Timestamp.from(completed.updatedAt())) != 1) throw StorageExecutionAuthority.denied();
    }

    private static void requireWriteTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw StorageExecutionAuthority.denied();
    }

    private record Projection(String fingerprint, String relatedFingerprint) { }

    private void setLocalTimeZone(String zone) {
        jdbc.queryForObject("select set_config('TimeZone',?,true)", String.class, zone);
    }

    private record Snapshot(LegacyStorageReadPin pin, boolean matches) { }

    private static Snapshot snapshot(ResultSet rs, int row) throws SQLException {
        var expiresAt = rs.getObject("upload_expires_at", OffsetDateTime.class);
        String completedVersion = rs.getString("native_object_version");
        var pin = new LegacyStorageReadPin(rs.getLong("attempt_id"), rs.getLong("target_credential_id"),
                rs.getLong("credential_binding_id"), rs.getLong("target_binding_generation"), rs.getLong("source_material_version"),
                new Target(rs.getLong("target_revision_id"), rs.getString("provider"), rs.getString("bucket"),
                        rs.getString("endpoint"), rs.getString("region"), rs.getString("bounded_read_region")),
                rs.getLong("tenant_id"), rs.getLong("source_app_id"), rs.getLong("file_id"), rs.getLong("binding_id"),
                rs.getString("file_code"), rs.getString("object_key"), rs.getString("native_object_path"),
                rs.getString("biz_type"), rs.getString("biz_id"), rs.getString("biz_role"),
                FileAssetStatus.valueOf(rs.getString("source_status")), FileUploadMode.valueOf(rs.getString("upload_mode")),
                expiresAt == null ? null : expiresAt.toInstant(), completedVersion, StorageLegacySourceFingerprint.relatedDigest(rs));
        boolean exactCompletion = completedVersion == null || completedVersion.equals(rs.getString("object_version"))
                && rs.getString("verified_sha256").equalsIgnoreCase(rs.getString("checksum_sha256"));
        return new Snapshot(pin, exactCompletion && StorageLegacySourceFingerprint.digest(rs).equals(rs.getString("source_fingerprint")));
    }
}
