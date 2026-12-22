package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FlowDelta;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;
import java.util.Set;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.node;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseFlowManifestTest {
    static final String ITEM="{\"type\":\"object\",\"properties\":{\"label\":{\"type\":\"string\"}},\"required\":[\"label\"],\"additionalProperties\":false}";
    static String schema(boolean collect) { return "{\"type\":\"object\",\"x-flow-collect-outcomes\":"+collect+",\"properties\":{\"pages\":{\"type\":\"array\",\"maxItems\":3,\"x-flow-port\":\"PAGE_MANIFEST\",\"items\":"+ITEM+"}},\"required\":[\"pages\"],\"additionalProperties\":false}"; }
    static String body(String policy) { return "{\"type\":\"FOREACH\",\"id\":\"pages\",\"items\":{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/pages\"},\"parallelism\":2,\"failurePolicy\":\""+policy+"\",\"body\":"+node("page-tool","inspect","{}")+"}"; }
    @Test void foreachNeverUsesCompletionOrderOrCollidesAcrossFilesWithTheSamePageNumber() {
        try(var f=new FileParseFlowControlHarness(body("REQUIRE_ALL"),schema(false),"{\"pages\":[{\"label\":\"a\"},{\"label\":\"b\"},{\"label\":\"c\"}]}")) {
            f.manifest("pages",List.of("file-a/1","file-b/1","file-c/1"),List.of("{\"label\":\"a\"}","{\"label\":\"b\"}","{\"label\":\"c\"}"));f.settle();
            assertThat(f.activeTools()).hasSize(2);
            f.succeed("page-tool","file-b/1","{\"nativeTextLength\":2}",null);f.settle();assertThat(f.activeTools()).hasSize(2);
            f.succeed("page-tool","file-a/1","{\"nativeTextLength\":1}",null);f.settle();
            f.succeed("page-tool","file-c/1","{\"nativeTextLength\":3}",null);var result=f.settle();
            assertThat(result.status()).isEqualTo(FlowDelta.Status.COMPLETE);
            assertThat(result.output().json().path("items")).extracting(v -> v.path("itemKey").asString()).containsExactly("file-a/1","file-b/1","file-c/1");
            assertThat(result.output().json().path("items")).extracting(v -> v.path("value").path("nativeTextLength").asInt()).containsExactly(1,2,3);
        }
    }
    @Test void missingManifestEntryIsAHardFailureInsteadOfAQuietlyDroppedPage() {
        try(var f=new FileParseFlowControlHarness(body("REQUIRE_ALL"),schema(false),"{\"pages\":[{\"label\":\"a\"},{\"label\":\"b\"}]}")) {
            f.manifest("pages",List.of("file-a/1"),List.of("{\"label\":\"a\"}"));
            var failed=f.settle();assertThat(failed.status()).isEqualTo(FlowDelta.Status.FAILED);
            assertThat(failed.failure().kind()).isEqualTo(FileParseToolResult.FailureKind.HARD);assertThat(f.activeTools()).isEmpty();
        }
    }
    @Test void emptyManifestRequiresAnExplicitStageContractDecision() {
        try(var f=new FileParseFlowControlHarness(body("REQUIRE_ALL"),schema(false),"{\"pages\":[]}")) {
            f.manifest("pages",List.of(),List.of());assertThat(f.settle().status()).isEqualTo(FlowDelta.Status.FAILED);
        }
        try(var f=new FileParseFlowControlHarness(body("REQUIRE_ALL"),schema(false),"{\"pages\":[]}")) {
            f.emptyAllowed=true;f.manifest("pages",List.of(),List.of());assertThat(f.settle().output().json().path("items")).isEmpty();
        }
    }
    @Test void collectOutcomesCannotCatchHardErrorsOrUnknownEffects() {
        for(var kind:List.of(FileParseToolResult.FailureKind.HARD,FileParseToolResult.FailureKind.UNKNOWN)) {
            try(var f=new FileParseFlowControlHarness(body("COLLECT_OUTCOMES"),schema(true),"{\"pages\":[{\"label\":\"a\"}]}")) {
                f.collectAllowed=true;f.manifest("pages",List.of("file-a/1"),List.of("{\"label\":\"a\"}"));f.settle();
                f.fail("page-tool",new FileParseToolResult.Failure(kind,"SYNTHETIC_NATIVE_FAILURE",Set.of(),List.of()));
                assertThat(f.settle().status()).isEqualTo(kind==FileParseToolResult.FailureKind.UNKNOWN?FlowDelta.Status.BLOCKED_UNKNOWN:FlowDelta.Status.FAILED);
            }
        }
    }
    @Test void collectedContentFailuresRetainEveryManifestItemAndTheRealAttemptReference() {
        try(var f=new FileParseFlowControlHarness(body("COLLECT_OUTCOMES"),schema(true),"{\"pages\":[{\"label\":\"a\"},{\"label\":\"b\"}]}")) {
            f.collectAllowed=true;f.manifest("pages",List.of("file-a/1","file-b/1"),List.of("{\"label\":\"a\"}","{\"label\":\"b\"}"));f.settle();
            f.fail("page-tool",new FileParseToolResult.Failure(FileParseToolResult.FailureKind.CONTENT,"FIELD_MISSING",Set.of(io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.FIELD_MISSING),List.of(99L)));
            f.succeed("page-tool","file-b/1","{\"nativeTextLength\":2}",null);
            var result=f.settle();assertThat(result.status()).isEqualTo(FlowDelta.Status.COMPLETE);
            var items=result.output().json().path("items");assertThat(items).hasSize(2);
            assertThat(items.get(0).path("outcome").asString()).isEqualTo("KNOWN_FAILED");
            var failed = f.nodes.values().stream().filter(v -> "file-a/1".equals(v.node().itemKey())).filter(v -> v.failure() != null).findFirst().orElseThrow();
            assertThat(items.get(0).path("errorRef").asString()).isEqualTo("attempt/" + failed.terminalAttemptId());
            assertThat(items.get(1).path("outcome").asString()).isEqualTo("SUCCEEDED");
        }
    }
    @Test void anEarlierCollectableContentFailureNeverHidesAnotherPagesHardFailure() {
        try(var f=new FileParseFlowControlHarness(body("COLLECT_OUTCOMES"),schema(true),"{\"pages\":[{\"label\":\"a\"},{\"label\":\"b\"}]}")) {
            f.collectAllowed=true;f.manifest("pages",List.of("file-a/1","file-b/1"),List.of("{\"label\":\"a\"}","{\"label\":\"b\"}"));f.settle();
            f.fail("page-tool",new FileParseToolResult.Failure(FileParseToolResult.FailureKind.CONTENT,"FIELD_MISSING",Set.of(io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.FIELD_MISSING),List.of(99L)));
            f.fail("page-tool",new FileParseToolResult.Failure(FileParseToolResult.FailureKind.HARD,"SOURCE_INVALID",Set.of(),List.of()));
            var result=f.settle();assertThat(result.status()).isEqualTo(FlowDelta.Status.FAILED);assertThat(result.failure().kind()).isEqualTo(FileParseToolResult.FailureKind.HARD);
        }
    }

    static String composite(String kind) {
        String tool = node("page-tool", "inspect", "{}");
        return switch (kind) {
            case "SEQUENCE" -> "{\"type\":\"SEQUENCE\",\"id\":\"composite\",\"steps\":[" + tool + "],\"yield\":{\"type\":\"REFERENCE\",\"from\":\"NODE_OUTPUT\",\"node\":\"page-tool\",\"pointer\":\"\"}}";
            case "SWITCH" -> "{\"type\":\"SWITCH\",\"id\":\"composite\",\"cases\":[{\"code\":\"selected\",\"when\":{\"type\":\"EVAL\",\"definition\":{\"providerCode\":\"AVIATOR\",\"providerContractVersion\":\"1\",\"dialectVersion\":\"SAFE_V1\",\"source\":\"true\"},\"resultType\":\"BOOLEAN\",\"inputs\":{}},\"body\":" + tool + "}],\"default\":{\"code\":\"other\",\"body\":" + node("unused", "inspect", "{}") + "}}";
            case "PARALLEL" -> "{\"type\":\"PARALLEL\",\"id\":\"composite\",\"join\":\"ALL\",\"branches\":[{\"code\":\"left\",\"body\":" + tool + "},{\"code\":\"right\",\"body\":" + node("second-tool", "inspect", "{}") + "}]}";
            case "FALLBACK" -> "{\"type\":\"FALLBACK\",\"id\":\"composite\",\"attempts\":[{\"code\":\"primary\",\"body\":" + tool + "},{\"code\":\"backup\",\"body\":" + node("backup", "inspect", "{}") + "}],\"continueOn\":{\"qualityRejected\":true,\"contentReasons\":[]}}";
            default -> throw new IllegalArgumentException(kind);
        };
    }
    @ParameterizedTest
    @ValueSource(strings = {"SEQUENCE", "SWITCH", "PARALLEL", "FALLBACK"})
    void collectedCompositeFailuresReferenceTheirEntirePersistedSubtree(String kind) {
        String flow = body("COLLECT_OUTCOMES").replace(node("page-tool", "inspect", "{}"), composite(kind));
        try (var f = new FileParseFlowControlHarness(flow, schema(true), "{\"pages\":[{\"label\":\"a\"},{\"label\":\"b\"}]}")) {
            f.collectAllowed = true;
            f.manifest("pages", List.of("file-a/1", "file-b/1"), List.of("{\"label\":\"a\"}", "{\"label\":\"b\"}"));
            f.settle();
            for (var tool : List.copyOf(f.activeTools())) {
                if (tool.itemKey().equals("file-a/1")) f.fail(tool.staticNodeId(), tool.itemKey(), new FileParseToolResult.Failure(
                        FileParseToolResult.FailureKind.CONTENT, "FIELD_MISSING", Set.of(io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.FIELD_MISSING), List.of(99L)));
                else f.succeed(tool.staticNodeId(), tool.itemKey(), "{\"nativeTextLength\":2}", null);
            }
            var result = f.settle();
            assertThat(result.status()).isEqualTo(FlowDelta.Status.COMPLETE);
            var control = f.activations.values().stream().filter(v -> v.staticNodeId().equals("composite") && v.itemKey().equals("file-a/1")).findFirst().orElseThrow();
            var saved = f.nodes.get(control.instanceKey());
            assertThat(saved.terminalAttemptId()).isNull();
            assertThat(saved.node().state()).isEqualTo(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState.FAILED);
            assertThat(f.decisions).containsKey(control.instanceKey() + "/JOIN/failure");
            assertThat(result.output().json().at("/items/0/errorRef").asString()).isEqualTo("node/" + saved.node().id());
            assertThat(result.output().json().at("/items/1/outcome").asString()).isEqualTo("SUCCEEDED");
            if (kind.equals("PARALLEL")) assertThat(f.nodes.values()).filteredOn(v -> saved.node().id().equals(v.node().parentNodeId()) && v.failure() != null).hasSize(2);
            assertThat(new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer().verifyAccepted(f.run, f.plan, f.facts()).output()).isEqualTo(result.output());
        }
    }

}
