package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDelta;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import java.util.Optional;

/** Atomic control acceptance, separate from external execution and immutable first plan/input. */
public interface FileParseFlowRuntimeRepository {
    record Loaded(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts) { }
    record EvaluationReservation(Long id,String evaluationKey) {
        public EvaluationReservation { io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(id);io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.digest(evaluationKey); }
    }
    Loaded load(FileParseFlowRunRef run,FlowExecutionAuthority authority);
    Loaded loadForChild(FileParseFlowRunRef run,FlowExecutionAuthority authority);
    void waitBeforeClaim(io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef node,FlowExecutionAuthority authority,java.time.Instant nextRunAt,String reason);
    void failNodePreparation(io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef node,FlowExecutionAuthority authority,String safeCode);
    boolean commit(FileParseFlowRunRef run,FlowExecutionAuthority authority,long expectedVersion,FlowDelta delta);
    Optional<EvaluationReservation> reserveEvaluation(FileParseFlowRunRef run,FlowExecutionAuthority authority,FlowDelta.Evaluation evaluation);
    boolean acceptEvaluation(FileParseFlowRunRef run,FlowExecutionAuthority authority,EvaluationReservation reservation,FlowDelta.Evaluation evaluation,FileParseFlowExpressionResult result);
    void failEvaluation(FileParseFlowRunRef run,FlowExecutionAuthority authority,EvaluationReservation reservation,String safeCode);
    void freezeManifest(FileParseFlowRunRef run,FlowExecutionAuthority authority,FlowDelta.ManifestRequest request);
}
