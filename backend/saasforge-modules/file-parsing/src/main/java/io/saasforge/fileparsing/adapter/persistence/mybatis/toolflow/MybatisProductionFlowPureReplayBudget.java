package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseQualityExecutionFence;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedQualitySelection;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPureReplayBudget;
import java.util.List;
import java.util.Objects;

import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.number;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

/** Charges real production quality work without creating a synthetic Stage FlowRun or changing its original receipt. */
public final class MybatisProductionFlowPureReplayBudget implements FileParseFlowPureReplayBudget {
    private final FileParseFlowPersistenceSupport s;
    public MybatisProductionFlowPureReplayBudget(FileParseFlowPersistenceSupport support) { s = Objects.requireNonNull(support); }
    @Override public void reserve(VerifiedQualitySelection selection, FileParseFlowRuntimeRecords.Budget delta) {
        require(selection.owner() instanceof FileParseFlowOwner.StageOwner, "FLOW_PRODUCTION_QUALITY_OWNER_REQUIRED");
        reserve((FileParseFlowOwner.StageOwner) selection.owner(), selection.owningReceiptId(), selection.executionFence(), delta);
    }
    void reserve(FileParseFlowOwner.StageOwner owner, Long receiptId, FileParseQualityExecutionFence fence, FileParseFlowRuntimeRecords.Budget delta) {
        require(owner.owningStage() == FileParseStageCode.BUSINESS_MATCH && fence != null, "FLOW_QUALITY_EXECUTION_FENCE_REQUIRED");
        require(delta.dynamicNodes() == 0, "FLOW_PURE_REPLAY_CANNOT_ALLOCATE_DURABLE_NODES");
        s.tx.executeWithoutResult(status -> {
            var current = s.lockOwner(owner); var scope = owner.scope();
            var receipt = s.row("file_parse_stage_receipt", "id", receiptId, scope, false);
            require(current.generation() == fence.ownerGeneration() && current.jobId().equals(fence.jobId())
                    && owner.requestId().equals(number(receipt, "request_id")) && fence.jobId().equals(number(receipt, "async_job_id"))
                    && number(receipt, "request_generation") == fence.ownerGeneration() && "BUSINESS_MATCH".equals(receipt.get("stage_code"))
                    && "IN_PROCESS".equals(receipt.get("execution_target")) && List.of("PREPARED", "DEFERRED", "WAITING_NODES").contains(receipt.get("status"))
                    && s.jobCurrent(scope, fence.jobId(), fence.physicalJobAttempt(), fence.deadline(), s.clock.instant(), true), "FLOW_QUALITY_EXECUTION_FENCE_STALE");
            s.reserveOwner(owner, delta);
        });
    }
}
