package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/** Final typed graph exports select publications; the proof still retains discarded native effects for audit. */
public final class FileParseFlowStageExports {
    private final FileParseFlowRunRepository runs;
    private final FileParseFlowPlanResolver plans;
    public FileParseFlowStageExports(FileParseFlowRunRepository runs,FileParseFlowPlanResolver plans) {
        this.runs=Objects.requireNonNull(runs);this.plans=Objects.requireNonNull(plans);
    }
    public Set<Long> selectedArtifacts(FileParseFlowProof proof,FileParseToolResult output) {
        require(!(proof.owner() instanceof FileParseFlowOwner.DebugOwner) && output.failure()==null);
        var run=runs.find(new FileParseFlowRunRef(proof.owner().scope(),proof.flowRunId())).orElseThrow(FileParseFlowStageExports::invalid);
        require(run.owner().equals(proof.owner()) && run.id().equals(proof.flowRunId()) && run.state()==FileParseFlowState.SUCCEEDED
                && run.planDigest().equals(proof.planDigest()) && run.inputDigest().equals(proof.inputDigest())
                && Objects.equals(run.resultDigest(),proof.outputDigest()) && proof.outputDigest().equals(CanonicalJson.sha256Hex(output.value())));
        var plan=plans.resolve(run).plan();require(plan.digest().equals(proof.planDigest()) && plan.stageCode()==proof.owner().toolStage());
        var selected=new LinkedHashSet<Long>();
        for(var reference:FileParseFlowTypedExports.read(plan,output,proof))
            if(reference.kind().equals("ARTIFACT") && reference.role().equals("OUTPUT"))selected.add(reference.referenceId());
        return java.util.Collections.unmodifiableSet(selected);
    }
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FLOW_STAGE_OUTPUT_REFERENCE_UNPROVEN");}
}
