package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseOwnedNativeInspection;
import java.util.Objects;

/** Retained native File intent is authoritative after cancellation; it never grants graph output acceptance. */
public final class DebugNativeFileInspection implements FileParseOwnedNativeInspection {
    private final FileParseDebugStagingRepository staging;
    private final FileParseResourceAdmission resources;
    public DebugNativeFileInspection(FileParseDebugStagingRepository staging,FileParseResourceAdmission resources) {
        this.staging=Objects.requireNonNull(staging); this.resources=Objects.requireNonNull(resources);
    }
    @Override public InputBinding inputBinding() { return InputBinding.OWNED_DERIVATION; }
    @Override public String nativeKind() { return DebugNativeFileCall.KIND; }
    @Override public NativeCallOutcome inspect(FileParseFlowRecoveryRepository.Candidate candidate,
            FileParseFlowRecoveryRepository.NativePreparation preparation) {
        var result=readOnly(candidate,preparation);
        if (!(result instanceof NativeCallOutcome.Unknown)) {
            var owner=(FileParseFlowOwner.DebugOwner)candidate.run().owner();
            resources.confirmOwnedNativeOutcome(owner.scope().tenantId(),owner.scope().sourceAppId(),
                    FileParseResourceContext.OwnerType.DEBUG_RUN,owner.runId(),preparation.plan(),result);
        }
        return result;
    }
    @Override public NativeCallOutcome readOnly(FileParseFlowRecoveryRepository.Candidate candidate,
            FileParseFlowRecoveryRepository.NativePreparation preparation) {
        var reference=preparation.reference();
        if (!reference.kind().equals(nativeKind()) || !(candidate.run().owner() instanceof FileParseFlowOwner.DebugOwner owner))
            return new NativeCallOutcome.Unknown(reference,"DEBUG_FILE_SOURCE_UNAVAILABLE");
        var scope=new FileParseDebugRecords.Scope(owner.scope().tenantId(),owner.scope().sourceAppId());
        var fact=staging.find(scope,reference.id()).orElse(null);
        if (fact==null) return new NativeCallOutcome.Unknown(reference,"DEBUG_FILE_SOURCE_UNAVAILABLE");
        DebugNativeFileCall.verifySnapshot(fact,reference,preparation.plan(),preparation.callIdentity(),candidate.run().id(),
                candidate.node().id(),candidate.attempt().inputDigest());
        if (!owner.equals(DebugNativeFileCall.snapshotOwner(fact)) || !owner.runId().equals(fact.runId())
                || !owner.runCaseId().equals(fact.runCaseId())) throw new IllegalArgumentException("DEBUG_FILE_OWNER_DRIFT");
        return DebugNativeFileCall.outcome(fact,reference);
    }
}
