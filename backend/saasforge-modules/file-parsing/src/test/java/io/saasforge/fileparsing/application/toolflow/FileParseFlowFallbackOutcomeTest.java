package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.adapter.toolflow.extract.CollectPagesTool;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionToolSchemas;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionTools;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowToolPreparation;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDelta;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseExtractionToolPort;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import io.saasforge.expression.model.ExpressionScopeKey;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import static io.saasforge.fileparsing.application.toolflow.FileParseFlowControlHarness.JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Exact design fixture, real catalog/binding/compiler/evaluator/reducer/collector, controlled accepted native facts. */
class FileParseFlowFallbackOutcomeTest {
    @Test void completeDesignExampleSelectsNativeOcrAndQualityBackupWithReversePageCompletion() throws Exception {
        try(var state=new Example(definition(),List.of(120,0,0))) {
            state.flow.settle();assertThat(state.flow.activeTools()).hasSize(3);
            FlowDelta delta=null;
            for(int step=0;step<100;step++) {
                delta=state.flow.settle();if(delta.status()==FlowDelta.Status.COMPLETE)break;
                var active=state.flow.activeTools().stream().max(Comparator.comparingInt(value -> value.itemOrder()==null?-1:value.itemOrder())).orElseThrow();state.execute(active);
            }
            assertThat(delta.status()).isEqualTo(FlowDelta.Status.COMPLETE);
            assertThat(delta.output().json().at("/extractedCandidate/pages/0/via").asText()).isEqualTo("document.native-extract");
            assertThat(delta.output().json().at("/extractedCandidate/pages/1/via").asText()).isEqualTo("document.ocr-extract");
            assertThat(delta.output().json().at("/extractedCandidate/pages/2/via").asText()).isEqualTo("document.ai-extract");
            assertThat(delta.output().json().path("sourceArtifactIds")).isEqualTo(JSON.valueToTree(List.of("100","101","102")));
            assertThat(state.calls).contains("document.native-extract#page-0","document.ocr-extract#page-1","document.ocr-extract#page-2","document.ai-extract#page-2");
            assertThat(state.calls).doesNotContain("document.ocr-extract#page-0","document.ai-extract#page-1");
            assertThat(state.flow.nativeRuntime.evaluations).hasValue(3);
            assertThat(state.flow.committedDecisions).anyMatch(value -> value.type()==FileParseFlowRuntimeRecords.DecisionType.QUALITY_REJECTED);
        }
    }
    @Test void unknownPrimaryNeverStartsAiOrCollection() throws Exception {
        try(var state=new Example(definition(),List.of(0))) {
            state.flow.settle();state.execute(state.flow.activeTools().getFirst());state.flow.settle();
            state.flow.fail("ocr",new FileParseToolResult.Failure(FileParseToolResult.FailureKind.UNKNOWN,"NATIVE_UNCONFIRMED",Set.of(),List.of()));
            assertThat(state.flow.settle().status()).isEqualTo(FlowDelta.Status.BLOCKED_UNKNOWN);
            assertThat(state.flow.activations.values()).noneMatch(value -> Set.of("ai","collect").contains(value.staticNodeId()));
        }
    }
    @Test void laterStartedPagesHardFailureCannotBeHiddenByTheFirstPagesContentFailure() throws Exception {
        var definition=definition();var fallback=(ObjectNode)definition.at("/body/steps/0/body");((ObjectNode)fallback.path("continueOn")).set("contentReasons",JSON.createArrayNode());
        var ocr=(ObjectNode)fallback.at("/attempts/0/body/steps/1/default/body");((ObjectNode)ocr.path("tool")).put("code","document.layout-extract");((ObjectNode)ocr.path("parameters")).set("layoutRules",JSON.readTree("{\"version\":\"v2\"}"));
        try(var state=new Example(definition,List.of(0,0))) {
            state.flow.settle();for(var activation:List.copyOf(state.flow.activeTools()))state.execute(activation);state.flow.settle();
            state.flow.start("ocr","page-0");state.flow.start("ocr","page-1");
            state.flow.fail("ocr","page-0",new FileParseToolResult.Failure(FileParseToolResult.FailureKind.CONTENT,"FIELD_REQUIRED",Set.of(FileParseContentFailureReason.FIELD_MISSING),List.of(900L)));
            assertThat(state.flow.settle().status()).isEqualTo(FlowDelta.Status.WAITING);
            state.flow.fail("ocr","page-1",new FileParseToolResult.Failure(FileParseToolResult.FailureKind.HARD,"SOURCE_MISMATCH",Set.of(),List.of()));
            var delta=state.flow.settle();assertThat(delta.status()).isEqualTo(FlowDelta.Status.FAILED);assertThat(delta.failure().kind()).isEqualTo(FileParseToolResult.FailureKind.HARD);
            assertThat(state.flow.activations.values()).noneMatch(value -> value.staticNodeId().equals("ai"));
        }
    }
    @Test void anEvalErrorCannotBecomeFalseOrAdvanceToTheBackup() throws Exception {
        try(var state=new Example(definition(),List.of(0))) {
            state.flow.settle();state.execute(state.flow.activeTools().getFirst());
            state.flow.nativeRuntime.evaluateExecutor.close();
            assertThatThrownBy(state.flow::settle).isInstanceOf(RuntimeException.class);
            assertThat(state.flow.activations.values()).noneMatch(value -> Set.of("ocr","ai","collect").contains(value.staticNodeId()));
        }
    }
    private static ObjectNode definition() throws Exception {
        try(var input=FileParseFlowFallbackOutcomeTest.class.getResourceAsStream("/toolflow/approved-extract-flow.json")) {return (ObjectNode)JSON.readTree(java.util.Objects.requireNonNull(input));}
    }
    private static final class Example implements AutoCloseable {
        final FileParseToolFlowTestRuntime engine=new FileParseToolFlowTestRuntime();
        final FileParseToolRegistry tools=new FileParseToolRegistry(FileParseExtractionTools.defaults());
        final FileParseFlowControlHarness flow;
        final List<String> calls=new ArrayList<>();
        Example(JsonNode definition,List<Integer> lengths) {
            var rows=JSON.createArrayNode();var keys=new ArrayList<String>();var values=new ArrayList<String>();
            for(int index=0;index<lengths.size();index++) {
                var page=JSON.valueToTree(Map.of("itemKey","page-"+index,"order",index,"pageIndex",index,"nativeTextLength",lengths.get(index),
                        "source",Map.of("artifactId",String.valueOf(100+index),"checksumSha256","a".repeat(64)),"target",Map.of("groupId","999","profileVersionId","50","rootCode","root")));
                if(lengths.get(index)>0)((ObjectNode)page).putObject("nativeText").put("artifactId",String.valueOf(500+index)).put("checksumSha256","a".repeat(64));
                var row=JSON.createObjectNode();row.set("page",page);rows.add(row);keys.add("page-"+index);values.add(row.toString());
            }
            var input=JSON.createObjectNode();input.set("pages",rows);
            var item=FileParseToolSchemas.object(Map.of("page",FileParseExtractionToolSchemas.page()),Set.of("page"));
            var schema=FileParseToolSchemas.object(Map.of("pages",FileParseToolSchemas.array(item,8,"PAGE_MANIFEST")),Set.of("pages"));
            var plan=new FileParseFlowCompiler(tools,engine.expressions).compile(new FileParseFlowCompileRequest(FileParseFlowDefinition.parse(definition.toString()),
                    io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,new FileParseFlowPortSchema(schema),ExpressionScopeKey.app(21L),"profile-fixture",1L,FileParseFlowLimits.defaults(),FileParseFlowCompileRequest.Mode.PUBLISH));
            flow=new FileParseFlowControlHarness(plan,input.toString());flow.manifest("pages",keys,values);
        }
        void execute(FlowDelta.Activation activation) {
            var node=flow.nodes.get(activation.instanceKey()).node();var work=new FileParseFlowToolPreparation().resolve(flow.run,flow.plan,flow.facts(),node);
            var tool=tools.require(work.definition().tool().code(),work.definition().tool().version());var input=work.input();
            calls.add(tool.descriptor().code()+"#"+activation.itemKey());FileParseToolResult result;
            FileParseFlowRuntimeRecords.QualityEvidence quality=null;
            if(tool.descriptor().code().equals("candidate.collect-pages")) {
                CollectPagesTool.requireCompleteManifest(flow.manifests.values().iterator().next(),JSON.valueToTree(input.values().get("pages")));
                result=tool.execute(input,new FileParseToolExecutionContext.Pure());
            } else if(tool.descriptor().code().equals("document.inspect-page"))result=tool.execute(input,new FileParseToolExecutionContext.Pure());
            else {
                JsonNode page=JSON.valueToTree(input.values().get("page"));int order=page.path("order").asInt();
                int length=tool.descriptor().code().equals("document.native-extract")?page.path("nativeTextLength").asInt():tool.descriptor().code().equals("document.ocr-extract") && order==2?12:120;
                var output=JSON.createObjectNode();output.set("page",page);output.putObject("candidate").put("text","x".repeat(length)).put("via",tool.descriptor().code());
                if(tool.descriptor().code().equals("document.native-extract"))output.set("raw",page.path("nativeText"));
                else output.putObject("raw").put("artifactId",String.valueOf(2000+order)).put("checksumSha256","a".repeat(64));
                output.putObject("extracted").put("artifactId",String.valueOf(3000+order)).put("checksumSha256","a".repeat(64));
                output.put("projectionDigest","a".repeat(64));output.putArray("fieldEvidence");
                FileParseExtractionToolPort fixture=received -> FileParseToolResult.success(output);
                result=tool.execute(input,new FileParseToolExecutionContext.Native(Map.of(FileParseExtractionToolPort.class,fixture),() -> {}));
                quality=FileParseFlowControlHarness.quality(length,null,false);
            }
            new FileParseFlowPortSchema(tool.descriptor().outputSchema()).validateValue(result.value());
            flow.succeed(activation.staticNodeId(),activation.itemKey(),result.value().toString(),quality);
        }
        @Override public void close() {flow.close();engine.close();}
    }
}
