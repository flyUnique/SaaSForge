package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowTypedExports;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.CallSelection;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import java.util.Objects;

/** Selected PREPROCESS output for an ordinary frozen extraction call. It grants no execution authority. */
public final class FileParseDebugPreparedFlowInput {
    private final FileParseDebugTechnicalFile file;
    private final FileParseArtifact source;
    private final VerifiedFlowResult graph;
    private final FileParseFlowProofVerifier proofs;
    private final DebugFlowRetainedFileProof retained;
    private FileParseDebugPreparedFlowInput(FileParseArtifact source,FileParseDebugTechnicalFile file,VerifiedFlowResult graph,FileParseFlowProofVerifier proofs,DebugFlowRetainedFileProof retained) {
        this.source=Objects.requireNonNull(source);this.file=file;this.graph=Objects.requireNonNull(graph);this.proofs=Objects.requireNonNull(proofs);this.retained=Objects.requireNonNull(retained);
    }
    public static FileParseDebugPreparedFlowInput select(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,
            FileParseDebugTechnicalFile file,VerifiedFlowResult graph,FileParseFlowProofVerifier proofs,DebugFlowRetainedFileProof retained) {
        var result=new FileParseDebugPreparedFlowInput(source,file,graph,proofs,retained);result.require(execution,call,source);return result;
    }
    public FileParseArtifact source() {return source;}
    public FileParseDebugTechnicalFile file() {return file;}
    public void require(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source) {
        require(graph.proof().owner() instanceof FileParseFlowOwner.DebugOwner && this.source.artifactId().equals(source.artifactId()) && this.source.checksumSha256().equals(source.checksumSha256()));
        var owner=(FileParseFlowOwner.DebugOwner)graph.proof().owner();
        require(owner.scope().tenantId().equals(execution.scope().tenantId()) && owner.scope().sourceAppId().equals(execution.scope().sourceAppId())
                && owner.runId().equals(execution.runId()) && owner.runCaseId().equals(execution.runCaseId()) && owner.rootCode().equals(call.rootCode())
                && owner.side().name().equals(call.side().side().name()) && owner.sidePlanDigest().equals(call.side().planDigest())
                && owner.owningStage()==FileParseStageCode.PREPROCESS && owner.purpose()==FileParseFlowOwner.Purpose.STAGE
                && graph.plan().stageCode()==FileParseStageCode.PREPROCESS
                && source.tenantId().equals(execution.scope().tenantId()) && source.sourceAppId().equals(execution.scope().sourceAppId()));
        if(file!=null)require(file.scope().equals(execution.scope()) && file.runId().equals(execution.runId()) && file.runCaseId().equals(execution.runCaseId())
                && file.side()==call.side().side() && file.planDigest().equals(call.side().planDigest()) && file.rootCode().equals(call.rootCode())
                && file.sourceRequestId().equals(source.requestId()) && file.sourceArtifactId().equals(source.artifactId()) && file.sourceDigest().equals(source.checksumSha256()));
        var verified=proofs.verify(owner,graph.proof());
        require(FileParseFlowTypedExports.read(verified.plan(),verified.result(),verified.proof()).stream().anyMatch(reference->
                reference.kind().equals(file==null?"ARTIFACT":"DEBUG_TECHNICAL_FILE") && reference.referenceId().equals(file==null?source.artifactId():file.id()) && reference.digest().equals(file==null?source.checksumSha256():file.digest())));
        if(file!=null)retained.original(file);
    }
    private static void require(boolean valid) {if(!valid)throw new IllegalArgumentException("DEBUG_FLOW_PREPARED_INPUT_INVALID");}
}
