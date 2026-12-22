package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageExports;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseFlowStageExportsTest {
    private final FileParseFlowRunRepository runs=mock(FileParseFlowRunRepository.class);
    private final FileParseFlowPlanResolver plans=mock(FileParseFlowPlanResolver.class);
    private final FileParseFlowStageExports exports=new FileParseFlowStageExports(runs,plans);
    private record Fixture(FileParseFlowProof proof,FileParseToolResult output) { }
    private Fixture fixture(Long app,Long selected,String digest) {
        var json=JsonContractSupport.strictMapper();var owner=new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,app),10L,FileParseStageCode.PREPROCESS);
        var value=json.valueToTree(Map.of("items",List.of(Map.of("outcome","SUCCEEDED","value",Map.of("artifact",Map.of("artifactId",selected.toString(),"checksumSha256",digest))),
                Map.of("outcome","KNOWN_FAILED")),"business",Map.of("artifactId","12","checksumSha256","c".repeat(64))));
        var proof=mock(FileParseFlowProof.class);when(proof.owner()).thenReturn(owner);when(proof.flowRunId()).thenReturn(60L);when(proof.planDigest()).thenReturn("a".repeat(64));when(proof.inputDigest()).thenReturn("b".repeat(64));when(proof.outputDigest()).thenReturn(CanonicalJson.sha256Hex(value));
        when(proof.dependencies()).thenReturn(List.of(new FileParseFlowProof.Dependency("ARTIFACT",11L,"OUTPUT","c".repeat(64)),
                new FileParseFlowProof.Dependency("ARTIFACT",12L,"OUTPUT","c".repeat(64)),new FileParseFlowProof.Dependency("ARTIFACT",13L,"SOURCE","c".repeat(64))));
        var run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);when(run.id()).thenReturn(60L);when(run.owner()).thenReturn(owner);when(run.state()).thenReturn(FileParseFlowState.SUCCEEDED);
        when(run.planDigest()).thenReturn("a".repeat(64));when(run.inputDigest()).thenReturn("b".repeat(64));when(run.resultDigest()).thenReturn(CanonicalJson.sha256Hex(value));when(runs.find(new FileParseFlowRunRef(owner.scope(),60L))).thenReturn(Optional.of(run));
        JsonNode body=FileParseToolSchemas.object(Map.of("artifact",FileParseToolSchemas.artifact()),Set.of("artifact"));
        JsonNode row=FileParseToolSchemas.object(Map.of("outcome",FileParseToolSchemas.string(32),"value",body),Set.of("outcome"));
        var schema=new FileParseFlowPortSchema(FileParseToolSchemas.object(Map.of("items",FileParseToolSchemas.array(row,100,null),"business",FileParseToolSchemas.jsonObject()),Set.of("items","business")));
        var definition=FileParseFlowDefinition.parse("""
                {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"emit","tool":{"code":"pdf.inspect","version":"1"},"inputs":{},"parameters":{},"retry":{"maxAttempts":1}}}
                """);
        var plan=mock(FileParseFlowPlan.class);when(plan.definition()).thenReturn(definition);when(plan.digest()).thenReturn("a".repeat(64));when(plan.stageCode()).thenReturn(FileParseStageCode.PREPROCESS);when(plan.nodeSchemas()).thenReturn(Map.of("emit",schema));when(plans.resolve(run)).thenReturn(new FileParseFlowPlanResolver.Resolved(plan,false,false));
        return new Fixture(proof,FileParseToolResult.success(value));
    }
    @Test void onlyTypedFinalExportsArePublishedWhileDiscardedFallbackFilesRemainProofDependencies() {
        for(Long app:List.of(21L,22L)) {
            var f=fixture(app,11L,"c".repeat(64));assertThat(exports.selectedArtifacts(f.proof,f.output)).containsExactly(11L);
        }
    }
    @Test void originalSourcesDoNotBecomeNewOutputsAndAChangedReferenceCannotBorrowAnOutputDependency() {
        var source=fixture(21L,13L,"c".repeat(64));assertThat(exports.selectedArtifacts(source.proof,source.output)).isEmpty();
        var changed=fixture(21L,11L,"d".repeat(64));assertThatThrownBy(()->exports.selectedArtifacts(changed.proof,changed.output)).hasMessage("FLOW_STAGE_OUTPUT_REFERENCE_UNPROVEN");
    }
}
