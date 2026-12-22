package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import java.util.Objects;

/** Historical ownership is proved by the original native receipt, independently of the current execution lease. */
public final class FileParseProductionFlowOwners {
    private final FileParseRequestRepository requests;
    private final FileParseStageReceiptRepository receipts;
    private final java.util.Optional<FileParseProductionProjectionTargets> projections;

    public FileParseProductionFlowOwners(FileParseRequestRepository requests, FileParseStageReceiptRepository receipts) {
        this(requests,receipts,java.util.Optional.empty());
    }
    public FileParseProductionFlowOwners(FileParseRequestRepository requests,FileParseStageReceiptRepository receipts,
            java.util.Optional<FileParseProductionProjectionTargets> projections) {
        this.requests = Objects.requireNonNull(requests);
        this.receipts = Objects.requireNonNull(receipts);
        this.projections=Objects.requireNonNull(projections);
    }

    public void verify(FileParseFlowRuntimeRecords.FlowRunSnapshot run) {
        require(run.owner() instanceof FileParseFlowOwner.StageOwner);
        var owner = (FileParseFlowOwner.StageOwner) run.owner();
        var scope = owner.scope();
        var request = requests.findSnapshotById(scope.tenantId(), scope.sourceAppId(), owner.requestId())
                .orElseThrow(FileParseProductionFlowOwners::invalid);
        require(Objects.equals(request.tenantId(), scope.tenantId())
                && Objects.equals(request.sourceAppId(), scope.sourceAppId())
                && Objects.equals(request.requestId(), owner.requestId())
                && run.definition().kind() == FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE);
        io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition originalStage=null;
        if(owner.projectionGroupId()==null)require(Objects.equals(request.profileVersionId(),run.definition().profileVersionId()));
        else {
            var selected=projections.orElseThrow(FileParseProductionFlowOwners::invalid).resolve(
                    new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(scope.tenantId(),scope.sourceAppId(),owner.requestId()),
                    java.util.List.of(owner.projectionGroupId()),request.profileVersionId(),owner.owningStage()).get(owner.projectionGroupId());
            require(selected!=null && selected.stage()!=null && FileParseFlowHosts.isHost(selected.stage()) && selected.stage().frozenFlow()!=null
                    && Objects.equals(selected.group().groupId(),owner.projectionGroupId()) && scope.sourceAppId().equals(selected.definition().appId())
                    && Objects.equals(selected.root().profileVersionId(),request.profileVersionId())
                    && Objects.equals(selected.definition().profileVersionId(),run.definition().profileVersionId())
                    && selected.stage().frozenFlow().plan().stageCode()==owner.owningStage()
                    && selected.stage().frozenFlow().plan().digest().equals(run.planDigest())
                    && owner.projectionGroupId().toString().equals(run.inputPayload().select("/projection/source/groupId").asString()));
            originalStage=io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.activeStage(selected.root(),owner.owningStage());
            require(originalStage!=null);
        }
        var receipt = receipts.findById(scope.tenantId(), scope.sourceAppId(), run.activeReceiptId())
                .orElseThrow(FileParseProductionFlowOwners::invalid);
        require(Objects.equals(receipt.tenantId(), scope.tenantId())
                && Objects.equals(receipt.sourceAppId(), scope.sourceAppId())
                && Objects.equals(receipt.receiptId(), run.activeReceiptId())
                && Objects.equals(receipt.requestId(), owner.requestId())
                && Objects.equals(receipt.asyncJobId(), run.parentJobId())
                && receipt.stageCode() == owner.owningStage()
                && (originalStage==null?FileParseFlowHosts.isHost(owner.owningStage(), receipt.processorCode(), receipt.processorVersion())
                    :originalStage.processorCode().equals(receipt.processorCode()) && originalStage.processorVersion().equals(receipt.processorVersion()))
                && receipt.executionTarget() == FileParseExecutionTarget.IN_PROCESS
                && receipt.requestGeneration() == run.ownerGeneration());
    }

    private static void require(boolean valid) { if (!valid) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("FLOW_PRODUCTION_OWNER_INVALID"); }
}
