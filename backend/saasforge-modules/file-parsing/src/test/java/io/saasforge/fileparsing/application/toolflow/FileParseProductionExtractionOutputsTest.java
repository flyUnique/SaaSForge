package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.extract.CollectPagesTool;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionExtractionOutputs;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseProductionExtractionOutputsTest {
    private static final String HASH="a".repeat(64);
    private final FileParseProductionUnitFlowOwnersTest owners=new FileParseProductionUnitFlowOwnersTest();
    private final FileParseFlowRunRepository runs=mock(FileParseFlowRunRepository.class);
    private final FileParseFlowProofVerifier proofs=mock(FileParseFlowProofVerifier.class);
    private final FileParseToolRegistry tools=new FileParseToolRegistry(List.of(new CollectPagesTool()));
    private record Fixture(FileParseProductionUnitFlowOwnersTest.Fixture nativeOwner,FileParseProcessorContext context,FileParseFlowProof proof,FileParseToolResult output) { }
    private Fixture fixture(Long app,boolean repair) {
        var f=owners.fixture(app,repair);var json=JsonContractSupport.strictMapper();var unit=f.unit();
        var running=new FileParseUnitSnapshot(unit.unitId(),unit.scope(),unit.plan(),FileParseUnitSnapshot.State.RUNNING,7,1,Instant.parse("2026-11-01T00:00:00Z"),null,null,List.of(),null,false,unit.parentAttempt(),null);
        when(owners.units.findById(unit.scope(),unit.unitId())).thenReturn(java.util.Optional.of(running));
        var values=json.valueToTree(Map.of("extractedCandidate",Map.of("text","actual"),"sourceArtifactIds",List.of("61")));
        var input=json.valueToTree(Map.of("pages",List.of(Map.of("source",Map.of("artifactId","61","checksumSha256",HASH)))));
        String inputDigest=CanonicalJson.sha256Hex(input);var output=new FileParseToolResult(values,List.of(201L,202L),List.of(),null);
        var plan=mock(FileParseFlowPlan.class);when(plan.digest()).thenReturn(HASH);
        var proof=new FileParseFlowProof(1,f.run().owner(),71L,HASH,inputDigest,CanonicalJson.sha256Hex(values),
                List.of(new FileParseFlowProof.NodeFact(81L,91L,HASH,CanonicalJson.sha256Hex(values),FileParseFlowCompiler.descriptorDigest(new CollectPagesTool().descriptor()),null)),List.of(),List.of());
        var verified=new VerifiedFlowResult(proof,plan,output,input);when(proofs.verify(proof.owner(),proof)).thenReturn(verified);
        when(f.run().id()).thenReturn(71L);when(f.run().planDigest()).thenReturn(HASH);when(f.run().inputDigest()).thenReturn(inputDigest);when(f.run().executionWindowNo()).thenReturn(1);
        when(runs.find(new FileParseFlowRunRef(proof.owner().scope(),71L))).thenReturn(java.util.Optional.of(f.run()));
        when(runs.currentWindow(new FileParseFlowRunRef(proof.owner().scope(),71L))).thenReturn(new FileParseFlowExecutionWindow(7,900L,40L,1,Instant.parse("2026-11-01T00:00:00Z"),7L,1,"actual-parent"));
        var context=new FileParseProcessorContext(7L,app,10L,FileParseStageCode.EXTRACT,Map.of("_fileParseUnitId",unit.unitId().toString(),"_fileParseUnitAttempt",1,
                "_fileParseUnitGeneration","7","_fileParseUnitPlanDigest",CanonicalJson.sha256Hex(json.valueToTree(unit.plan())),"asyncJobId","900"),Map.of(),null,null,40L);
        return new Fixture(f,context,proof,output);
    }
    private FileParseProductionExtractionOutputs outputs() {return new FileParseProductionExtractionOutputs(owners.units,runs,proofs,tools,new FileParseFlowStageSchemas());}
    @Test void actualRootAndRepairResultsExportStandardNativeCandidatesAndAllAuditedArtifactsInBothApps() {
        for(long app:List.of(21L,22L))for(boolean repair:List.of(false,true)) {
            var f=fixture(app,repair);var result=outputs().accept(f.context,f.proof,f.output);
            assertThat(result.safePayload()).containsOnlyKeys("extractedCandidate","sourceArtifactIds");
            assertThat((tools.jackson.databind.JsonNode)JsonContractSupport.strictMapper().valueToTree(result.safePayload().get("extractedCandidate"))).isEqualTo(f.output.value().path("extractedCandidate"));
            assertThat(result.createdArtifactIds()).containsExactly(201L,202L);
        }
    }
    @Test void anotherUnitOrAChangedCandidateCannotBorrowTheIndependentFlowProof() {
        var f=fixture(21L,false);var wrong=new FileParseProcessorContext(7L,22L,10L,FileParseStageCode.EXTRACT,f.context.safeInputs(),Map.of(),null,null,40L);
        assertThatThrownBy(()->outputs().accept(wrong,f.proof,f.output)).hasMessage("FLOW_NATIVE_EXTRACTION_EXPORT_INVALID");
        var changed=FileParseToolResult.success(JsonContractSupport.strictMapper().valueToTree(Map.of("extractedCandidate",Map.of("text","forged"),"sourceArtifactIds",List.of("61"))));
        assertThatThrownBy(()->outputs().accept(f.context,f.proof,changed)).hasMessage("FLOW_NATIVE_EXTRACTION_EXPORT_INVALID");
    }
    @Test void anOldNativeAttemptCannotPublishAnOtherwiseValidRetainedResult() {
        var f=fixture(22L,true);
        when(runs.currentWindow(new FileParseFlowRunRef(f.proof.owner().scope(),71L))).thenReturn(new FileParseFlowExecutionWindow(7,900L,40L,1,Instant.parse("2026-11-01T00:00:00Z"),7L,2,"actual-parent"));
        assertThatThrownBy(()->outputs().accept(f.context,f.proof,f.output)).hasMessage("FLOW_NATIVE_EXTRACTION_EXPORT_INVALID");
    }
}
