package io.saasforge.fileparsing.adapter.toolflow.remote;

import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseOwnedNativeInspection;
import io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository;
import java.util.Objects;

/** Original native facts stay readable after caller cancellation; a read never grants fresh output authority. */
public final class ManagedFunctionNativeInspection implements FileParseOwnedNativeInspection {
    private final ManagedFunctionNativeInvocationRepository repository;
    private final FileParseToolEnvelopeCodec codec;
    private final FileParseResourceAdmission resources;
    public ManagedFunctionNativeInspection(ManagedFunctionNativeInvocationRepository repository,FileParseToolEnvelopeCodec codec,FileParseResourceAdmission resources) {
        this.repository=Objects.requireNonNull(repository); this.codec=Objects.requireNonNull(codec); this.resources=Objects.requireNonNull(resources);
    }
    @Override public String nativeKind() {return ManagedFunctionToolSource.KIND;}
    @Override public NativeCallOutcome inspect(FileParseFlowRecoveryRepository.Candidate candidate,FileParseFlowRecoveryRepository.NativePreparation preparation) {
        var result=readOnly(candidate,preparation);
        if(!(result instanceof NativeCallOutcome.Unknown)) {
            var owner=candidate.run().owner();var scope=owner.scope();
            Long ownerId=owner instanceof FileParseFlowOwner.DebugOwner debug?debug.runId():owner instanceof FileParseFlowOwner.StageOwner stage?stage.requestId():((FileParseFlowOwner.UnitOwner)owner).requestId();
            resources.confirmOwnedNativeOutcome(scope.tenantId(),scope.sourceAppId(),owner instanceof FileParseFlowOwner.DebugOwner?
                    FileParseResourceContext.OwnerType.DEBUG_RUN:FileParseResourceContext.OwnerType.REQUEST,ownerId,preparation.plan(),result);
        }
        return result;
    }
    @Override public NativeCallOutcome readOnly(FileParseFlowRecoveryRepository.Candidate candidate,FileParseFlowRecoveryRepository.NativePreparation preparation) {
        var scope=candidate.run().owner().scope();var reference=preparation.reference();var plan=preparation.plan();
        if(!nativeKind().equals(reference.kind()))return new NativeCallOutcome.Unknown(reference,"FUNCTION_NATIVE_SOURCE_UNAVAILABLE");
        var found=repository.find(scope.tenantId(),scope.sourceAppId(),reference.id());
        if(found.isEmpty())return new NativeCallOutcome.Unknown(reference,"FUNCTION_NATIVE_SOURCE_UNAVAILABLE");
        var fact=found.orElseThrow();var source=ManagedFunctionToolSource.snapshot(fact);
        source.requireOriginal(candidate,preparation,fact.call().callIdentity(),fact.call().executionReference());
        return ManagedFunctionToolExecutor.outcome(fact,reference,codec);
    }
}
