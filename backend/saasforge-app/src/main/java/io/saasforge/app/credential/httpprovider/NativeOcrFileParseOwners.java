package io.saasforge.app.credential.httpprovider;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecution;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalFiles;
import io.saasforge.fileparsing.application.flow.FileParseStorageUnitFence;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteDispatchOwner;
import io.saasforge.fileparsing.application.scheduling.FileParseHttpProviderAttempt;
import io.saasforge.fileparsing.application.scheduling.FileParseNativeOcrSource;
import io.saasforge.fileparsing.application.scheduling.FileParseNativeOcrRecoveryAttempt;
import io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext.OwnerType;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.region.FileParseRegionGeometry;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import static io.saasforge.app.credential.httpprovider.HttpProviderExecutions.denied;
import static io.saasforge.app.credential.httpprovider.HttpProviderExecutions.earlier;

/** Native SDK calls use the File Parse owner and source fences without entering the HTTP-provider namespace. */
@Component
final class NativeOcrFileParseOwners {
    record Current(String kind, Long ownerId, String effectKey, Instant deadline) { }

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final AsyncJobRepository jobs;
    private final ObjectProvider<FileParseRequestRepository> requests;
    private final ObjectProvider<FileParseStageReceiptRepository> receipts;
    private final ObjectProvider<FileParseArtifactRepository> artifacts;
    private final ObjectProvider<FileParseDebugExecutionOwner> debugOwners;
    private final ObjectProvider<FileParseExecutionUnitRepository> units;

    NativeOcrFileParseOwners(JdbcTemplate jdbc, Clock clock, AsyncJobRepository jobs,
            ObjectProvider<FileParseRequestRepository> requests, ObjectProvider<FileParseStageReceiptRepository> receipts,
            ObjectProvider<FileParseArtifactRepository> artifacts, ObjectProvider<FileParseDebugExecutionOwner> debugOwners,
            ObjectProvider<FileParseExecutionUnitRepository> units) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.jobs = jobs;
        this.requests = requests;
        this.receipts = receipts;
        this.artifacts = artifacts;
        this.debugOwners = debugOwners;
        this.units = units;
    }

    Current lock(FileParseHttpProviderAttempt attempt, String provider, String profile, String type, String sourceUrlDigest) {
        var source = attempt.nativeOcrSource();
        if (!"ocr".equals(attempt.kind()) || !provider.equals(attempt.provider()) || !Objects.equals(profile, attempt.profile())
                || !type.equals(attempt.target()) || source == null || !sourceUrlDigest.equals(source.sourceUrlDigest())
                || source.expiresAt() == null || !clock.instant().isBefore(source.expiresAt())) throw denied();
        var owner = attempt.permit().context();
        Current current = switch (source) {
            case FileParseNativeOcrSource.Formal formal -> {
                var proof = formal.execution();
                if (owner.ownerType() != OwnerType.REQUEST || !owner.ownerId().equals(proof.requestId())
                        || !owner.asyncJobId().equals(proof.jobId()) || attempt.jobAttempt() != proof.attempt()) throw denied();
                yield lockFormal(attempt, formal, provider, profile, type);
            }
            case FileParseNativeOcrSource.Debug debug -> {
                var execution = owner.debugExecution();
                var intent = attempt.ocrIntent();
                if (owner.ownerType() != OwnerType.DEBUG_RUN || execution == null || intent == null
                        || attempt.jobAttempt() != execution.jobAttempt() || !owner.ownerId().equals(execution.runId())
                        || !owner.asyncJobId().equals(execution.asyncJobId()) || !owner.callIdentity().endsWith(":" + intent.logicalKey())) throw denied();
                yield lockDebug(attempt, debug, execution, intent, provider, profile);
            }
        };
        return cap(current, source.expiresAt());
    }

    Current lockRecovery(FileParseNativeOcrRecoveryAttempt attempt, String provider, String profile, String type) {
        var source = attempt.source();
        if (source.expiresAt() == null || !clock.instant().isBefore(source.expiresAt())) throw denied();
        Current current = switch (attempt) {
            case FileParseNativeOcrRecoveryAttempt.Formal formal -> lockFormal(attempt, formal.source(), provider, profile, type);
            case FileParseNativeOcrRecoveryAttempt.Debug debug -> lockDebug(attempt, debug.source(), debug.execution(), null, provider, profile);
        };
        return cap(current, source.expiresAt());
    }

    private Current cap(Current current, Instant deadline) {
        var cutoff = earlier(current.deadline(), deadline);
        if (!clock.instant().isBefore(cutoff)) throw denied();
        return new Current(current.kind(), current.ownerId(), current.effectKey(), cutoff);
    }

    private Current lockFormal(ProviderHttpCredentials.Attempt attempt, FileParseNativeOcrSource.Formal source,
            String provider, String profile, String type) {
        var proof = source.execution();
        if (!proof.requestId().equals(source.requestId()) || !attempt.tenantId().equals(proof.tenantId())
                || !attempt.sourceAppId().equals(proof.sourceAppId())) throw denied();
        return lockFormal(proof,source.stageCode(),source.artifactId(),attempt,source,provider,profile,type);
    }

    Current lockPublishedFormal(FileParsePublishedOcrSettlement.FormalSource output) {
        return lockFormal(output.execution(),output.stageCode(),output.sourceArtifactId(),null,null,
                output.provider(),output.profileDigest(),output.operation());
    }

    private Current lockFormal(FileParseStorageProof proof, FileParseStageCode stageCode, Long sourceArtifactId,
            ProviderHttpCredentials.Attempt attempt, FileParseNativeOcrSource.Formal source,
            String provider, String profile, String type) {
        if (proof.stage() == null || (stageCode != FileParseStageCode.PREPROCESS && stageCode != FileParseStageCode.EXTRACT)) throw denied();
        // The File Parse lifecycle acquires the request before the Job and stage receipt.
        var request = requests.getObject().findSnapshotByIdForUpdate(proof.tenantId(), proof.sourceAppId(), proof.requestId())
                .orElseThrow(HttpProviderExecutions::denied);
        if (!request.asyncJobId().equals(proof.jobId()) || request.versionNo() != proof.requestGeneration()
                || request.status() != FileParseRequestStatus.PROCESSING || request.currentStageCode() != stageCode) throw denied();
        var job = jobs.findByIdForUpdate(proof.tenantId(), proof.sourceAppId(), proof.jobId())
                .orElseThrow(HttpProviderExecutions::denied);
        if (job.status() != AsyncJobStatus.RUNNING || job.attempts() != proof.attempt() || job.cancellationRequestedAt() != null
                || job.startedAt() == null || Duration.between(proof.startedAt(), job.startedAt()).abs().compareTo(Duration.ofNanos(1000)) >= 0
                || job.timeoutAt() == null || !clock.instant().isBefore(job.timeoutAt())) throw denied();
        try { FileParseRemoteDispatchOwner.requirePipelineJob(job, request); }
        catch (IllegalStateException rejected) { throw denied(); }
        var stage = receipts.getObject().findPreparedByIdForUpdate(proof.tenantId(), proof.sourceAppId(), proof.requestId(),
                proof.stage().receiptId()).orElseThrow(HttpProviderExecutions::denied);
        if (stage.stageCode() != stageCode || stage.executionTarget() != FileParseExecutionTarget.IN_PROCESS
                || stage.status() != FileParseStageReceiptStatus.PREPARED || stage.versionNo() != proof.stage().versionNo()
                || stage.requestGeneration() != request.versionNo() || !stage.asyncJobId().equals(job.jobId())
                || stage.jobAttempt() != job.attempts()) throw denied();

        Instant deadline = job.timeoutAt();
        if (proof.unit() != null) {
            if (stageCode != FileParseStageCode.EXTRACT) throw denied();
            var repository = units.getIfAvailable();
            if (repository == null) throw denied();
            try {
                var unit = FileParseStorageUnitFence.require(repository, proof, clock.instant());
                if (!unit.sourceArtifactIds().contains(sourceArtifactId)) throw denied();
                deadline = earlier(deadline, unit.deadline());
            } catch (IllegalStateException invalid) {
                throw denied();
            }
        }
        var artifact = artifacts.getObject().findById(proof.tenantId(),proof.sourceAppId(),proof.requestId(),sourceArtifactId)
                .orElseThrow(HttpProviderExecutions::denied);
        if (artifact.artifactRole() != FileParseArtifactRole.PREPROCESS_PAGE || artifact.inputItemId() == null
                || artifact.pageIndex() == null) throw denied();
        if (source != null) {
            if (!artifact.fileCode().equals(source.fileCode()) || !artifact.checksumSha256().equals(source.sourceDigest())) throw denied();
            // Formal File storage takes the request and installation in this order before it locks the File.
            HttpProviderExecutions.lockInstallationRows(jdbc, proof.tenantId(), proof.sourceAppId());
            lockFile(attempt,source.bindingId(),artifact.fileCode(),artifact.checksumSha256(),
                    "FILE_PARSE_REQUEST",request.requestId(),artifact.artifactRole().name());
        }
        String inputKey = jdbc.query("""
                select source_kind,checksum_sha256,member_path_safe,item_order
                from file_parse_input_item where tenant_id=? and source_app_id=? and request_id=? and input_item_id=?
                for share
                """, (row, index) -> Sha256Digests.framed(row.getString("source_kind"), row.getString("checksum_sha256"),
                    Objects.toString(row.getString("member_path_safe"), ""), Integer.toString(row.getInt("item_order"))),
                proof.tenantId(), proof.sourceAppId(), request.requestId(), artifact.inputItemId())
                .stream().findFirst().orElseThrow(HttpProviderExecutions::denied);
        String crop = "";
        if (artifact.safeSummary().get("geometry") instanceof Map<?, ?> summary) {
            var geometry = FileParseRegionGeometry.fromSummary(summary);
            var bounds = geometry.pixelBounds();
            crop = Sha256Digests.framed(geometry.detectorCode(), geometry.regionCode(), Integer.toString(bounds.x()),
                    Integer.toString(bounds.y()), Integer.toString(bounds.width()), Integer.toString(bounds.height()));
        }
        String effectKey = Sha256Digests.framed("native-ocr-formal-v1", request.profileVersionId().toString(), stage.stageCode().name(),
                Integer.toString(stage.stageOrder()), stage.processorCode(), stage.processorVersion(), inputKey,
                artifact.pageIndex().toString(), artifact.checksumSha256(), crop, provider, Objects.toString(profile, ""), type);
        return new Current("FILE_PARSE_REQUEST", request.requestId(), effectKey, deadline);
    }

    private Current lockDebug(ProviderHttpCredentials.Attempt attempt, FileParseNativeOcrSource.Debug source,
            FileParseDebugExecution execution, FileParseDebugOcrCall intent, String provider, String profile) {
        if (!execution.scope().tenantId().equals(attempt.tenantId()) || !execution.scope().sourceAppId().equals(attempt.sourceAppId())) throw denied();
        required("""
                select id from file_parse_request where tenant_id=? and source_app_id=? and id=? for share
                """, attempt.tenantId(), attempt.sourceAppId(), source.requestId());
        var route = new FileParseDebugPlan.Route("ocr", provider, Objects.toString(profile, "default"));
        var debug = debugOwners.getObject();
        Instant deadline;
        try {
            var run = debug.lockActive(execution);
            // lockActive holds the actual Job row until credential admission commits.
            Instant jobDeadline = jobs.findById(attempt.tenantId(), attempt.sourceAppId(), execution.asyncJobId())
                    .map(AsyncJob::timeoutAt).orElseThrow(HttpProviderExecutions::denied);
            debug.requireSourceCall(execution, source.selection(), source.requestId(), source.exactInputIds(), route);
            deadline = earlier(run.deadline(), jobDeadline);
        } catch (IllegalArgumentException | IllegalStateException | SecurityException rejected) { throw denied(); }
        var artifact = source(attempt, source);
        String logicalKey = FileParseDebugTechnicalFiles.key(source.selection(), artifact, source.inputDigest(), Role.OCR_RAW);
        if (!source.exactInputIds().contains(artifact.artifactId()) || intent != null && !intent.logicalKey().equals(logicalKey)) throw denied();
        deadline = earlier(deadline, jdbc.query("""
                select c.lease_until from file_parse_debug_run_case c
                where c.tenant_id=? and c.source_app_id=? and c.run_id=? and c.id=? and c.attempt=?
                    and c.lease_token=? and c.lease_until>clock_timestamp() and c.state='RUNNING'
                for update of c
                """, (row, index) -> row.getTimestamp(1).toInstant(), attempt.tenantId(), attempt.sourceAppId(), execution.runId(),
                execution.runCaseId(), execution.attempt(), execution.leaseToken()).stream().findFirst().orElseThrow(HttpProviderExecutions::denied));
        if (intent != null) required("""
                select id from file_parse_debug_ocr_call where id=? and tenant_id=? and source_app_id=? and run_id=? and run_case_id=?
                    and async_job_id=? and generation=? and case_attempt=? and native_job_attempt=? and logical_key=? and state='UNKNOWN'
                for update
                """, intent.id(), attempt.tenantId(), attempt.sourceAppId(), execution.runId(), execution.runCaseId(),
                execution.asyncJobId(), execution.generation(), execution.attempt(), execution.jobAttempt(), logicalKey);
        if (source.technicalFileId() == null) {
            if (!source.inputDigest().equals(artifact.checksumSha256())) throw denied();
            lockFile(attempt, source.bindingId(), artifact.fileCode(), artifact.checksumSha256(),
                    "FILE_PARSE_REQUEST", artifact.requestId(), artifact.artifactRole().name());
        } else {
            var selection = source.selection();
            required("""
                    select t.id from file_parse_debug_technical_file t join file_asset f on f.id=t.file_id and f.tenant_id=t.tenant_id
                      join file_binding b on b.file_id=f.id and b.tenant_id=f.tenant_id and b.source_app_id=t.source_app_id
                    where t.id=? and t.tenant_id=? and t.source_app_id=? and t.run_id=? and t.run_case_id=?
                        and t.side=? and t.plan_digest=? and t.root_code=? and t.source_request_id=? and t.source_artifact_id=?
                        and t.source_digest=? and t.digest=? and t.role in ('INPUT_PNG','INPUT_JPEG','INPUT_WEBP')
                        and f.status='AVAILABLE' and f.file_code=t.file_code and f.checksum_sha256=t.digest
                        and b.id=? and b.biz_type='FILE_PARSE_DEBUG_RUN' and b.biz_id=t.run_id::text
                        and b.biz_role='CASE_'||t.run_case_id::text||'_'||t.role and b.unbound_at is null
                    for share of t,f,b
                    """, source.technicalFileId(), attempt.tenantId(), attempt.sourceAppId(), execution.runId(), execution.runCaseId(),
                    selection.side().side().name(), selection.side().planDigest(), selection.rootCode(), artifact.requestId(), artifact.artifactId(),
                    artifact.checksumSha256(), source.inputDigest(), source.bindingId());
        }
        return new Current("FILE_PARSE_DEBUG_CASE", execution.runCaseId(), logicalKey, deadline);
    }

    void lockPublishedDebug(FileParsePublishedOcrSettlement.Debug published) {
        var execution = published.execution();
        var raw = published.output();
        var scope = execution.scope();
        if (!scope.equals(raw.scope()) || !execution.runId().equals(raw.runId()) || !execution.runCaseId().equals(raw.runCaseId())
                || raw.role() != Role.OCR_RAW || !published.exactInputIds().contains(raw.sourceArtifactId())) throw denied();
        required("""
                select id from file_parse_request where tenant_id=? and source_app_id=? and id=? for share
                """, scope.tenantId(),scope.sourceAppId(),raw.sourceRequestId());
        var debug = debugOwners.getObject();
        debug.lockActive(execution);
        debug.requireSourceCall(execution,published.selection(),raw.sourceRequestId(),published.exactInputIds(),published.route());
        var source = artifacts.getObject().findById(scope.tenantId(),scope.sourceAppId(),raw.sourceRequestId(),raw.sourceArtifactId())
                .orElseThrow(HttpProviderExecutions::denied);
        if (!source.checksumSha256().equals(raw.sourceDigest())
                || !FileParseDebugTechnicalFiles.key(published.selection(),source,raw.inputDigest(),Role.OCR_RAW).equals(raw.logicalKey())) throw denied();
    }

    private FileParseArtifact source(ProviderHttpCredentials.Attempt attempt, FileParseNativeOcrSource source) {
        var artifact = artifacts.getObject().findById(attempt.tenantId(), attempt.sourceAppId(), source.requestId(), source.artifactId())
                .orElseThrow(HttpProviderExecutions::denied);
        if (!artifact.fileCode().equals(source.fileCode()) || !artifact.checksumSha256().equals(source.sourceDigest())) throw denied();
        return artifact;
    }

    private void lockFile(ProviderHttpCredentials.Attempt attempt, Long bindingId, String fileCode, String checksum,
            String businessType, Long businessId, String businessRole) {
        required("""
                select b.id from file_asset f join file_binding b on b.file_id=f.id and b.tenant_id=f.tenant_id
                where f.tenant_id=? and f.file_code=? and f.checksum_sha256=? and f.status='AVAILABLE'
                    and b.source_app_id=? and b.id=? and b.biz_type=? and b.biz_id=? and b.biz_role=? and b.unbound_at is null
                for share of f,b
                """, attempt.tenantId(), fileCode, checksum, attempt.sourceAppId(), bindingId, businessType, businessId.toString(), businessRole);
    }

    private void required(String sql, Object... arguments) {
        jdbc.query(sql, (row, index) -> row.getLong(1), arguments).stream().findFirst().orElseThrow(HttpProviderExecutions::denied);
    }
}
