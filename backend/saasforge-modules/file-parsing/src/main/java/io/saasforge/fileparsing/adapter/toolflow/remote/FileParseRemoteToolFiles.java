package io.saasforge.fileparsing.adapter.toolflow.remote;

import io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot;

import io.saasforge.file.application.CreateInternalFileUploadCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FinalizeInternalArtifactCommand;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.file.application.IssueInternalFileUploadUrlCommand;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import io.saasforge.fileparsing.core.stage.FileParseOutputUpload;
import io.saasforge.fileparsing.core.stage.FileParseResourceProfile;
import io.saasforge.fileparsing.core.stage.FileParseStageOutputArtifactPolicy;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort.Reservation;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Actual File reservations and current-owner completion. No URL/header is persisted in the native source. */
public final class FileParseRemoteToolFiles {
    public record Slot(String slotCode, String role, List<String> types, long maximumBytes, boolean required) { }
    private final InternalArtifactApplicationService files;
    private final FileParseFlowArtifactAuthorityPort authority;
    private final Clock clock;
    private final java.util.Optional<io.saasforge.fileparsing.port.toolflow.FileParseFlowAttemptRepository> originals;
    public FileParseRemoteToolFiles(InternalArtifactApplicationService files, FileParseFlowArtifactAuthorityPort authority, Clock clock) {
        this(files,authority,clock,null);
    }
    public FileParseRemoteToolFiles(InternalArtifactApplicationService files, FileParseFlowArtifactAuthorityPort authority, Clock clock,
            io.saasforge.fileparsing.port.toolflow.FileParseFlowAttemptRepository originals) {
        this.originals=java.util.Optional.ofNullable(originals);
        this.files = Objects.requireNonNull(files); this.authority = Objects.requireNonNull(authority); this.clock = Objects.requireNonNull(clock);
    }
    public List<Slot> slots(java.util.Map<FileParseArtifactRole,String> roles, FileParseResourceProfile limits) {
        var types=java.util.Map.copyOf(roles);
        types.forEach((role,type)->{
            if(!FileParseStageOutputArtifactPolicy.forRole(role).allowedContentTypes().contains(type))
                throw new IllegalArgumentException("FLOW_REMOTE_OUTPUT_MIME_NOT_ALLOWED");
        });
        var expanded = FileParseStageOutputArtifactPolicy.expandWithinResourceProfile(FileParseStageOutputArtifactPolicy.forRoles(types.keySet()), limits);
        if (expanded.isEmpty()) return List.of();
        long each = limits.maximumBytes() / expanded.size();
        if (each < 1) throw new IllegalArgumentException("FLOW_REMOTE_OUTPUT_BUDGET_INVALID");
        return expanded.stream().map(slot -> new Slot(slot.slotCode(), slot.policy().artifactRole(), List.of(types.get(FileParseArtifactRole.valueOf(slot.policy().artifactRole()))),
                Math.min(each, slot.policy().maximumBytes()), slot.policy().required())).toList();
    }
    /** Called only in new native preparation's owner transaction. Database records only; no signing/storage IO. */
    public List<Reservation> reserve(FileParseFlowNodeLease lease, FileParseRemoteToolSourceSnapshot original, List<Slot> slots) {
        original.requireLease(lease); var context = authority.requireCurrent(lease); var scope = context.scope();
        var result = new ArrayList<Reservation>(); var ttl = remaining(original.plan().deadline());
        for (var slot : slots) {
            var upload = files.createUpload(new CreateInternalFileUploadCommand(scope.tenantId(), scope.sourceAppId(),
                    new ExpectedFileBinding("FILE_PARSE_REQUEST", scope.requestId().toString(), slot.role()), slot.maximumBytes(), ttl,
                    "flow-tool:" + lease.attemptId() + ":" + slot.slotCode(), lease.executionRef()));
            result.add(new Reservation(slot.slotCode(), upload.fileCode(), slot.role(), slot.types(), slot.maximumBytes(), slot.required()));
        }
        return List.copyOf(result);
    }
    /** Transient capabilities are issued only for the ORIGINAL persisted native reservation, outside owner locks. */
    public List<FileParseOutputUpload> uploads(FileParseFlowNodeLease lease, FileParseRemoteToolSourcePortView original) {
        var context = authority.requireCurrent(lease); var scope = context.scope(); var result = new ArrayList<FileParseOutputUpload>();
        for (var slot : original.reservations()) {
            var url = files.issueUploadUrl(new IssueInternalFileUploadUrlCommand(scope.tenantId(), scope.sourceAppId(), slot.fileCode(),
                    slot.allowedContentTypes().getFirst(), remaining(original.deadline()),original.deadline(), lease.executionRef()));
            if (url.expiresAt().isAfter(original.deadline())) throw new IllegalStateException("FLOW_REMOTE_UPLOAD_OUTLIVES_NATIVE_CALL");
            result.add(new FileParseOutputUpload(slot.fileCode(), slot.artifactRole(), url.uploadUrl(), url.uploadMethod(), url.headers(), slot.allowedContentTypes(),
                    slot.maximumBytes(), slot.required(), slot.slotCode(), url.expiresAt()));
        }
        authority.requireCurrent(lease); return List.copyOf(result);
    }
    public record FileParseRemoteToolSourcePortView(List<Reservation> reservations, java.time.Instant deadline) {
        public FileParseRemoteToolSourcePortView { reservations = List.copyOf(reservations); Objects.requireNonNull(deadline); }
    }
    public InternalFileDescriptor complete(FileParseFlowNodeLease lease, CompletedArtifactRef output) {
        var scope = authority.requireCurrent(lease).scope();
        var verified = files.verifyUpload(new FinalizeInternalArtifactCommand(scope.tenantId(), scope.sourceAppId(), output.fileCode(),
                output.contentType(), output.sizeBytes(), output.checksumSha256(), lease.executionRef()));
        return accept(lease,scope,output,verified);
    }
    /** Original native completion is validated by the invocation service; this independently restores its physical producer and File binding. */
    public InternalFileDescriptor complete(FileParseFlowNodeLease lease,io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation.Identity original,
            CompletedArtifactRef output) {
        var scope=authority.requireCurrent(lease).scope();
        var found=originals.orElseThrow(()->new IllegalStateException("FLOW_REMOTE_ORIGINAL_ATTEMPT_PROOF_UNAVAILABLE"))
                .find(lease.node().run(),original.attemptId()).orElseThrow(FileParseRemoteToolFiles::invalidOriginal);
        Long requestId=original.owner() instanceof io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.StageOwner stage?stage.requestId():
            original.owner() instanceof io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.UnitOwner unit?unit.requestId():null;
        if(!Objects.equals(requestId,scope.requestId()) || !original.owner().scope().equals(lease.node().run().scope()) || !original.flowRunId().equals(lease.node().run().runId())
                || !original.nodeId().equals(lease.node().nodeId()) || original.nodeAttempt()>lease.attemptNo() || !found.id().equals(original.attemptId())
                || !found.scope().equals(original.owner().scope()) || !found.flowRunId().equals(original.flowRunId()) || !found.nodeId().equals(original.nodeId()) || found.attemptNo()!=original.nodeAttempt()
                || found.ownerKind()!=original.owner().kind() || !found.ownerId().equals(original.owner().ownerId()) || found.ownerGeneration()!=original.ownerGeneration() || found.flowGeneration()!=original.flowGeneration()
                || !found.parentJobId().equals(original.parentJobId()) || !found.jobId().equals(original.jobId()) || found.jobAttempt()!=original.jobAttempt()
                || !Objects.equals(found.stageReceiptId(),original.stageReceiptId()) || !Objects.equals(found.rootSupervisionGeneration(),original.rootSupervisionGeneration())
                || !Objects.equals(found.rootSupervisionAttempt(),original.rootSupervisionAttempt()) || found.executionWindowNo()!=original.executionWindowNo()
                || !found.inputDigest().equals(original.inputDigest()) || !found.toolDigest().equals(original.toolDigest())
                || !original.inputDigest().equals(lease.authority().inputDigest()) || !original.toolDigest().equals(lease.authority().toolDigest())
                || original.issuedAt().isBefore(found.startedAt()) || original.deadline().isAfter(found.leaseUntil()))throw invalidOriginal();
        authority.requireCurrent(lease);
        var verified=files.verifyUploadForExecution(new FinalizeInternalArtifactCommand(scope.tenantId(),scope.sourceAppId(),output.fileCode(),output.contentType(),output.sizeBytes(),output.checksumSha256(),lease.executionRef()),
                new ExpectedFileBinding("FILE_PARSE_REQUEST",scope.requestId().toString(),output.artifactRole()),found.executionRef());
        return accept(lease,scope,output,verified);
    }
    private static IllegalArgumentException invalidOriginal() { return new IllegalArgumentException("FLOW_REMOTE_ORIGINAL_ATTEMPT_INVALID"); }
    private InternalFileDescriptor accept(FileParseFlowNodeLease lease,io.saasforge.fileparsing.core.flow.FileParseExecutionScope scope,CompletedArtifactRef output,
            io.saasforge.file.application.VerifiedInternalArtifactUpload verified) {
        return authority.transact(lease, current -> {
            if (!current.scope().equals(scope)) throw new IllegalStateException("FLOW_REMOTE_FILE_SCOPE_CHANGED");
            var actual = files.finalizeVerifiedUpload(verified);
            if (!actual.fileCode().equals(output.fileCode()) || !actual.contentType().equals(output.contentType()) || actual.sizeBytes() != output.sizeBytes()
                    || !actual.checksumSha256().equals(output.checksumSha256())) throw new IllegalStateException("FLOW_REMOTE_FILE_OUTPUT_CHANGED");
            return actual;
        });
    }
    private Duration remaining(java.time.Instant deadline) {
        var value = Duration.between(clock.instant(), deadline);
        if (value.isNegative() || value.isZero()) throw new IllegalStateException("FLOW_REMOTE_NATIVE_DEADLINE_EXPIRED"); return value;
    }
}
