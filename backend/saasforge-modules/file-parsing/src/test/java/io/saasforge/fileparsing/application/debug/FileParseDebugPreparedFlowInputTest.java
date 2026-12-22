package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseDebugPreparedFlowInputTest {
    private static final String HASH="a".repeat(64);
    @Test void selectedPreprocessFileKeepsActualCallSourceAndRevalidatesProofForBothApps() {
        for(Long app:List.of(21L,22L)) {
            var scope=new FileParseDebugRecords.Scope(7L,app);
            var execution=new FileParseDebugExecution(scope,100L,101L,200L,0,1,"token",1);
            var owner=new FileParseFlowOwner.DebugOwner(new FileParseFlowScope(7L,app),100L,101L,FileParseFlowOwner.Side.CANDIDATE,"root-a",FileParseStageCode.PREPROCESS,FileParseFlowOwner.Purpose.STAGE,null,HASH,null);
            var proof=mock(FileParseFlowProof.class);when(proof.owner()).thenReturn(owner);when(proof.planDigest()).thenReturn(HASH);when(proof.flowRunId()).thenReturn(1000L);
            var value=io.saasforge.common.json.JsonContractSupport.strictMapper().valueToTree(Map.of("debugTechnicalFileId","901","checksumSha256",HASH));
            when(proof.outputDigest()).thenReturn(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(value));
            when(proof.dependencies()).thenReturn(List.of(new FileParseFlowProof.Dependency("DEBUG_TECHNICAL_FILE",901L,"OUTPUT",HASH)));
            var plan=mock(FileParseFlowPlan.class);when(plan.stageCode()).thenReturn(FileParseStageCode.PREPROCESS);when(plan.digest()).thenReturn(HASH);
            var definition=FileParseFlowDefinition.parse("{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":{\"type\":\"TOOL\",\"id\":\"emit\",\"tool\":{\"code\":\"pdf.render\",\"version\":\"1\"},\"inputs\":{},\"parameters\":{},\"retry\":{\"maxAttempts\":1}}}");
            when(plan.definition()).thenReturn(definition);when(plan.nodeSchemas()).thenReturn(Map.of("emit",new FileParseFlowPortSchema(FileParseToolSchemas.artifact())));
            var graph=mock(VerifiedFlowResult.class);when(graph.proof()).thenReturn(proof);when(graph.plan()).thenReturn(plan);when(graph.result()).thenReturn(FileParseToolResult.success(value));
            var verifier=mock(FileParseFlowProofVerifier.class);when(verifier.verify(owner,proof)).thenReturn(graph);
            var retained=mock(DebugFlowRetainedFileProof.class);
            var file=mock(FileParseDebugTechnicalFile.class);when(file.id()).thenReturn(901L);when(file.fileId()).thenReturn(1901L);when(file.digest()).thenReturn(HASH);when(file.scope()).thenReturn(scope);
            when(file.runId()).thenReturn(100L);when(file.runCaseId()).thenReturn(101L);when(file.side()).thenReturn(FileParseDebugPlan.Side.CANDIDATE);when(file.planDigest()).thenReturn(HASH);when(file.rootCode()).thenReturn("root-a");
            when(file.sourceRequestId()).thenReturn(400L);when(file.sourceArtifactId()).thenReturn(401L);when(file.sourceDigest()).thenReturn(HASH);when(file.role()).thenReturn(Role.INPUT_PNG);
            var source=mock(FileParseArtifact.class);when(source.tenantId()).thenReturn(7L);when(source.sourceAppId()).thenReturn(app);when(source.requestId()).thenReturn(400L);when(source.artifactId()).thenReturn(401L);when(source.checksumSha256()).thenReturn(HASH);
            var selection=new FileParseDebugPlan.Selection(FileParseDebugPlan.Side.CANDIDATE,HASH);
            var call=new FileParseDebugTechnicalPlan.CallSelection(selection,"root-a","extract",HASH);
            var input=FileParseDebugPreparedFlowInput.select(execution,call,source,file,graph,verifier,retained);
            assertThat(input.file()).isSameAs(file);input.require(execution,call,source);
            var passThrough=io.saasforge.common.json.JsonContractSupport.strictMapper().valueToTree(Map.of("artifactId","401","checksumSha256",HASH));
            when(proof.outputDigest()).thenReturn(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(passThrough));
            when(proof.dependencies()).thenReturn(List.of(new FileParseFlowProof.Dependency("ARTIFACT",401L,"SOURCE",HASH)));
            when(graph.result()).thenReturn(FileParseToolResult.success(passThrough));
            assertThat(FileParseDebugPreparedFlowInput.select(execution,call,source,null,graph,verifier,retained).file()).isNull();
            when(proof.outputDigest()).thenReturn(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(value));
            when(proof.dependencies()).thenReturn(List.of(new FileParseFlowProof.Dependency("DEBUG_TECHNICAL_FILE",901L,"OUTPUT",HASH)));
            when(graph.result()).thenReturn(FileParseToolResult.success(value));
            when(file.side()).thenReturn(FileParseDebugPlan.Side.BASELINE);
            assertThatThrownBy(()->input.require(execution,call,source)).hasMessage("DEBUG_FLOW_PREPARED_INPUT_INVALID");
        }
    }
}
