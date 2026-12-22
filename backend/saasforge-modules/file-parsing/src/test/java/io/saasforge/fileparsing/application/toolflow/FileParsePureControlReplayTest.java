package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import io.saasforge.fileparsing.adapter.toolflow.transform.ProjectionTransformTool;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseProjectionFlowReplayer;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.proof.ProjectionFlowProof;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedQualitySelection;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPureReplaySources;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParsePureControlReplayTest {
    @Test void allSixControlsPreserveSourcesAndUseRetainedEvalReceiptsOnFinalVerification() {
        try (var nativeRuntime = new FileParseToolFlowTestRuntime()) {
            var json = JsonContractSupport.strictMapper();
            var tool = new ProjectionTransformTool("projection.clean", FileParseProjectionTransformRegistry.builtins(json), "builtin.clean", "1");
            var registry = new FileParseToolRegistry(List.of(tool));
            var input = json.readTree("""
                    {"projection":{"source":{"groupId":"21","rootCodes":["root"],"artifacts":[{"artifactId":"11","checksumSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}]},
                    "candidates":[{"rootCode":"root","sourceRefs":["artifact:11"],"value":{"title":" hello "}}],"retainedProblems":[],"transformations":[],"executions":[]}}
                    """);
            ((ObjectNode) input).set("groups", json.createArrayNode().add(input.path("projection")));
            var schema = FileParseToolSchemas.object(Map.of("projection", ProjectionTransformTool.projectionSchema(), "groups",
                    FileParseToolSchemas.array(ProjectionTransformTool.projectionSchema(), 2, "GROUP_MANIFEST")), Set.of("projection", "groups"));
            String loop = "{\"type\":\"FOREACH\",\"id\":\"groups\",\"items\":{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/groups\"},\"parallelism\":2,\"failurePolicy\":\"REQUIRE_ALL\",\"body\":{\"type\":\"PARALLEL\",\"id\":\"both\",\"join\":\"ALL\",\"branches\":[{\"code\":\"left\",\"body\":"+tool("left", "ITEM", "", null)+"},{\"code\":\"right\",\"body\":"+tool("right", "ITEM", "", null)+"}]}}";
            String fallback = "{\"type\":\"FALLBACK\",\"id\":\"fallback\",\"continueOn\":{\"qualityRejected\":true,\"contentReasons\":[]},\"attempts\":[{\"code\":\"first\",\"body\":"+tool("first", "STAGE_INPUT", "/projection", null)+",\"acceptance\":{\"expression\":"+condition("false")+"}},{\"code\":\"backup\",\"body\":"+tool("backup", "STAGE_INPUT", "/projection", null)+"}]}";
            String choice = "{\"type\":\"SWITCH\",\"id\":\"choice\",\"cases\":[{\"code\":\"selected\",\"when\":"+condition("true")+",\"body\":"+tool("selected", "NODE_OUTPUT", "/projection", "fallback")+"}],\"default\":{\"code\":\"otherwise\",\"body\":"+tool("otherwise", "STAGE_INPUT", "/projection", null)+"}}";
            var definition = FileParseFlowDefinition.parse("{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":{\"type\":\"SEQUENCE\",\"id\":\"all\",\"steps\":["+loop+","+fallback+","+choice+"],\"yield\":{\"type\":\"REFERENCE\",\"from\":\"NODE_OUTPUT\",\"node\":\"choice\",\"pointer\":\"\"}}}");
            var plan = new FileParseFlowCompiler(registry, nativeRuntime.expressions).compile(new FileParseFlowCompileRequest(definition, FileParseStageCode.CLEAN,
                    new FileParseFlowPortSchema(schema), ExpressionScopeKey.app(21L), "quality", 1, FileParseFlowLimits.defaults(), FileParseFlowCompileRequest.Mode.VALIDATE));
            var owner = new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L, 21L), 10L, FileParseStageCode.BUSINESS_MATCH);
            var selection = new VerifiedQualitySelection(owner, 45L, "repair-two", List.of(new ProjectionFlowProof.Selection(100L, 102L, 8, 1, "a".repeat(64))), input);
            var charges = new ArrayList<FileParseFlowRuntimeRecords.Budget>();
            var replay = new FileParseProjectionFlowReplayer(registry, nativeRuntime.expressions, (selected, delta) -> charges.add(delta),
                    (selected, source) -> List.of(new FileParseFlowPureReplaySources.Item("group-21", 0, FileParseFlowRuntimeRecords.SourceKind.GROUP,
                            21L, CanonicalJson.sha256Hex(source.get(0)), source.get(0))));
            var proof = replay.replay(selection, List.of(plan));
            assertThat(proof.value().path("projection").path("candidates").get(0).path("value").path("title").asString()).isEqualTo("hello");
            assertThat(nativeRuntime.evaluations).hasValue(2);
            assertThat(charges.stream().mapToLong(FileParseFlowRuntimeRecords.Budget::expressionEvaluations).sum()).isEqualTo(2);
            int reservations = charges.size();
            assertThat(replay.verify(selection, List.of(plan), proof)).isEqualTo(proof);
            assertThat(charges).hasSize(reservations);
            assertThat(nativeRuntime.evaluations).hasValue(2);
            var evidence = proof.stages().getFirst().evaluationFacts();
            assertThat(evidence.path("invocations")).hasSize(5);
            assertThat(evidence.path("invocations")).allMatch(value -> value.has("path") && value.has("items")
                    && value.has("inputDigest") && value.has("outputDigest") && !value.has("attemptId"));
            assertThat(evidence.path("decisions")).anyMatch(value -> value.path("kind").asString().equals("FALLBACK_PREFIX"));
            ((ObjectNode) evidence).set("evaluations", json.createObjectNode());
            var stage = proof.stages().getFirst();
            var missing = new ProjectionFlowProof(1, 45L, "repair-two", selection.selectedUnits(), List.of(new ProjectionFlowProof.Stage(stage.stage(),
                    stage.planDigest(), stage.inputDigest(), stage.outputDigest(), evidence)), proof.value(), proof.finalDigest());
            assertThatThrownBy(() -> replay.verify(selection, List.of(plan), missing)).hasMessageContaining("PURE_PROOF");
            assertThat(nativeRuntime.evaluations).hasValue(2);
        }
    }
    @Test void anExplicitItemLimitRejectsPureReplayBeforeAnySourceResolution() {
        try(var nativeRuntime=new FileParseToolFlowTestRuntime()) {
            var json=JsonContractSupport.strictMapper();
            var tool=new ProjectionTransformTool("projection.clean",FileParseProjectionTransformRegistry.builtins(json),"builtin.clean","1");
            var registry=new FileParseToolRegistry(List.of(tool));
            var input=json.readTree("""
                    {"projection":{"source":{"groupId":"21","rootCodes":["root"],"artifacts":[{"artifactId":"11","checksumSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}]},
                    "candidates":[{"rootCode":"root","sourceRefs":["artifact:11"],"value":{"title":" hello "}}],"retainedProblems":[],"problemSources":[],"transformations":[],"executions":[]}}
                    """);
            ((ObjectNode)input).set("groups",json.createArrayNode().add(input.path("projection")).add(input.path("projection")));
            var schema=FileParseToolSchemas.object(Map.of("projection",ProjectionTransformTool.projectionSchema(),"groups",
                    FileParseToolSchemas.array(ProjectionTransformTool.projectionSchema(),2,"GROUP_MANIFEST")),Set.of("projection","groups"));
            String loop="{\"type\":\"FOREACH\",\"id\":\"groups\",\"items\":{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/groups\"},\"parallelism\":2,\"maximumItems\":1,\"failurePolicy\":\"REQUIRE_ALL\",\"body\":"+tool("clean","ITEM","",null)+"}";
            var definition=FileParseFlowDefinition.parse("{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":{\"type\":\"SEQUENCE\",\"id\":\"all\",\"steps\":["+loop+"],\"yield\":{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"\"}}}");
            var plan=new FileParseFlowCompiler(registry,nativeRuntime.expressions).compile(new FileParseFlowCompileRequest(definition,FileParseStageCode.CLEAN,
                    new FileParseFlowPortSchema(schema),ExpressionScopeKey.app(21L),"quality",1,FileParseFlowLimits.defaults(),FileParseFlowCompileRequest.Mode.VALIDATE));
            var owner=new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,21L),10L,FileParseStageCode.BUSINESS_MATCH);
            var selection=new VerifiedQualitySelection(owner,45L,"repair-two",List.of(new ProjectionFlowProof.Selection(100L,102L,8,1,"a".repeat(64))),input);
            var sources=org.mockito.Mockito.mock(FileParseFlowPureReplaySources.class);
            var replay=new FileParseProjectionFlowReplayer(registry,nativeRuntime.expressions,(selected,charge)->{},sources);
            assertThatThrownBy(()->replay.replay(selection,List.of(plan))).isInstanceOf(IllegalArgumentException.class);
            org.mockito.Mockito.verifyNoInteractions(sources);
        }
    }
    private static String tool(String id, String from, String pointer, String node) {
        return "{\"type\":\"TOOL\",\"id\":\""+id+"\",\"tool\":{\"code\":\"projection.clean\",\"version\":\"1\"},\"inputs\":{\"projection\":{\"type\":\"REFERENCE\",\"from\":\""+from+"\",\"pointer\":\""+pointer+"\""+(node==null?"":",\"node\":\""+node+"\"")+"}},\"parameters\":{\"rules\":{\"version\":\"clean-1\",\"trim\":true}},\"retry\":{\"maxAttempts\":1}}";
    }
    private static String condition(String value) {
        return "{\"type\":\"EVAL\",\"definition\":{\"providerCode\":\"AVIATOR\",\"providerContractVersion\":\"1\",\"dialectVersion\":\"SAFE_V1\",\"source\":\""+value+"\"},\"resultType\":\"BOOLEAN\",\"inputs\":{}}";
    }
}
