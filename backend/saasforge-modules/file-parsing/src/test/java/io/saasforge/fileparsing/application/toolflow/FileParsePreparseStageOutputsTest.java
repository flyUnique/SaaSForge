package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.stage.FileParsePreparseStageOutputs;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageInputs;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParsePreparseStageOutputsTest {
    private final JsonMapper json=new JsonMapper();
    private final FileParseProductionStageInputs inputs=mock(FileParseProductionStageInputs.class);
    private final FileParsePreparseStageOutputs outputs=new FileParsePreparseStageOutputs(inputs,json);
    private FileParseProcessorContext context(Long app) {
        var workspace=mock(FileParseStageWorkspaceView.class);var group=mock(FileParseGroup.class);
        when(group.groupId()).thenReturn(31L);when(group.tenantId()).thenReturn(7L);when(group.sourceAppId()).thenReturn(app);when(group.requestId()).thenReturn(10L);
        when(group.state()).thenReturn(FileParseGroupState.CONFIRMED);when(workspace.groups()).thenReturn(List.of(group));
        when(inputs.build(any())).thenReturn(json.readTree("{\"groups\":[{\"source\":{\"groupId\":\"31\"}}]}"));
        return new FileParseProcessorContext(7L,app,10L,FileParseStageCode.PREPARSE,Map.of("candidate","unchanged"),
                Map.of("featureSchema",json.readTree("{\"type\":\"object\",\"additionalProperties\":false,\"required\":[\"documentType\",\"confidence\"],\"properties\":{\"documentType\":{\"type\":\"string\"},\"confidence\":{\"type\":\"number\",\"minimum\":0,\"maximum\":1}}}")),workspace,null,40L);
    }
    private FileParseFlowProof proof(FileParseProcessorContext context,FileParseToolResult result) {
        return new FileParseFlowProof(1,new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,context.sourceAppId()),10L,FileParseStageCode.PREPARSE),61L,
                "a".repeat(64),CanonicalJson.sha256Hex(inputs.build(context)),CanonicalJson.sha256Hex(result.value()),List.of(),List.of(),List.of());
    }
    @Test void typedFeaturesForEveryActualGroupPreserveOtherNativePayloadInBothApps() {
        for(Long app:List.of(21L,22L)) {
            var context=context(app);var result=FileParseToolResult.success(json.readTree("{\"documentProbes\":{\"31\":{\"documentType\":\"synthetic\",\"confidence\":0.9}}}"));
            var accepted=outputs.accept(context,proof(context,result),result);
            assertThat(accepted.safePayload()).containsEntry("candidate","unchanged");
            assertThat(json.<tools.jackson.databind.JsonNode>valueToTree(accepted.safePayload().get("documentProbes")).at("/31/documentType").asString()).isEqualTo("synthetic");
        }
    }
    @Test void nativeGroupCollectionIsMappedByTheFrozenManifestRatherThanClaimedGroupIds() {
        var context=context(21L);var collection=json.createObjectNode();
        collection.put("collectionDigest",CanonicalJson.sha256Hex(inputs.build(context).path("groups")));
        var row=collection.putArray("items").addObject().put("itemKey","group:31").put("order",0).put("outcome","SUCCEEDED");
        row.set("value",json.readTree("{\"documentType\":\"synthetic\",\"confidence\":0.9}"));
        var result=FileParseToolResult.success(collection);assertThat(outputs.accept(context,proof(context,result),result).safePayload()).containsKey("documentProbes");
        row.put("itemKey","group:32");var invalid=FileParseToolResult.success(collection);
        assertThatThrownBy(()->outputs.accept(context,proof(context,invalid),invalid)).isInstanceOf(IllegalArgumentException.class);
        row.put("itemKey","group:31");collection.put("collectionDigest","b".repeat(64));var drift=FileParseToolResult.success(collection);
        assertThatThrownBy(()->outputs.accept(context,proof(context,drift),drift)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void inventedGroupsWrongFeatureTypesAndCandidateOverridesAreRejected() {
        var context=context(21L);
        for(String value:List.of("{\"documentProbes\":{}}","{\"documentProbes\":{\"32\":{\"documentType\":\"synthetic\",\"confidence\":0.9}}}",
                "{\"documentProbes\":{\"31\":{\"documentType\":\"synthetic\",\"confidence\":1.1}}}","{\"documentProbes\":{\"31\":{\"documentType\":\"synthetic\",\"confidence\":0.9}},\"candidate\":{}}")) {
            var result=FileParseToolResult.success(json.readTree(value));
            assertThatThrownBy(()->outputs.accept(context,proof(context,result),result)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void currentInputAndOwnerMustStillMatchTheActualProof() {
        var context=context(21L);var result=FileParseToolResult.success(json.readTree("{\"documentProbes\":{\"31\":{\"documentType\":\"synthetic\",\"confidence\":0.9}}}"));var proof=proof(context,result);
        when(inputs.build(any())).thenReturn(json.readTree("{\"groups\":[]}"));
        assertThatThrownBy(()->outputs.accept(context,proof,result)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->outputs.accept(context(22L),proof,result)).isInstanceOf(IllegalArgumentException.class);
    }
}
