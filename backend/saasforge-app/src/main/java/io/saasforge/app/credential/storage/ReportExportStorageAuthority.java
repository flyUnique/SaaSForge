package io.saasforge.app.credential.storage;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.port.DirectFileStorageAuthority;
import io.saasforge.reporting.adapter.file.ReportExportInternalArtifactBindingPolicy;
import io.saasforge.reporting.adapter.file.FileModuleReportFileAdapter;
import io.saasforge.reporting.adapter.file.ReportExportStorageProof;
import io.saasforge.reporting.application.business.ReportBusinessSnapshotApplicationService;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSnapshotStorageType;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.export.ReportExportStatus;
import io.saasforge.security.PrincipalType;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;

final class ReportExportStorageAuthority implements DirectFileStorageAuthority {
    private static final Set<String> OUTPUT_ROLES = new ReportExportInternalArtifactBindingPolicy().creatableRoles();

    private final AsyncJobRepository jobs;
    private final ReportExportRepository exports;
    private final ReportExecutionContextPort requesters;
    private final ReportSnapshotAccessAuthorizer snapshots;
    private final ReportExecutionRepository executions;
    private final ReportResultSnapshotRepository results;
    private final Supplier<ReportBusinessSnapshotApplicationService> business;
    private final Clock clock;

    ReportExportStorageAuthority(AsyncJobRepository jobs, ReportExportRepository exports,
            ReportExecutionContextPort requesters, ReportSnapshotAccessAuthorizer snapshots, ReportExecutionRepository executions,
            ReportResultSnapshotRepository results, Supplier<ReportBusinessSnapshotApplicationService> business, Clock clock) {
        this.jobs = jobs;
        this.exports = exports;
        this.requesters = requesters;
        this.snapshots = snapshots;
        this.executions = executions;
        this.results = results;
        this.business = business;
        this.clock = clock;
    }

    @Override
    public boolean protects(String bizType, String bizRole) {
        return (FileModuleReportFileAdapter.BIZ_TYPE.equals(bizType) || ReportExportInternalArtifactBindingPolicy.BIZ_TYPE.equals(bizType))
                && OUTPUT_ROLES.contains(bizRole);
    }

    @Override
    public boolean protectsKey(String key) {
        return key != null && key.startsWith(ReportExportStorageProof.WRITE_KEY_PREFIX);
    }

    @Override
    public Admission lockCurrent(Intent intent) {
        if (!(intent.proof() instanceof ReportExportStorageProof proof)) throw denied();
        var attempt = proof.attempt();
        var job = requireCurrentJob(attempt, intent.execution(), true);
        var export = requireRunningExport(attempt, true);
        if (!ReportExportStorageProof.outputBinding(export).equals(intent.binding())
                || !ReportExportStorageProof.writeKey(export).equals(intent.idempotencyKey())) throw denied();
        switch (proof) {
            case ReportExportStorageProof.Output output -> {
                if (!ReportExportStorageProof.OUTPUT_PURPOSE.equals(intent.purpose())) throw denied();
                requireOutputContent(output, intent.content(), export);
            }
            case ReportExportStorageProof.Recovery ignored -> {
                if (intent.content() != null || !ReportExportStorageProof.RECOVERY_PURPOSE.equals(intent.purpose())) throw denied();
            }
            case ReportExportStorageProof.SnapshotPayload ignored -> throw denied();
        }
        authorize(export, attempt.sourceAppCode());
        Admission admission = () -> {
            if (!job.timeoutAt().isAfter(clock.instant())) throw denied();
        };
        admission.requireLive();
        return admission;
    }

    AsyncJob requireCurrentJob(ReportExportStorageProof proof, FileStorageOperation operation, boolean lock) {
        var attempt = proof.attempt();
        var identity = operation.identity();
        if (!attempt.tenantId().equals(identity.ownerTenantId()) || !attempt.sourceAppId().equals(identity.sourceAppId())) throw denied();
        return requireCurrentJob(attempt, operation.execution(), lock);
    }

    private AsyncJob requireCurrentJob(ReportExportAttempt attempt, StorageWriteObligation.Execution execution, boolean lock) {
        if (!attempt.managedOutput() || execution.actorType() != FileActorType.SYSTEM || !attempt.tenantId().equals(execution.tenantId())
                || !attempt.sourceAppId().equals(execution.sourceAppId())
                || !attempt.executionReference().equals(execution.executionReference())) throw denied();
        var job = (lock ? jobs.findByIdForUpdate(attempt.tenantId(), attempt.sourceAppId(), attempt.jobId())
                : jobs.findById(attempt.tenantId(), attempt.sourceAppId(), attempt.jobId())).orElseThrow(StorageExecutionAuthority::denied);
        if (!attempt.isCurrent(job, clock.instant())) throw denied();
        return job;
    }

    private ReportExport requireRunningExport(ReportExportAttempt attempt, boolean lock) {
        var export = (lock ? exports.findByIdForUpdate(attempt.sourceAppId(), attempt.tenantId(), attempt.exportId())
                : exports.findById(attempt.sourceAppId(), attempt.tenantId(), attempt.exportId())).orElseThrow(StorageExecutionAuthority::denied);
        if (export.status() != ReportExportStatus.RUNNING || !attempt.matchesExport(export)) throw denied();
        return export;
    }

    Instant requireCurrentUse(ReportExportStorageProof proof, FileStorageOperation operation, AsyncJob job, boolean lock) {
        var attempt = proof.attempt();
        var export = requireRunningExport(attempt, lock);
        var authorized = authorize(export, attempt.sourceAppCode());
        switch (proof) {
            case ReportExportStorageProof.Output output -> requireOutput(output, operation, export);
            case ReportExportStorageProof.SnapshotPayload source -> requireSource(source, operation, authorized, lock);
            case ReportExportStorageProof.Recovery ignored -> throw denied();
        }
        return job.timeoutAt();
    }

    private static void requireOutput(ReportExportStorageProof.Output proof, FileStorageOperation operation, ReportExport export) {
        var id = operation.identity();
        var binding = new ExpectedFileBinding(id.bizType(), id.bizId(), id.bizRole());
        if (operation.action() != FileStorageOperation.Action.WRITE || operation.validatedBinding() != null
                || !ReportExportStorageProof.OUTPUT_PURPOSE.equals(operation.internalPurpose())
                || id.mode() != StorageWriteObligation.Mode.DIRECT
                || !ReportExportStorageProof.outputBinding(export).equals(binding)
                || !ReportExportStorageProof.writeKey(export).equals(id.idempotencyKey())) throw denied();
        requireOutputContent(proof, new Content(id.contentType(), id.sizeBytes(), id.checksumSha256()), export);
    }

    private static void requireOutputContent(ReportExportStorageProof.Output proof, Content content, ReportExport export) {
        String expected = ReportExportStorageProof.contentType(export.format());
        if (content == null || !expected.equals(proof.contentType()) || !expected.equals(content.contentType())
                || proof.sizeBytes() != content.sizeBytes() || !Objects.equals(proof.checksumSha256(), content.checksumSha256())) throw denied();
    }

    private void requireSource(ReportExportStorageProof.SnapshotPayload proof, FileStorageOperation operation,
            ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorized, boolean lock) {
        var id = operation.identity();
        var binding = operation.validatedBinding();
        var payload = proof.payload();
        String snapshotId = proof.attempt().snapshotId().toString();
        if (operation.action() != FileStorageOperation.Action.READ || binding == null
                || !ReportExportStorageProof.SOURCE_PURPOSE.equals(operation.internalPurpose())
                || !id.bindingId().equals(binding.bindingId()) || !id.fileId().equals(binding.fileId())
                || !id.ownerTenantId().equals(binding.tenantId()) || !id.sourceAppId().equals(binding.sourceAppId())
                || !binding.matchesRole(FileModuleReportFileAdapter.BIZ_TYPE, snapshotId, FileModuleReportFileAdapter.BIZ_ROLE)
                || !FileModuleReportFileAdapter.BIZ_TYPE.equals(id.bizType()) || !snapshotId.equals(id.bizId())
                || !FileModuleReportFileAdapter.BIZ_ROLE.equals(id.bizRole())
                || !payload.fileCode().equals(id.fileCode()) || payload.byteSize() != id.sizeBytes()
                || !payload.checksumSha256().equals(id.checksumSha256()) || !payload.contentType().equals(id.contentType())
                || !ReportExportStorageProof.SOURCE_CONTENT_TYPE.equals(payload.contentType())) throw denied();

        ReportResultSnapshot snapshot = authorized.snapshot();
        if (lock) {
            // Report retention locks the source execution before its snapshot and File owner.
            var execution = authorized.execution();
            var current = executions.findByIdForUpdate(execution.sourceAppId(), execution.tenantId(), execution.id())
                    .orElseThrow(StorageExecutionAuthority::denied);
            if (!execution.equals(current)) throw denied();
            snapshot = results.findByExecutionForUpdate(execution.sourceAppId(), execution.tenantId(), execution.id())
                    .orElseThrow(StorageExecutionAuthority::denied);
        }
        if (!proof.attempt().snapshotId().equals(snapshot.id()) || snapshot.storageType() != ReportSnapshotStorageType.FILE_BACKED
                || !proof.attempt().sourceAppId().equals(snapshot.sourceAppId()) || !proof.attempt().tenantId().equals(snapshot.tenantId())
                || snapshot.manifest().externalPayloads().stream().filter(payload::equals).count() != 1) throw denied();
    }

    private ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorize(ReportExport export, String sourceAppCode) {
        try {
            var requester = requesters.reload(export.requestedBy(), export.tenantId(), export.sourceAppId(), sourceAppCode);
            if (requester == null || requester.actor().actorType() != PrincipalType.SYS_USER || !export.requestedBy().equals(requester.actor().actorId())
                    || !export.tenantId().equals(requester.tenantId()) || !export.sourceAppId().equals(requester.appId())
                    || !sourceAppCode.equals(requester.appCode())) throw denied();
            if (export.businessReference() == null) {
                return snapshots.authorizeBackgroundExport(requester, export.snapshotId());
            }
            var owner = business.get();
            if (owner == null) throw denied();
            return owner.authorizeBackgroundExport(requester, export.businessReference(), export.snapshotId());
        } catch (ReportingRuntimeException invalidSource) {
            throw denied();
        }
    }
}
