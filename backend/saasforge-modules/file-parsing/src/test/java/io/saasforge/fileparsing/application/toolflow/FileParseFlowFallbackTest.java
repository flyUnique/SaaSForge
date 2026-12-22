package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDelta;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.node;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseFlowFallbackTest {
    static String fallback(String acceptance) { return "{\"type\":\"FALLBACK\",\"id\":\"recognize\",\"continueOn\":{\"qualityRejected\":true,\"contentReasons\":[\"FIELD_MISSING\"]},\"attempts\":[{\"code\":\"native\",\"body\":"+node("native-tool","inspect","{}")+",\"acceptance\":"+acceptance+"},{\"code\":\"ocr\",\"body\":"+node("ocr-tool","inspect","{}")+"},{\"code\":\"ai\",\"body\":"+node("ai-tool","inspect","{}")+"}]}"; }
    @Test void qualityRejectionKeepsNativeSuccessAndFreezesTheWholeFailurePrefixBeforeFallback() {
        try(var f=new FileParseFlowControlHarness(fallback("{\"minimumTextLength\":80}"))) {
            f.settle();f.succeed("native-tool",null,"{\"nativeTextLength\":12}",FileParseFlowControlHarness.quality(12,null,false));f.settle();
            assertThat(f.activeTools()).extracting(a -> a.staticNodeId()).containsExactly("ocr-tool");
            assertThat(f.committedDecisions).anyMatch(d -> d.type()==FileParseFlowRuntimeRecords.DecisionType.QUALITY_REJECTED);
            f.succeed("ocr-tool","{\"nativeTextLength\":95}");var result=f.settle();
            assertThat(result.status()).isEqualTo(FlowDelta.Status.COMPLETE);assertThat(result.output().json().path("nativeTextLength").asInt()).isEqualTo(95);
            assertThat(f.activations.values()).noneMatch(a -> a.staticNodeId().equals("ai-tool"));
            assertThat(f.nodes.values()).filteredOn(n -> n.output()!=null && n.output().json().path("nativeTextLength").asInt()==12).allMatch(n -> n.node().state()==io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState.SUCCEEDED);
        }
    }
    @Test void supportedTerminalContentFailureMayAdvanceButTemporaryHardAndUnknownNeverDo() {
        try(var f=new FileParseFlowControlHarness(fallback("{}"))) {
            f.settle();f.fail("native-tool",new FileParseToolResult.Failure(FileParseToolResult.FailureKind.CONTENT,"FIELD_REQUIRED",Set.of(FileParseContentFailureReason.FIELD_MISSING),List.of(99L)));f.settle();
            assertThat(f.activeTools()).extracting(a -> a.staticNodeId()).containsExactly("ocr-tool");
        }
        for(var kind:List.of(FileParseToolResult.FailureKind.TEMPORARY,FileParseToolResult.FailureKind.HARD,FileParseToolResult.FailureKind.UNKNOWN)) {
            try(var f=new FileParseFlowControlHarness(fallback("{}"))) {
                f.settle();f.fail("native-tool",new FileParseToolResult.Failure(kind,"NATIVE_FAILURE",Set.of(),List.of()));
                assertThat(f.settle().status()).isEqualTo(kind==FileParseToolResult.FailureKind.UNKNOWN?FlowDelta.Status.BLOCKED_UNKNOWN:FlowDelta.Status.FAILED);
                assertThat(f.activations.values()).noneMatch(a -> a.staticNodeId().equals("ocr-tool"));
            }
        }
    }
    @Test void absentConfidenceCannotBecomeAHighScoreAndHardBlockingCannotBecomeQualityInsufficiency() {
        try(var f=new FileParseFlowControlHarness(fallback("{\"minimumConfidence\":0.8}"))) {
            f.settle();f.succeed("native-tool",null,"{\"nativeTextLength\":90}",FileParseFlowControlHarness.quality(90,null,false));f.settle();
            assertThat(f.activeTools()).extracting(a -> a.staticNodeId()).containsExactly("ocr-tool");
        }
        try(var f=new FileParseFlowControlHarness(fallback("{\"minimumTextLength\":80}"))) {
            f.settle();f.succeed("native-tool",null,"{\"nativeTextLength\":90}",FileParseFlowControlHarness.quality(90,null,true));
            assertThat(f.settle().status()).isEqualTo(FlowDelta.Status.FAILED);
            assertThat(f.activations.values()).noneMatch(a -> a.staticNodeId().equals("ocr-tool"));
        }
    }
    @Test void outerFallbackMustAllowEveryCategoryInTheInnerFailurePrefix() {
        for(boolean allowQuality:List.of(false,true)) {
            var inner=(tools.jackson.databind.node.ObjectNode)FileParseFlowControlHarness.JSON.readTree(fallback("{\"minimumTextLength\":80}"));
            inner.put("id","inner");((tools.jackson.databind.node.ArrayNode)inner.path("attempts")).remove(2);
            String outer="{\"type\":\"FALLBACK\",\"id\":\"outer\",\"continueOn\":{\"qualityRejected\":"+allowQuality+",\"contentReasons\":[\"FIELD_MISSING\"]},\"attempts\":[{\"code\":\"first\",\"body\":"+inner+"},{\"code\":\"next\",\"body\":"+node("outer-tool","inspect","{}")+"}]}";
            try(var f=new FileParseFlowControlHarness(outer)) {
                f.settle();f.succeed("native-tool",null,"{\"nativeTextLength\":12}",FileParseFlowControlHarness.quality(12,null,false));f.settle();
                f.fail("ocr-tool",new FileParseToolResult.Failure(FileParseToolResult.FailureKind.CONTENT,"FIELD_MISSING",Set.of(FileParseContentFailureReason.FIELD_MISSING),List.of(99L)));
                var delta=f.settle();
                if(allowQuality)assertThat(f.activeTools()).extracting(a -> a.staticNodeId()).containsExactly("outer-tool");
                else {assertThat(delta.status()).isEqualTo(FlowDelta.Status.FAILED);assertThat(f.activations.values()).noneMatch(a -> a.staticNodeId().equals("outer-tool"));}
            }
        }
    }

    @Test void selectedBranchConfidenceRetainsItsNativeObservationAcrossControlNodes() {
        String outer="{\"type\":\"FALLBACK\",\"id\":\"outer\",\"continueOn\":{\"qualityRejected\":true,\"contentReasons\":[]},\"attempts\":[{\"code\":\"first\",\"body\":"+FileParseFlowControlTest.choice("true","false")+",\"acceptance\":{\"minimumConfidence\":0.8}},{\"code\":\"next\",\"body\":"+node("backup","inspect","{}")+"}]}";
        try(var f=new FileParseFlowControlHarness(outer)) {
            f.settle();f.succeed("first-tool",null,"{\"nativeTextLength\":90}",FileParseFlowControlHarness.quality(90,new java.math.BigDecimal("0.95"),false));
            assertThat(f.settle().status()).isEqualTo(FlowDelta.Status.COMPLETE);
            assertThat(f.activations.values()).noneMatch(a -> a.staticNodeId().equals("backup"));
        }
    }

}
