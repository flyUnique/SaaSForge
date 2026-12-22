package io.saasforge.fileparsing.core.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowDefinitionTest {
    private static final String TOOL = """
            {"id":"read","type":"TOOL","tool":{"code":"test.read","version":"1"},
            "inputs":{},"parameters":{"nested":{"value":"original"}},"retry":{"maxAttempts":1}}
            """;

    @Test void parsesExplicitTypesAndRoundTripsAnImmutableDefinition() {
        var json = JsonContractSupport.strictMapper().readTree(envelope(TOOL));
        var flow = FileParseFlowDefinition.parse(json);
        ((ObjectNode) json.path("body").path("parameters").path("nested")).put("value", "changed");
        var saved = flow.toJson();
        assertThat(saved.path("body").path("parameters").path("nested").path("value").textValue()).isEqualTo("original");
        assertThat(FileParseFlowDefinition.parse(saved).toJson()).isEqualTo(saved);
        ((ObjectNode) saved.path("body")).put("id", "tampered");
        assertThat(flow.toJson().path("body").path("id").textValue()).isEqualTo("read");
    }

    @Test void rejectsMissingOrUnknownNodeAndBindingTypesAndUnknownContractFields() {
        for (String body : new String[]{TOOL.replace("\"type\":\"TOOL\",", ""),
                TOOL.replace("\"TOOL\"", "\"JUMP\""),
                TOOL.replace("\"inputs\":{}", "\"inputs\":{\"x\":{\"from\":\"STAGE_INPUT\",\"pointer\":\"/x\"}}"),
                TOOL.replace("\"inputs\":{}", "\"inputs\":{\"x\":{\"type\":\"SCRIPT\",\"value\":\"true\"}}"),
                TOOL.replace("\"inputs\":{}", "\"actorId\":\"1\",\"inputs\":{}")}) {
            assertThatThrownBy(() -> FileParseFlowDefinition.parse(envelope(body))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void rejectsDuplicateStaticIdsBeforeAnyExecutionCanBePlanned() {
        String sequence = "{\"id\":\"root\",\"type\":\"SEQUENCE\",\"steps\":[" + TOOL + "," + TOOL
                + "],\"yield\":{\"type\":\"REFERENCE\",\"from\":\"NODE_OUTPUT\",\"node\":\"read\",\"pointer\":\"\"}}";
        assertThatThrownBy(() -> FileParseFlowDefinition.parse(envelope(sequence))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void enforcesTheStaticNodeBudgetInsteadOfTruncatingTheGraph() {
        String children = IntStream.range(0, 256).mapToObj(i -> TOOL.replace("\"read\"", "\"n" + i + "\""))
                .collect(java.util.stream.Collectors.joining(","));
        String body = "{\"id\":\"root\",\"type\":\"SEQUENCE\",\"steps\":[" + children
                + "],\"yield\":{\"type\":\"REFERENCE\",\"from\":\"NODE_OUTPUT\",\"node\":\"n255\",\"pointer\":\"\"}}";
        assertThatThrownBy(() -> FileParseFlowDefinition.parse(envelope(body))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void rejectsCoercedConcurrencyAndRetryBudgets() {
        String body = "{\"id\":\"pages\",\"type\":\"FOREACH\",\"items\":{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/pages\"},"
                + "\"parallelism\":\"4\",\"failurePolicy\":\"REQUIRE_ALL\",\"body\":" + TOOL + "}";
        assertThatThrownBy(() -> FileParseFlowDefinition.parse(envelope(body))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FileParseFlowDefinition.parse(envelope(TOOL.replace("\"maxAttempts\":1", "\"maxAttempts\":4"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void rejectsExcessiveTreeDepthAndUnboundedOrMalformedPointers() {
        String body = TOOL;
        for (int i = 0; i < 8; i++) body = "{\"id\":\"s" + i + "\",\"type\":\"SEQUENCE\",\"steps\":[" + body
                + "],\"yield\":{\"type\":\"CONSTANT\",\"value\":true}}";
        String tooDeep = body;
        assertThatThrownBy(() -> FileParseFlowDefinition.parse(envelope(tooDeep))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FileParseFlowDefinition.parse(envelope(TOOL.replace("\"inputs\":{}",
                "\"inputs\":{\"x\":{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/a~9b\"}}"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void roundTripsAllSixNodesAndTypedEvaluationWithoutImplicitBindings() {
        String expression = """
                {"type":"EVAL","definition":{"providerCode":"AVIATOR","providerContractVersion":"1",
                "dialectVersion":"SAFE_V1","source":"input.count > 0"},"resultType":"BOOLEAN",
                "inputs":{"count":{"type":"CONSTANT","value":1}}}
                """;
        String branch = "{\"id\":\"choice\",\"type\":\"SWITCH\",\"cases\":[{\"code\":\"found\",\"when\":" + expression
                + ",\"body\":" + TOOL + "}],\"default\":{\"code\":\"empty\",\"body\":" + TOOL.replace("read", "empty") + "}}";
        String fallback = "{\"id\":\"fallback\",\"type\":\"FALLBACK\",\"continueOn\":{\"qualityRejected\":true,\"contentReasons\":[]},"
                + "\"attempts\":[{\"code\":\"first\",\"body\":" + branch + "}]}";
        String foreach = "{\"id\":\"pages\",\"type\":\"FOREACH\",\"items\":{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/pages\"},"
                + "\"parallelism\":4,\"failurePolicy\":\"REQUIRE_ALL\",\"body\":" + fallback + "}";
        String parallel = "{\"id\":\"parallel\",\"type\":\"PARALLEL\",\"branches\":[{\"code\":\"pages\",\"body\":" + foreach + "}],\"join\":\"ALL\"}";
        String sequence = "{\"id\":\"root\",\"type\":\"SEQUENCE\",\"steps\":[" + parallel
                + "],\"yield\":{\"type\":\"REFERENCE\",\"from\":\"NODE_OUTPUT\",\"node\":\"parallel\",\"pointer\":\"\"}}";
        var flow = FileParseFlowDefinition.parse(envelope(sequence));
        assertThat(FileParseFlowDefinition.parse(flow.toJson()).digest()).isEqualTo(flow.digest());
    }

    @Test void optionalReferencesRequireAnExplicitDefaultAndPointersValidateEscapesAcrossNewlines() {
        for (String binding : new String[]{
                "{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/value\",\"optional\":true}",
                "{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/value~9\\nend\"}"}) {
            assertThatThrownBy(() -> FileParseFlowDefinition.parse(envelope(TOOL.replace("\"inputs\":{}", "\"inputs\":{\"value\":" + binding + "}"))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void fallbackReasonSetsHaveAStableCanonicalOrder() {
        var reasons = java.util.Arrays.stream(io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.values()).map(Enum::name).sorted(java.util.Comparator.reverseOrder()).toList();
        var json = io.saasforge.common.json.JsonContractSupport.strictMapper().writeValueAsString(reasons);
        String body = "{\"id\":\"fallback\",\"type\":\"FALLBACK\",\"attempts\":[{\"code\":\"first\",\"body\":" + TOOL + "}],\"continueOn\":{\"qualityRejected\":false,\"contentReasons\":" + json + "}}";
        var flow = FileParseFlowDefinition.parse(envelope(body));
        var sorted = io.saasforge.common.json.JsonContractSupport.strictMapper().valueToTree(reasons.stream().sorted().toList());
        assertThat(flow.toJson().path("body").path("continueOn").path("contentReasons")).isEqualTo(sorted);
    }

    private static String envelope(String body) {
        return "{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":" + body + "}";
    }
}
