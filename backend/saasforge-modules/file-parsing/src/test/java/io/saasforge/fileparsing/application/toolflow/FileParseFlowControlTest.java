package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FlowDelta;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.node;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseFlowControlTest {
    static String eval(String source) {
        return FileParseFlowControlHarness.JSON.valueToTree(Map.of("type","EVAL","definition",Map.of("providerCode","AVIATOR","providerContractVersion","1","dialectVersion","SAFE_V1","source",source),"resultType","BOOLEAN","inputs",Map.of())).toString();
    }
    static String choice(String first,String second) {
        return "{\"type\":\"SWITCH\",\"id\":\"choice\",\"cases\":[{\"code\":\"first\",\"when\":"+eval(first)+",\"body\":"+node("first-tool","inspect","{}")+"},{\"code\":\"second\",\"when\":"+eval(second)+",\"body\":"+node("second-tool","inspect","{}")+"}],\"default\":{\"code\":\"other\",\"body\":"+node("default-tool","inspect","{}")+"}}";
    }
    @Test void switchEvaluatesAllConditionsThenActivatesExactlyOneBranch() {
        try(var f=new FileParseFlowControlHarness(choice("true","false"))) {
            f.settle();assertThat(f.activeTools()).extracting(a -> a.staticNodeId()).containsExactly("first-tool");
            assertThat(f.nativeRuntime.evaluations).hasValue(2);
            f.succeed("first-tool","{\"nativeTextLength\":90}");
            var completed=f.settle();assertThat(completed.status()).isEqualTo(FlowDelta.Status.COMPLETE);
            assertThat(completed.output().json().path("nativeTextLength").asInt()).isEqualTo(90);
            assertThat(f.activations.values()).noneMatch(a -> a.staticNodeId().equals("default-tool") || a.staticNodeId().equals("second-tool"));
            assertThat(f.nativeRuntime.evaluations).hasValue(2);
        }
    }
    @Test void nestedControlCompletionPropagatesTheNewlyAcceptedBackupQualityWithinTheSameTick() {
        String fallback="{\"type\":\"FALLBACK\",\"id\":\"fallback\",\"attempts\":[{\"code\":\"primary\",\"body\":"+node("primary-tool","inspect","{}")+",\"acceptance\":{\"minimumConfidence\":1}},{\"code\":\"backup\",\"body\":"+node("backup-tool","inspect","{}")+"}],\"continueOn\":{\"qualityRejected\":true,\"contentReasons\":[]}}";
        try(var f=new FileParseFlowControlHarness(choice("true","false").replace(node("first-tool","inspect","{}"),fallback))) {
            f.settle();f.succeed("primary-tool",null,"{\"nativeTextLength\":10}",FileParseFlowControlHarness.quality(10,new java.math.BigDecimal("0.5"),false));
            f.settle();var accepted=FileParseFlowControlHarness.quality(90,new java.math.BigDecimal("0.99"),false);
            f.succeed("backup-tool",null,"{\"nativeTextLength\":90}",accepted);
            assertThat(f.settle().status()).isEqualTo(FlowDelta.Status.COMPLETE);
            var selected=f.nodes.values().stream().filter(value->value.node().nodePath().equals("body")).findFirst().orElseThrow();
            assertThat(selected.quality()).isEqualTo(accepted);
            assertThat(f.reducer.verifyAccepted(f.run,f.plan,f.facts()).output().json().path("nativeTextLength").asInt()).isEqualTo(90);
        }
    }
    @Test void defaultIsExplicitAndOverlappingCasesFailBeforeAnyToolStarts() {
        try(var f=new FileParseFlowControlHarness(choice("false","false"))) {
            f.settle();assertThat(f.activeTools()).extracting(a -> a.staticNodeId()).containsExactly("default-tool");
        }
        try(var f=new FileParseFlowControlHarness(choice("true","true"))) {
            var failed=f.settle();assertThat(failed.status()).isEqualTo(FlowDelta.Status.FAILED);
            assertThat(failed.failure().code()).isEqualTo("FLOW_BRANCH_AMBIGUOUS");assertThat(f.activeTools()).isEmpty();
        }
    }
    @Test void sequenceDoesNotActivateItsSuccessorUntilTheRequiredPredecessorSucceeds() {
        try(var f=new FileParseFlowControlHarness(FileParseToolFlowTestRuntime.sequence(node("one","inspect","{}"),node("two","inspect","{}")))) {
            f.settle();assertThat(f.activeTools()).extracting(a -> a.staticNodeId()).containsExactly("one");
            f.succeed("one","{\"nativeTextLength\":1}");f.settle();assertThat(f.activeTools()).extracting(a -> a.staticNodeId()).containsExactly("two");
            f.succeed("two","{\"nativeTextLength\":2}");assertThat(f.settle().output().json().asBoolean()).isTrue();
        }
    }
    @Test void allJoinKeepsBranchNamesAndNeverCompletesOnTheFirstSuccessfulBranch() {
        String body="{\"type\":\"PARALLEL\",\"id\":\"both\",\"join\":\"ALL\",\"branches\":[{\"code\":\"left\",\"body\":"+node("left-tool","inspect","{}")+"},{\"code\":\"right\",\"body\":"+node("right-tool","inspect","{}")+"}]}";
        try(var f=new FileParseFlowControlHarness(body)) {
            f.settle();assertThat(f.activeTools()).hasSize(2);
            f.succeed("right-tool","{\"nativeTextLength\":2}");assertThat(f.settle().status()).isEqualTo(FlowDelta.Status.WAITING);
            f.succeed("left-tool","{\"nativeTextLength\":1}");var result=f.settle();
            assertThat(result.status()).isEqualTo(FlowDelta.Status.COMPLETE);
            assertThat(result.output().json().path("left").path("nativeTextLength").asInt()).isEqualTo(1);
            assertThat(result.output().json().path("right").path("nativeTextLength").asInt()).isEqualTo(2);
        }
    }
    @Test void toolEvalBindingUsesTheAcceptedLexicalPredecessorAndIsNotRepeatedWhileWaiting() {
        try(var f=new FileParseFlowControlHarness(FileParseToolFlowTestRuntime.sequence(node("inspect","inspect","{}"),node("decide","decide","{\"accepted\":"+FileParseToolFlowTestRuntime.EVAL+"}")))) {
            f.settle();f.succeed("inspect","{\"nativeTextLength\":100}");f.settle();
            assertThat(f.activeTools()).extracting(a -> a.staticNodeId()).containsExactly("decide");
            assertThat(f.nativeRuntime.evaluations).hasValue(1);f.settle();assertThat(f.nativeRuntime.evaluations).hasValue(1);
        }
    }
    @Test void parallelKeepsEveryFailureCategoryAndCancelsUnstartedSiblings() {
        String body="{\"type\":\"PARALLEL\",\"id\":\"both\",\"join\":\"ALL\",\"branches\":[{\"code\":\"left\",\"body\":"+node("left-tool","inspect","{}")+"},{\"code\":\"right\",\"body\":"+node("right-tool","inspect","{}")+"}]}";
        try(var f=new FileParseFlowControlHarness(body)) {
            f.settle();f.fail("left-tool",new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.Failure(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.HARD,"SOURCE_INVALID",java.util.Set.of(),java.util.List.of()));
            f.fail("right-tool",new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.Failure(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.CONTENT,"FIELD_MISSING",java.util.Set.of(io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.FIELD_MISSING),java.util.List.of(99L)));
            var failed=f.settle();assertThat(failed.failure().kind()).isEqualTo(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.HARD);
            assertThat(failed.failureSummary().contentReasons()).contains(io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.FIELD_MISSING);
        }
        try(var f=new FileParseFlowControlHarness(body)) {
            f.settle();f.fail("left-tool",new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.Failure(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.HARD,"SOURCE_INVALID",java.util.Set.of(),java.util.List.of()));
            assertThat(f.settle().status()).isEqualTo(FlowDelta.Status.FAILED);assertThat(f.activeTools()).isEmpty();
        }
    }

    @Test void blockingNativeObservationsCannotBeHiddenByASequenceYield() {
        try(var f=new FileParseFlowControlHarness(FileParseToolFlowTestRuntime.sequence(node("source","inspect","{}")))) {
            f.settle();f.succeed("source",null,"{\"nativeTextLength\":90}",FileParseFlowControlHarness.quality(90,null,true));
            assertThat(f.settle().status()).isEqualTo(FlowDelta.Status.FAILED);
            assertThat(f.nodes.values()).anyMatch(n -> n.node().kind()==io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Kind.TOOL && n.node().state()==io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState.SUCCEEDED);
        }
    }

    @Test void aBlockingObservationWaitsForAlreadyStartedBranchesBeforeFinalFailure() {
        String body="{\"type\":\"PARALLEL\",\"id\":\"both\",\"join\":\"ALL\",\"branches\":[{\"code\":\"left\",\"body\":"+node("left-tool","inspect","{}")+"},{\"code\":\"right\",\"body\":"+node("right-tool","inspect","{}")+"}]}";
        try(var f=new FileParseFlowControlHarness(body)) {
            f.settle();f.start("right-tool");f.succeed("left-tool",null,"{\"nativeTextLength\":1}",FileParseFlowControlHarness.quality(1,null,true));
            assertThat(f.settle().status()).isEqualTo(FlowDelta.Status.WAITING);
            f.succeed("right-tool","{\"nativeTextLength\":2}");assertThat(f.settle().status()).isEqualTo(FlowDelta.Status.FAILED);
        }
    }

}
