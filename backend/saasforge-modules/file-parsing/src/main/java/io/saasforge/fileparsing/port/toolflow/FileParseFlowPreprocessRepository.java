package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessResult;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessOutput;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPublicationContext;
import io.saasforge.fileparsing.core.toolflow.proof.PreparedNativeArtifact;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import java.util.Optional;
import java.util.function.BiFunction;

/** Owns Flow-origin facts in the existing preprocessing ledger, independently of graph acceptance. */
public interface FileParseFlowPreprocessRepository {
    record NativeFact(FileParsePreprocessUnit unit,FlowNodeRef producer,Long producerAttemptId,String callIdentity,NativeCallPlan callPlan,
            FileParseFlowPreprocessBudget budget,FileParseFlowPreprocessOutput reservedOutput,PreparedNativeArtifact returnedArtifact,Long publishedByAttemptId) { }
    record Preparation(NativeFact fact,boolean firstPreparation) { }
    Preparation prepare(FileParseFlowNodeLease lease,String callIdentity,NativeCallPlan call,FileParsePreprocessPlan plan,FileParseFlowPreprocessBudget budget);
    Optional<NativeFact> find(FileParseExecutionScope scope,Long nativeUnitId);
    /** Exact scoped published output only; original facts remain owned by the native preprocessing ledger. */
    Optional<NativeFact> findPublishedByArtifact(FileParseExecutionScope scope,Long artifactId);
    void reserveOutput(FileParseFlowNodeLease lease,Long nativeUnitId,FileParseFlowPreprocessOutput output);
    /** Actual producer result fact may finish after cancellation; this never publishes workspace rows. */
    void recordReturned(NativeFact producer,PreparedNativeArtifact artifact);
    boolean failBeforeStore(NativeFact producer,FileParsePreprocessFailure failure);
    /** Revalidates the current Flow lease, native fact, reservation and exact stored output in one short transaction. */
    FileParsePreprocessResult publish(FileParseFlowNodeLease lease,PreparedNativeArtifact prepared,
            BiFunction<FileParseFlowPublicationContext,NativeFact,FileParsePreprocessResult> publication);
}
