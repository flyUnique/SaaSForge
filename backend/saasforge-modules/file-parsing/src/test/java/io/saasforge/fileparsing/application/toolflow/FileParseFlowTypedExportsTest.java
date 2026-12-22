package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowTypedExports;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseFlowTypedExportsTest {
    private static final String HASH="a".repeat(64);
    @Test void onlyDeclaredFinalReferencesSelectDebugFilesAndIdentityNamespacesStaySeparate() {
        for(Long app:List.of(21L,22L)) {
            var json=JsonContractSupport.strictMapper();
            var schema=new FileParseFlowPortSchema(FileParseToolSchemas.object(Map.of("selected",FileParseToolSchemas.artifact(),"business",FileParseToolSchemas.jsonObject()),Set.of("selected","business")));
            var value=json.valueToTree(Map.of("selected",Map.of("debugTechnicalFileId","11","checksumSha256",HASH),"business",Map.of("debugTechnicalFileId","12","checksumSha256",HASH)));
            var definition=FileParseFlowDefinition.parse("""
                    {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"emit","tool":{"code":"pdf.render","version":"1"},"inputs":{},"parameters":{},"retry":{"maxAttempts":1}}}
                    """);
            var plan=mock(FileParseFlowPlan.class);when(plan.definition()).thenReturn(definition);when(plan.digest()).thenReturn(HASH);when(plan.nodeSchemas()).thenReturn(Map.of("emit",schema));
            var proof=mock(FileParseFlowProof.class);when(proof.planDigest()).thenReturn(HASH);when(proof.outputDigest()).thenReturn(CanonicalJson.sha256Hex(value));
            when(proof.owner()).thenReturn(new FileParseFlowOwner.DebugOwner(new FileParseFlowScope(7L,app),100L,101L,FileParseFlowOwner.Side.CANDIDATE,"root-a",FileParseStageCode.PREPROCESS,FileParseFlowOwner.Purpose.STAGE,null,HASH,null));
            var selected=new FileParseFlowProof.Dependency("DEBUG_TECHNICAL_FILE",11L,"OUTPUT",HASH);
            when(proof.dependencies()).thenReturn(List.of(selected,new FileParseFlowProof.Dependency("DEBUG_TECHNICAL_FILE",12L,"OUTPUT",HASH),new FileParseFlowProof.Dependency("ARTIFACT",11L,"SOURCE",HASH)));
            assertThat(FileParseFlowTypedExports.read(plan,FileParseToolResult.success(value),proof)).containsExactly(selected);
            when(proof.dependencies()).thenReturn(List.of(new FileParseFlowProof.Dependency("ARTIFACT",11L,"OUTPUT",HASH)));
            assertThatThrownBy(()->FileParseFlowTypedExports.read(plan,FileParseToolResult.success(value),proof)).hasMessage("FLOW_STAGE_OUTPUT_REFERENCE_UNPROVEN");
        }
    }
}
