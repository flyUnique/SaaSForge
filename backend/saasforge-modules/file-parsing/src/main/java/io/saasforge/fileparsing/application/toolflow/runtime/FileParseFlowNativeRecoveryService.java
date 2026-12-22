package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeInspectionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import java.util.LinkedHashMap;
import java.util.Objects;

/** Native facts are inspected outside owner transactions; only current supervision can install a new acceptance frontier. */
public final class FileParseFlowNativeRecoveryService implements FileParseFlowRecoveryPort {
    private final FileParseFlowRecoveryRepository repository;
    private final FileParseFlowPlanResolver plans;
    private final FileParseToolRegistry tools;
    private final FileParseFlowNativeInspectionPort inspection;
    private final io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository proofs;
    public FileParseFlowNativeRecoveryService(FileParseFlowRecoveryRepository repository,FileParseFlowPlanResolver plans,
            FileParseToolRegistry tools,FileParseFlowNativeInspectionPort inspection) {
        this(repository, plans, tools, inspection, null);
    }
    public FileParseFlowNativeRecoveryService(FileParseFlowRecoveryRepository repository, FileParseFlowPlanResolver plans,
            FileParseToolRegistry tools, FileParseFlowNativeInspectionPort inspection,
            io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository proofs) {
        this.proofs = proofs;
        this.repository=Objects.requireNonNull(repository);this.plans=Objects.requireNonNull(plans);
        this.tools=Objects.requireNonNull(tools);this.inspection=Objects.requireNonNull(inspection);
    }
    @Override public void recover(FileParseFlowRunRef run,FlowExecutionAuthority authority) {
        recoverWithin(run,authority,() -> true);
    }
    @Override public void recoverUntil(FileParseFlowRunRef run,FlowExecutionAuthority authority,java.time.Clock clock,java.time.Instant stop) {
        Objects.requireNonNull(clock); Objects.requireNonNull(stop);
        recoverWithin(run,authority,() -> clock.instant().isBefore(stop));
    }
    private void recoverWithin(FileParseFlowRunRef run,FlowExecutionAuthority authority,java.util.function.BooleanSupplier withinBudget) {
        if(!withinBudget.getAsBoolean())return;
        java.util.function.BiFunction<FileParseFlowRecoveryRepository.Candidate, FileParseFlowRecoveryRepository.NativePreparation,
                FileParseFlowRecoveryRepository.Candidate> originalSources = null;
        for(var candidate:repository.candidates(run,authority)) {
            if(!withinBudget.getAsBoolean())return;
            var plan=plans.resolve(candidate.run()).plan();
            if(!plan.digest().equals(candidate.run().planDigest()))throw new IllegalStateException("FLOW_RECOVERY_PLAN_DRIFT");
            var definition=FileParseFlowDefinitionIndex.of(plan.definition().body()).get(candidate.node().nodePath());
            if(!(definition instanceof FileParseFlowNodeDefinition.Tool call))throw new IllegalStateException("FLOW_RECOVERY_NOT_A_TOOL");
            var descriptor=tools.require(call.tool().code(),call.tool().version()).descriptor();
            if(!FileParseFlowCompiler.descriptorDigest(descriptor).equals(candidate.attempt().toolDigest()))throw new IllegalStateException("FLOW_RECOVERY_TOOL_DRIFT");
            if (proofs != null && originalSources == null) {
                originalSources = io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowNativeProofVerifier.originalSources(
                        proofs.read(candidate.run().owner(), run), kind -> inspection instanceof FileParseFlowNativeInspectionRegistry registry
                                && registry.hasDerivedInput(kind));
            }
            var outcomes=new LinkedHashMap<Long,NativeCallOutcome>();
            for(var preparation:candidate.preparations()) {
                if(!withinBudget.getAsBoolean())return;
                NativeCallOutcome outcome;
                try {
                    var original = originalSources == null ? candidate : originalSources.apply(candidate, preparation);
                    var source = originalSources == null ? preparation : original.preparations().getFirst();
                    outcome = Objects.requireNonNull(inspection.inspect(original, source)).observeAs(preparation.reference());
                }
                catch(RuntimeException unavailable) {outcome=new NativeCallOutcome.Unknown(preparation.reference(),"NATIVE_SOURCE_UNAVAILABLE");}
                if(!outcome.reference().equals(preparation.reference()))throw new IllegalStateException("FLOW_RECOVERY_NATIVE_REFERENCE_DRIFT");
                outcomes.put(preparation.decisionId(),outcome);
            }
            if(!withinBudget.getAsBoolean())return;
            repository.recover(candidate,authority,plan,descriptor,outcomes);
        }
    }
}
