package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAtomicPageProjection;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionTools;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoProfileDefinitionFactory;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowToolPreparation;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDelta;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.toolflow.FileParseExtractionToolPort;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

/** Real compiler, evaluator, registered Tools and native content projector; controlled accepted storage facts. */
public class FileParseDemoFlowExecutionTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String LONG = "A real native document with enough readable content to exercise the primary acceptance rule. Its original text must survive every flow step.";

    @Test
    void realTextAndShortTextShareOneExtractionEachAndKeepManifestOrder() {
        try (var result = execute(List.of(LONG, "Short note."), null)) {
            assertThat(result.finalDelta.status()).isEqualTo(FlowDelta.Status.COMPLETE);
            assertThat(result.nativeCalls).isEqualTo(2);
            var candidate = result.finalDelta.output().json().path("extractedCandidate");
            assertThat(candidate.path("pages").get(0).path("text").asString()).isEqualTo(LONG);
            assertThat(candidate.path("pages").get(1).path("text").asString()).isEqualTo("Short note.");
            assertThat(result.harness.committedDecisions).anyMatch(value -> "readable-short-text".equals(value.selectedCode()));
            assertThat(result.maxActive).isEqualTo(2);
            assertThat(result.harness.reducer.verifyAccepted(result.harness.run, result.harness.plan, result.harness.facts()).output())
                    .isEqualTo(result.finalDelta.output());
        }
    }

    @Test
    void actualReferenceArchiveFlowsIntoTheIndependentGoldenWithoutCopyingRunResults() throws Exception {
        var reference = new io.saasforge.fileparsing.application.debug.FileParseDebugDemoReference();
        var texts = new ArrayList<String>();
        try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(reference.sampleBytes()), StandardCharsets.UTF_8)) {
            while (zip.getNextEntry() != null) texts.add(new String(zip.readAllBytes(), StandardCharsets.UTF_8));
        }
        try (var result = execute(texts, null)) {
            assertThat(result.finalDelta.status()).isEqualTo(FlowDelta.Status.COMPLETE);
            var actual = result.finalDelta.output().json().path("extractedCandidate");
            var view = reference.view();
            var comparator = new io.saasforge.fileparsing.core.debug.FileParseGoldenComparator();
            assertThat(comparator.compare(view.expected(), actual, view.assertions(), null,
                    new io.saasforge.fileparsing.core.debug.FileParseGoldenComparator.Counts(texts.size(), 1)).status())
                    .isEqualTo(io.saasforge.fileparsing.core.debug.FileParseGoldenComparator.Status.PASS);
            assertThat(result.nativeCalls).isEqualTo(2);
        }
    }

    @Test
    void singlePageUsesItsActualPageShapeAndTheProfileRejectsWhitespaceOnlyText() {
        var profile = new FileParseDebugDemoProfileDefinitionFactory().definition(21L);
        var schema = com.networknt.schema.SchemaRegistry.withDialect(com.networknt.schema.dialect.Draft202012.getInstance())
                .getSchema(profile.outputSchema());
        try (var result = execute(List.of(LONG), null)) {
            assertThat(result.finalDelta.status()).isEqualTo(FlowDelta.Status.COMPLETE);
            var candidate = result.finalDelta.output().json().path("extractedCandidate");
            assertThat(candidate.path("text").asString()).isEqualTo(LONG);
            assertThat(schema.validate(candidate)).isEmpty();
            var blank = (tools.jackson.databind.node.ObjectNode) candidate.deepCopy();
            blank.put("text", "   ");
            assertThat(schema.validate(blank)).isNotEmpty();
        }
    }

    @Test
    void emptyNativeContentCannotBecomeAnAcceptedCandidate() {
        try (var result = execute(List.of(""), null)) {
            assertThat(result.finalDelta.status()).isEqualTo(FlowDelta.Status.FAILED);
            assertThat(result.harness.committedDecisions).noneMatch(value -> "readable-short-text".equals(value.selectedCode()));
        }
    }

    @Test
    void hardAndUnknownFailuresNeverActivateQualityBackup() {
        for (var kind : List.of(FileParseToolResult.FailureKind.HARD, FileParseToolResult.FailureKind.UNKNOWN)) {
            try (var result = execute(List.of("Short note."), kind)) {
                assertThat(result.finalDelta.status()).isNotEqualTo(FlowDelta.Status.COMPLETE);
                assertThat(result.harness.committedDecisions).noneMatch(value -> "readable-short-text".equals(value.selectedCode()));
                assertThat(result.nativeCalls).isEqualTo(0);
            }
        }
    }

    public static void assertPreparedReference(JsonNode prepared, List<String> texts) {
        try (var result = execute(texts, null, prepared)) {
            assertThat(result.finalDelta.status()).isEqualTo(FlowDelta.Status.COMPLETE);
            var reference = new io.saasforge.fileparsing.application.debug.FileParseDebugDemoReference().view();
            assertThat(new io.saasforge.fileparsing.core.debug.FileParseGoldenComparator().compare(reference.expected(),
                    result.finalDelta.output().json().path("extractedCandidate"), reference.assertions(), null,
                    new io.saasforge.fileparsing.core.debug.FileParseGoldenComparator.Counts(2, 1)).status())
                    .isEqualTo(io.saasforge.fileparsing.core.debug.FileParseGoldenComparator.Status.PASS);
            assertThat(result.nativeCalls).isEqualTo(2);
        }
    }

    private static Result execute(List<String> texts, FileParseToolResult.FailureKind failure) {
        return execute(texts, failure, null);
    }

    private static Result execute(List<String> texts, FileParseToolResult.FailureKind failure, JsonNode preparedInput) {
        var runtime = new FileParseToolFlowTestRuntime();
        var tools = new FileParseToolRegistry(FileParseExtractionTools.defaults());
        var profile = new FileParseDebugDemoProfileDefinitionFactory().definition(21L);
        var stage = profile.stages().stream().filter(value -> value.stageCode() == FileParseStageCode.EXTRACT).findFirst().orElseThrow();
        var graph = FileParseFlowDefinition.parse(JSON.valueToTree(stage.safeParameters().get("flow")));
        var compiled = new FileParseFlowCompiler(tools, runtime.expressions).compile(new FileParseFlowCompileRequest(graph, FileParseStageCode.EXTRACT,
                new FileParseFlowStageSchemas().require(FileParseStageCode.EXTRACT).input(), ExpressionScopeKey.app(21L), profile.profileCode(), 4L,
                FileParseFlowLimits.defaults(), FileParseFlowCompileRequest.Mode.VALIDATE));
        var pages = new ArrayList<JsonNode>();
        var target = Map.of("groupId", "150", "profileVersionId", "500", "rootCode", "root");
        for (int index = 0; index < texts.size(); index++) {
            var source = Map.of("artifactId", Long.toString(100L + index), "checksumSha256", Sha256Digests.bytes(texts.get(index).getBytes(StandardCharsets.UTF_8)));
            pages.add(JSON.valueToTree(Map.of("itemKey", "page-" + index, "order", index, "pageIndex", index, "source", source, "target", target,
                    "nativeText", source, "nativeTextLength", texts.get(index).length())));
        }
        if (preparedInput != null) {
            pages.clear(); preparedInput.path("pages").forEach(pages::add);
        }
        var f = new FileParseFlowControlHarness(compiled, (preparedInput == null
                ? JSON.valueToTree(Map.of("pages", pages, "target", target)) : preparedInput).toString());
        var result = new Result(runtime, f);
        var digest = CanonicalJson.sha256Hex(JSON.valueToTree(pages));
        f.suppliedManifests.put("pages", java.util.stream.IntStream.range(0, pages.size()).mapToObj(index ->
                new FileParseFlowRuntimeRecords.ManifestItem(200L + index, f.run.owner().scope(), 100L, 99L, pages.get(index).path("itemKey").asString(), index,
                        FileParseFlowRuntimeRecords.SourceKind.ARTIFACT, Long.valueOf(pages.get(index).path("source").path("artifactId").asString()), pages.get(index).path("source").path("checksumSha256").asString(),
                        digest, FileParseFlowControlHarness.payload(pages.get(index).toString()), FileParseFlowControlHarness.NOW, "async-job:90")).toList());
        for (int ticks = 0; ticks < 100; ticks++) {
            var delta = f.settle(); result.finalDelta = delta;
            if (delta.status() != FlowDelta.Status.WAITING) return result;
            var active = f.activeTools(); result.maxActive = Math.max(result.maxActive, active.size());
            for (var activation : active.reversed()) {
                var node = f.nodes.get(activation.instanceKey()).node();
                var prepared = new FileParseFlowToolPreparation().resolve(f.run, f.plan, f.facts(), node);
                var tool = tools.require(prepared.definition().tool().code(), prepared.definition().tool().version());
                FileParseToolResult output;
                if (tool.descriptor().code().equals("document.native-extract")) {
                    if (failure != null) { f.fail(activation.staticNodeId(), activation.itemKey(), new FileParseToolResult.Failure(failure, "SOURCE_UNAVAILABLE", java.util.Set.of(), List.of())); continue; }
                    FileParseExtractionToolPort port = input -> {
                        result.nativeCalls++;
                        JsonNode page = JSON.valueToTree(input.values().get("page")); int index = page.path("order").intValue();
                        byte[] bytes = texts.get(index).getBytes(StandardCharsets.UTF_8);
                        var artifact = new FileParseArtifact(Long.valueOf(page.path("source").path("artifactId").asString()), 7L, 21L, 10L, null, 400L, FileParseArtifactRole.ARCHIVE_MEMBER,
                                "native-" + index, "text/plain", bytes.length, Sha256Digests.bytes(bytes), page.path("pageIndex").intValue(), null, null, null, true, true,
                                Map.of(), "SYSTEM", null, "async-job:90", FileParseFlowControlHarness.NOW);
                        var value = new FileParseAtomicPageProjection(JSON).nativeText(artifact, bytes);
                        return FileParseToolResult.success(JSON.valueToTree(Map.of("page", page, "candidate", value.candidate(), "raw", page.path("nativeText"),
                                "extracted", Map.of("artifactId", Long.toString(300L + index), "checksumSha256", "b".repeat(64)),
                                "projectionDigest", value.digest(), "fieldEvidence", value.fieldEvidence())));
                    };
                    output = tool.execute(prepared.input(), new FileParseToolExecutionContext.Native(Map.of(FileParseExtractionToolPort.class, port), () -> { }));
                } else output = tool.execute(prepared.input(), new FileParseToolExecutionContext.Pure());
                f.succeed(activation.staticNodeId(), activation.itemKey(), output.value().toString(), null);
            }
        }
        result.close(); throw new AssertionError("demo flow did not settle");
    }

    private static final class Result implements AutoCloseable {
        final FileParseToolFlowTestRuntime runtime;
        final FileParseFlowControlHarness harness;
        FlowDelta finalDelta;
        int nativeCalls;
        int maxActive;
        Result(FileParseToolFlowTestRuntime runtime, FileParseFlowControlHarness harness) { this.runtime = runtime; this.harness = harness; }
        @Override public void close() { harness.close(); runtime.close(); }
    }
}
