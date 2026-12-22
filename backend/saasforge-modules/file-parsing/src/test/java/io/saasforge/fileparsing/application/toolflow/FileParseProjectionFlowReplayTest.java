package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.adapter.toolflow.transform.ProjectionTransformTool;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseProjectionFlowReplayTest {
    private static final JsonMapper JSON = new JsonMapper();

    @Test void oneRegisteredTransformHandlesEveryRealRootAndQualifiesDeferredProblemsWithoutMergingRoots() {
        var projection = (tools.jackson.databind.node.ObjectNode) projection();
        ((tools.jackson.databind.node.ArrayNode) projection.path("source").path("rootCodes")).add("root-2");
        ((tools.jackson.databind.node.ArrayNode) projection.path("candidates")).add(JSON.readTree(
                "{\"rootCode\":\"root-2\",\"sourceRefs\":[\"artifact:11\"],\"value\":{\"title\":\" world \"}}"));
        var clean = new ProjectionTransformTool("projection.clean", FileParseProjectionTransformRegistry.builtins(JSON), "builtin.clean", "1");
        var cleaned = clean.execute(input(projection, Map.of("rules", Map.of("version", "clean-1", "trim", true))), new FileParseToolExecutionContext.Pure());
        var frame = cleaned.value().path("projection");
        assertThat(frame.path("candidates")).hasSize(2);
        assertThat(frame.path("candidates").path(0).path("value").path("title").asString()).isEqualTo("hello");
        assertThat(frame.path("candidates").path(1).path("value").path("title").asString()).isEqualTo("world");
        assertThat(frame.path("retainedProblems")).hasSize(1);
        var map = new ProjectionTransformTool("projection.map", FileParseProjectionTransformRegistry.builtins(JSON), "builtin.map", "1");
        var mapped = map.execute(input(frame, Map.of("rules", Map.of("version", "map-1", "fields", List.of(Map.of(
                "source", "/title", "target", "/amount", "type", "decimal", "repairOnInvalid", true))))), new FileParseToolExecutionContext.Pure());
        var pending = mapped.value().path("projection");
        assertThat(pending.path("retainedProblems")).hasSize(3);
        assertThat(pending.path("problemSources")).hasSize(2);
        assertThat(pending.path("problemSources")).extracting(value -> value.path("rootCode").asString()).containsExactly("root-1", "root-2");
        assertThat(pending.path("source")).isEqualTo(projection.path("source"));
    }

    @Test void qualityRoundsReplayTheWholeFrozenPureGraphWithoutChangingInitialFactsOrInventingAttempts() {
        try (var runtime = new io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime()) {
            var tool = new ProjectionTransformTool("projection.clean", FileParseProjectionTransformRegistry.builtins(JSON), "builtin.clean", "1");
            var registry = new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry(List.of(tool));
            var compiler = new io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler(registry, runtime.expressions);
            String step = """
                    {"type":"TOOL","id":"clean","tool":{"code":"projection.clean","version":"1"},
                     "inputs":{"projection":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/projection"}},
                     "parameters":{"rules":{"version":"clean-1","trim":true}},"retry":{"maxAttempts":1}}
                    """;
            var definition = io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition.parse(
                    "{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":" + step + "}");
            var plan = compiler.compile(new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest(definition,
                    io.saasforge.fileparsing.core.stage.FileParseStageCode.CLEAN, new FileParseFlowPortSchema(tool.descriptor().inputSchema()),
                    io.saasforge.expression.model.ExpressionScopeKey.app(21L), "quality-profile", 1,
                    io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits.defaults(),
                    io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest.Mode.VALIDATE));
            var budget = new java.util.ArrayList<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.Budget>();
            var replay = new io.saasforge.fileparsing.application.toolflow.proof.FileParseProjectionFlowReplayer(registry, runtime.expressions,
                    (selection, delta) -> budget.add(delta), (selection, source) -> { throw new AssertionError("no loop in this graph"); });
            var owner = new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.StageOwner(
                    new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L, 21L), 10L,
                    io.saasforge.fileparsing.core.stage.FileParseStageCode.BUSINESS_MATCH);
            var input = JSON.createObjectNode().set("projection", projection());
            String initial = CanonicalJson.sha256Hex(input);
            for (String round : List.of("repair-one", "repair-two")) {
                var selected = new io.saasforge.fileparsing.core.toolflow.proof.VerifiedQualitySelection(owner, 45L, round,
                        List.of(new io.saasforge.fileparsing.core.toolflow.proof.ProjectionFlowProof.Selection(100L, round.equals("repair-one") ? 101L : 102L,
                                8, 1, "a".repeat(64))), input);
                var proof = replay.replay(selected, List.of(plan));
                assertThat(proof.qualityRoundCode()).isEqualTo(round);
                assertThat(proof.selectedUnits()).isEqualTo(selected.selectedUnits());
                assertThat(proof.value().path("projection").path("candidates").path(0).path("value").path("title").asString()).isEqualTo("hello");
                assertThat(proof.value().path("projection").path("retainedProblems")).hasSize(1);
                assertThat(replay.verify(selected, List.of(plan), proof).finalDigest()).isEqualTo(proof.finalDigest());
                assertThatThrownBy(() -> replay.verify(new io.saasforge.fileparsing.core.toolflow.proof.VerifiedQualitySelection(owner, 45L,
                        "old-round", selected.selectedUnits(), input), List.of(plan), proof)).isInstanceOf(IllegalArgumentException.class);
            }
            assertThat(CanonicalJson.sha256Hex(input)).isEqualTo(initial);
            assertThat(budget).isNotEmpty();
            assertThat(runtime.evaluations).hasValue(0);
        }
    }

    @Test void registeredPureToolPreservesOriginalSourcesBlockingProblemsAndInput() {
        var tool = new ProjectionTransformTool("projection.clean", FileParseProjectionTransformRegistry.builtins(JSON), "builtin.clean", "1");
        var projection = projection();
        String before = CanonicalJson.sha256Hex(projection);
        var result = tool.execute(input(projection, Map.of("rules", Map.of("version", "clean-1", "trim", true))), new FileParseToolExecutionContext.Pure());
        var accepted = result.value().path("projection");
        assertThat(accepted.path("candidates").path(0).path("value").path("title").asString()).isEqualTo("hello");
        assertThat(accepted.path("source")).isEqualTo(projection.path("source"));
        assertThat(accepted.path("retainedProblems")).isEqualTo(projection.path("retainedProblems"));
        assertThat(accepted.path("transformations")).hasSize(1);
        assertThat(accepted.path("executions")).hasSize(1);
        assertThat(CanonicalJson.sha256Hex(projection)).isEqualTo(before);
        new FileParseFlowPortSchema(tool.descriptor().outputSchema()).validateValue(result.value());
    }

    @Test void sourceClaimsCannotMoveToAnotherRootOrInventAnArtifact() {
        var tool = new ProjectionTransformTool("projection.clean", FileParseProjectionTransformRegistry.builtins(JSON), "builtin.clean", "1");
        for (String changed : List.of("{\"rootCode\":\"other-root\",\"sourceRefs\":[\"artifact:11\"],\"value\":{}}",
                "{\"rootCode\":\"root-1\",\"sourceRefs\":[\"artifact:99\"],\"value\":{}}",
                "{\"rootCode\":\"root-1\",\"sourceRefs\":[],\"value\":{}}")) {
            var projection = (tools.jackson.databind.node.ObjectNode) projection();
            projection.set("candidates", JSON.createArrayNode().add(JSON.readTree(changed)));
            assertThatThrownBy(() -> tool.execute(input(projection, Map.of()), new FileParseToolExecutionContext.Pure()))
                    .hasMessageContaining("PROJECTION_SOURCE");
        }
    }

    @Test void projectionCannotReceiveNativePortsOrManufactureProtectedCandidateFacts() {
        var tool = new ProjectionTransformTool("projection.clean", FileParseProjectionTransformRegistry.builtins(JSON), "builtin.clean", "1");
        assertThatThrownBy(() -> tool.execute(input(projection(), Map.of()), new FileParseToolExecutionContext.Native(Map.of(), () -> { })))
                .hasMessageContaining("PURE");
        var projection = projection();
        ((tools.jackson.databind.node.ObjectNode) projection.path("candidates").path(0).path("value")).put("qualityDecision", "ACCEPT");
        assertThatThrownBy(() -> tool.execute(input(projection, Map.of()), new FileParseToolExecutionContext.Pure()))
                .hasMessageContaining("saasforge identity");
    }

    private static FileParseToolInput input(JsonNode projection, Map<String, Object> parameters) {
        return new FileParseToolInput(Map.of("projection", JSON.convertValue(projection, new TypeReference<Map<String, Object>>() { })), parameters, List.of());
    }
    private static JsonNode projection() {
        return JSON.readTree("""
                {"source":{"groupId":"21","rootCodes":["root-1"],"artifacts":[{"artifactId":"11","checksumSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}]},
                 "candidates":[{"rootCode":"root-1","sourceRefs":["artifact:11"],"value":{"title":" hello "}}],
                 "retainedProblems":[{"code":"ORIGINAL_BLOCK","path":"/total","message":"original issue","blocking":true,"repair":null}],
                 "transformations":[],"executions":[]}
                """);
    }
}
