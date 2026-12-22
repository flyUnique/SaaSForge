package io.saasforge.app.credential.storage;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.esign.adapter.file.FileModuleEsignFilePort;
import io.saasforge.esign.adapter.messaging.EsignArchiveSignedFileJobHandler;
import io.saasforge.esign.adapter.messaging.EsignPrepareFlowJobHandler;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.port.EsignArchiveStorageProof;
import io.saasforge.esign.port.EsignPrepareStorageProof;
import io.saasforge.esign.port.EsignProviderExecution.JobClaim;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.file.port.DirectFileStorageAuthority;
import io.saasforge.security.ExecutionScope;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;

final class EsignFileStorageAuthority implements DirectFileStorageAuthority {
    private final AsyncJobRepository jobs;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final boolean managedEsignbao;

    EsignFileStorageAuthority(AsyncJobRepository jobs, JdbcTemplate jdbc, Clock clock, boolean managedEsignbao) {
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.clock = clock;
        this.managedEsignbao = managedEsignbao;
    }

    @Override
    public boolean protects(String bizType, String bizRole) {
        return FileModuleEsignFilePort.SIGNED_FILE_BIZ_ROLE.equals(bizRole);
    }

    @Override
    public boolean protectsKey(String idempotencyKey) {
        return idempotencyKey != null && idempotencyKey.startsWith("esign_signed_file:");
    }

    @Override
    public Admission lockCurrent(Intent intent) {
        if (!(intent.proof() instanceof EsignArchiveStorageProof proof) || intent.content() == null
                || !FileModuleEsignFilePort.SIGNED_FILE_BIZ_ROLE.equals(intent.purpose())
                || !proof.idempotencyKey().equals(intent.idempotencyKey())
                || !proof.bizType().equals(intent.binding().bizType()) || !proof.bizId().equals(intent.binding().bizId())
                || !protects(intent.binding().bizType(), intent.binding().bizRole())
                || !matchesArchiveContent(proof, intent.content().contentType(), intent.content().sizeBytes(), intent.content().checksumSha256()))
            throw denied();
        Instant expiry = requireArchive(proof, intent.execution(), true);
        if (jdbc.queryForList("""
                select g.id from sys_tenant_app g join sys_tenant t on t.id=g.tenant_id join sys_app a on a.id=g.app_id
                where g.tenant_id=? and g.app_id=? and g.status='ACTIVE' and t.status='ACTIVE' and a.status='ACTIVE'
                for share of t,a,g
                """, Long.class, proof.claim().tenantId(), proof.claim().sourceAppId()).size() != 1) throw denied();
        return () -> requireLive(expiry);
    }

    Instant requireArchiveWrite(EsignArchiveStorageProof proof, FileStorageOperation operation, boolean lock) {
        var identity = operation.identity();
        if (operation.action() != FileStorageOperation.Action.WRITE || identity == null || identity.mode() != Mode.DIRECT
                || !FileModuleEsignFilePort.SIGNED_FILE_BIZ_ROLE.equals(operation.internalPurpose())
                || !protects(identity.bizType(), identity.bizRole()) || !proof.idempotencyKey().equals(identity.idempotencyKey())
                || !proof.bizType().equals(identity.bizType()) || !proof.bizId().equals(identity.bizId())
                || !proof.claim().tenantId().equals(identity.ownerTenantId()) || !proof.claim().sourceAppId().equals(identity.sourceAppId())
                || !matchesArchiveContent(proof, identity.contentType(), identity.sizeBytes(), identity.checksumSha256())) throw denied();
        return requireArchive(proof, operation.execution(), lock);
    }

    Instant requirePrepareRead(EsignPrepareStorageProof proof, FileStorageOperation operation, boolean lock) {
        var source = proof.source();
        var binding = operation.validatedBinding();
        Long fileId = operation.legacyRead() == null ? operation.identity().fileId() : operation.legacyRead().asset().fileId();
        String fileCode = operation.legacyRead() == null ? operation.identity().fileCode() : operation.legacyRead().asset().fileCode();
        if (operation.action() != FileStorageOperation.Action.READ
                || !FileModuleEsignFilePort.SOURCE_FILE_PURPOSE.equals(operation.internalPurpose())
                || !source.claim().tenantId().equals(operation.ownerTenantId())
                || !source.fileCode().equals(fileCode) || !proof.fileId().equals(fileId)
                || binding == null || binding.unboundAt() != null || !proof.bindingId().equals(binding.bindingId())
                || !proof.fileId().equals(binding.fileId()) || !source.claim().tenantId().equals(binding.tenantId())
                || !source.claim().sourceAppId().equals(binding.sourceAppId())
                || !binding.matchesRole(source.bizType(), source.bizId(), proof.role())) throw denied();
        Instant deadline = requireJob(source.claim(), source.flowId(), EsignPrepareFlowJobHandler.JOB_TYPE, proof.reference(),
                operation.execution(), lock);
        var expires = jdbc.query("""
                select expires_at from esign_flow where id=? and tenant_id=? and source_app_id=? and provider=?
                and version_no=? and status='PREPARING' and provider_flow_id is null and provider_file_id is null
                and source_file_code=? and biz_type=? and biz_id=?
                """ + updateLock(lock), (row, index) -> row.getTimestamp(1).toInstant(), source.flowId(), source.claim().tenantId(),
                source.claim().sourceAppId(), source.provider().name(), source.flowVersion(), source.fileCode(), source.bizType(), source.bizId())
                .stream().findFirst().orElseThrow(StorageExecutionAuthority::denied);
        requirePin(source.claim(), source.flowId(), source.provider(), false, lock);
        var expiry = StorageExecutionAuthority.earlier(deadline, expires);
        requireLive(expiry);
        return expiry;
    }

    void requirePrepareAsset(EsignPrepareStorageProof proof, FileAsset asset) {
        if (!asset.isAvailable() || !proof.fileId().equals(asset.fileId()) || !proof.source().fileCode().equals(asset.fileCode())
                || !proof.source().claim().tenantId().equals(asset.tenantId()) || !Objects.equals(proof.sizeBytes(), asset.sizeBytes())
                || !Objects.equals(proof.sha256(), asset.checksumSha256())) throw denied();
    }

    private Instant requireArchive(EsignArchiveStorageProof proof, Execution execution, boolean lock) {
        Instant deadline = requireJob(proof.claim(), proof.flowId(), EsignArchiveSignedFileJobHandler.JOB_TYPE,
                proof.reference(), execution, lock);
        if (jdbc.queryForList("""
                select id from esign_flow where id=? and tenant_id=? and source_app_id=? and provider=? and version_no=?
                and status='COMPLETED_PENDING_ARCHIVE' and provider_flow_id=? and biz_type=? and biz_id=?
                """ + updateLock(lock), Long.class, proof.flowId(), proof.claim().tenantId(), proof.claim().sourceAppId(),
                proof.provider().name(), proof.flowVersion(), proof.providerFlowId(), proof.bizType(), proof.bizId()).size() != 1) throw denied();
        requirePin(proof.claim(), proof.flowId(), proof.provider(), true, lock);
        requireLive(deadline);
        return deadline;
    }

    private Instant requireJob(JobClaim claim, Long flowId, String type, String reference, Execution actual, boolean lock) {
        if (actual.actorType() != FileActorType.SYSTEM || !actual.equals(Execution.system(claim.tenantId(), claim.sourceAppId(), reference)))
            throw denied();
        var job = (lock ? jobs.findByIdForUpdate(claim.tenantId(), claim.sourceAppId(), claim.jobId())
                : jobs.findById(claim.tenantId(), claim.sourceAppId(), claim.jobId())).orElseThrow(StorageExecutionAuthority::denied);
        if (job.executionScope() != ExecutionScope.APP || !claim.tenantId().equals(job.tenantId())
                || !claim.sourceAppId().equals(job.sourceAppId()) || !type.equals(job.jobType())
                || !"esign_flow".equals(job.bizType()) || !flowId.toString().equals(job.bizId())
                || !flowId.toString().equals(job.payload().get("flowId")) || !(type + ":" + flowId).equals(job.idempotencyKey())
                || job.status() != AsyncJobStatus.RUNNING || claim.attempt() != job.attempts()
                || job.cancellationRequestedAt() != null || !Objects.equals(claim.deadline(), job.timeoutAt())) throw denied();
        var limit = clock.instant().plusSeconds(60);
        var expiry = job.timeoutAt() == null ? limit : StorageExecutionAuthority.earlier(limit, job.timeoutAt());
        requireLive(expiry);
        return expiry;
    }

    private void requirePin(JobClaim claim, Long flowId, EsignProvider provider, boolean required, boolean lock) {
        if (!managedEsignbao || provider != EsignProvider.ESIGNBAO) return;
        var pinned = jdbc.queryForList("""
                select revision_id from esignbao_execution_pin
                where tenant_id=? and source_app_id=? and owner_kind='FLOW' and owner_id=?
                """ + (lock ? " for share" : ""), Long.class, claim.tenantId(), claim.sourceAppId(), flowId);
        // A first prepare read precedes the provider's initial pin. Still require the App's grant.
        Long revision;
        if (pinned.isEmpty() && !required) {
            revision = jdbc.query("""
                    select revision_id from esignbao_provider_selection where owner_scope='GLOBAL' and app_id is null
                    """ + (lock ? " for share" : ""), (row, index) -> row.getLong(1)).stream()
                    .findFirst().orElseThrow(StorageExecutionAuthority::denied);
        } else {
            revision = pinned.stream().findFirst().orElseThrow(StorageExecutionAuthority::denied);
        }
        if (jdbc.queryForList("""
                select revision_id from esignbao_provider_app_grant where app_id=? and revision_id=?
                """ + (lock ? " for share" : ""), Long.class, claim.sourceAppId(), revision).size() != 1) throw denied();
    }

    private static String updateLock(boolean lock) { return lock ? " for update" : ""; }

    private static boolean matchesArchiveContent(EsignArchiveStorageProof proof, String type, long size, String checksum) {
        return proof.sizeBytes() == size && proof.sha256().equals(checksum) && proof.contentType().equals(type);
    }

    private void requireLive(Instant deadline) {
        if (!clock.instant().isBefore(deadline)) throw denied();
    }
}
