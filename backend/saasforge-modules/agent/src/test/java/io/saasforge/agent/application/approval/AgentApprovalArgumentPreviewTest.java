package io.saasforge.agent.application.approval;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AgentApprovalArgumentPreviewTest {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    @Test
    void redactsRegulatedIdentifiersAndSchemaSensitiveFieldsEvenWhenOptedIn() {
        var args = JSON.createObjectNode();
        var schema = JSON.createObjectNode().put("type", "object");
        var properties = schema.putObject("properties");
        for (String key : java.util.List.of("apiKey", "hkid", "cardNumber", "nationalId", "银行账号", "密碼")) {
            args.put(key, "private-value-" + key);
            properties.putObject(key).put("type", "string").put("x-saasforge-approval-preview", true);
        }
        args.put("hidden", "private-write-only");
        properties.putObject("hidden").put("type", "string").put("x-saasforge-approval-preview", true)
                .put("writeOnly", true);
        args.put("reference", "private-sensitive");
        properties.putObject("reference").put("type", "string").put("x-saasforge-approval-preview", true)
                .put("x-saasforge-sensitive", true);
        args.put("classified", "private-classified");
        properties.putObject("classified").put("type", "string").put("x-saasforge-approval-preview", true)
                .put("x-saasforge-data-classification", "RESTRICTED");
        assertThat(AgentApprovalArgumentPreview.render(args, schema).toString()).doesNotContain("private-");
    }

    @Test
    void reportsTruncationForObjectPropertyAndSharedNodeLimits() {
        var args = JSON.createObjectNode();
        var schema = JSON.createObjectNode().put("type", "object");
        var properties = schema.putObject("properties");
        for (int i = 0; i < 41; i++) {
            args.put("field" + i, "visible");
            properties.putObject("field" + i).put("type", "string").put("x-saasforge-approval-preview", true);
        }
        var preview = AgentApprovalArgumentPreview.renderWithMetadata(args, schema);
        assertThat(preview.truncated()).isTrue();
        assertThat(preview.arguments().size()).isEqualTo(40);

        var nested = JSON.createObjectNode();
        var nestedSchema = JSON.createObjectNode().put("type", "object");
        var nestedProperties = nestedSchema.putObject("properties");
        for (int i = 0; i < 10; i++) {
            nested.set("group" + i, args);
            nestedProperties.set("group" + i, schema.deepCopy().put("x-saasforge-approval-preview", true));
        }
        var bounded = AgentApprovalArgumentPreview.renderWithMetadata(nested, nestedSchema);
        assertThat(bounded.truncated()).isTrue();
        assertThat(bounded.arguments().toString()).hasSizeLessThan(10_000);
        assertThat(AgentApprovalArgumentPreview.renderWithMetadata(JSON.createObjectNode(), schema).truncated())
                .isFalse();
    }

    @Test
    void onlyDisclosesExplicitlyPreviewableFieldsAndMasksSensitiveNamesEvenWhenOptedIn() throws Exception {
        var schema = JSON.readTree("""
                {"type":"object","properties":{
                  "target":{"type":"string","x-saasforge-approval-preview":true},
                  "password":{"type":"string","x-saasforge-approval-preview":true},
                  "notes":{"type":"string"},
                  "count":{"type":"integer","x-saasforge-approval-preview":true}
                }}
                """);
        var arguments = JSON.readTree("""
                {"target":"record-17","password":"secret-value","notes":"private-address","count":2,
                 "unexpected":"private-extra"}
                """);
        var result = AgentApprovalArgumentPreview.render(arguments, schema);
        assertThat(result.path("target").asText()).isEqualTo("record-17");
        assertThat(result.path("count").asInt()).isEqualTo(2);
        assertThat(result.toString()).doesNotContain("secret-value", "private-address", "private-extra");
        assertThat(result.path("notes").asText()).isEqualTo("[redacted]");
    }

    @Test
    void boundsNestedArraysAndStringValuesWithoutMutatingOriginalArguments() throws Exception {
        var arguments = JSON.createObjectNode().put("label", "x".repeat(500));
        var schema = JSON.readTree("""
                {"type":"object","properties":{"label":{"type":"string","x-saasforge-approval-preview":true}}}
                """);
        var result = AgentApprovalArgumentPreview.render(arguments, schema);
        assertThat(result.path("label").asText()).hasSizeLessThanOrEqualTo(161);
        assertThat(arguments.path("label").asText()).hasSize(500);
        assertThat(AgentApprovalArgumentPreview.render(arguments, JSON.createObjectNode()).toString())
                .doesNotContain("xxxxxxxx");
    }

    @Test
    void neverCopiesUnrecognizedArgumentKeysOrUnschematizedRootValues() throws Exception {
        var arguments = JSON.createObjectNode().put("secret-in-field-name", "private");
        assertThat(AgentApprovalArgumentPreview.render(arguments, JSON.createObjectNode()).toString())
                .doesNotContain("secret-in-field-name", "private");
        assertThat(AgentApprovalArgumentPreview.render(JSON.getNodeFactory().textNode("private"),
                JSON.createObjectNode()).toString()).doesNotContain("private");
    }

    @Test
    void truncatesArraysAndRedactsNestedFieldsIndependently() throws Exception {
        var arguments = JSON.readTree("{\"rows\":[{\"label\":\"visible\",\"token\":\"secret\"}]}");
        var schema = JSON.readTree("""
                {"type":"object","properties":{"rows":{"type":"array",
                  "x-saasforge-approval-preview":true,"items":{"type":"object","properties":{
                    "label":{"type":"string","x-saasforge-approval-preview":true},
                    "token":{"type":"string","x-saasforge-approval-preview":true}}}}}}
                """);
        var rows = (tools.jackson.databind.node.ArrayNode) arguments.path("rows");
        for (int i = 0; i < 20; i++) {
            rows.add(rows.get(0).deepCopy());
        }
        var preview = AgentApprovalArgumentPreview.render(arguments, schema);
        assertThat(preview.path("rows").size()).isEqualTo(11);
        assertThat(preview.toString()).contains("visible", "[truncated]").doesNotContain("secret");
    }
}
