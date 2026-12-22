package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageExecutionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseStageContract;
import java.util.Objects;
import java.util.Set;

/** One exact native host per stage. Pending passes unchanged to the existing receipt/scheduler protocol. */
public final class FileParseToolFlowHostProcessor implements FileParseStageProcessor {
    private final FileParseStageContract contract;
    private final FileParseFlowStageExecutionPort execution;
    private final FileParseProcessorDescriptor descriptor;
    private final io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier proofs;
    public FileParseToolFlowHostProcessor(FileParseStageContract contract, FileParseFlowStageExecutionPort execution,
            FileParseProcessorDescriptor descriptor, io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier proofs) {
        this.contract = Objects.requireNonNull(contract); this.execution = Objects.requireNonNull(execution);
        this.descriptor = Objects.requireNonNull(descriptor);this.proofs=Objects.requireNonNull(proofs);
        if (!FileParseFlowHosts.isHost(contract.stageCode(), descriptor.processorCode(), descriptor.processorVersion())
                || descriptor.stageCode() != contract.stageCode() || descriptor.skippable()
                || !descriptor.supportedTargets().equals(Set.of(FileParseExecutionTarget.IN_PROCESS)))
            throw new IllegalArgumentException("FLOW_HOST_DESCRIPTOR_MISMATCH");
    }
    @Override public FileParseProcessorDescriptor descriptor() { return descriptor; }
    @Override public long maximumInputBytes() { return 20L * 1024 * 1024; }
    @Override public long maximumOutputBytes() { return 20L * 1024 * 1024; }
    @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
        Object captured=context.safeInputs().get("stageAttempt");
        if(!(captured instanceof Integer parentAttempt) || parentAttempt<1)throw new IllegalArgumentException("FLOW_PARENT_ATTEMPT_REQUIRED");
        var admission = contract.prepare(context);
        Object tick=context.safeInputs().get("_fileParseFlowTickDeadline");
        if(tick!=null && !(tick instanceof String))throw new IllegalArgumentException("FLOW_COORDINATION_STOP_INVALID");
        var stop=tick==null?null:java.time.Instant.parse((String)tick);
        var completed = execution.execute(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowStageInvocation(admission,parentAttempt,stop));
        if (!completed.proof().owner().equals(admission.owner()) || !completed.proof().planDigest().equals(admission.plan().digest())
                || !completed.proof().inputDigest().equals(admission.input().digest())
                || !completed.proof().outputDigest().equals(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(completed.output().value())))
            throw new IllegalArgumentException("FLOW_STAGE_COMPLETION_MISMATCH");
        proofs.verify(admission.owner(),completed.proof());
        var accepted = contract.finish(context, completed.proof(), completed.output());
        var payload = new java.util.LinkedHashMap<>(accepted.safePayload());
        payload.put(io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOF, completed.proof());
        return new FileParseProcessorResult(accepted.outcome(), payload, accepted.issues(), accepted.createdArtifactIds(),
                accepted.createdGroupIds(), accepted.createdCandidateItemIds(), accepted.checkpointId());
    }
}
