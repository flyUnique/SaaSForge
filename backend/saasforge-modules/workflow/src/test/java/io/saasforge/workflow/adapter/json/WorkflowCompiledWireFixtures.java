package io.saasforge.workflow.adapter.json;

import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionDefinition;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;
import io.saasforge.workflow.core.condition.WorkflowConditionCompilerTest;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Hand-written frozen v1 wire; no production wire writer supplies test expectations. */
public final class WorkflowCompiledWireFixtures {
    public static final String AUTHORING = "sha256:" + "a".repeat(64);
    private WorkflowCompiledWireFixtures() { }

    public static Map<String, Object> raw() {
        Map<String, Object> graph = new LinkedHashMap<>(Map.of("startNodeKey", "start", "endNodeKeys", List.of("end"),
                "edges", List.of(Map.of("edgeKey", "a", "sourceNodeKey", "start", "sourcePort", "done", "targetNodeKey", "gate"),
                        Map.of("edgeKey", "b", "sourceNodeKey", "gate", "sourcePort", "yes", "targetNodeKey", "end"))));
        graph.put("graphDigest", WorkflowConditionCompilerTest.HASHER.graphDigest(graph));
        Map<String, Object> condition = new LinkedHashMap<>(Map.of("executionMode", "NATIVE", "schemaVersion", 1,
                "mode", "EXCLUSIVE", "rules", List.of(rule())));
        condition.put("defaultPort", null);
        Map<String, Object> entry = new LinkedHashMap<>(Map.of("targetSegments", List.of("ok"), "sourceSegments", List.of("ok"),
                "required", true, "sourceType", "BOOLEAN", "sourceNullable", false,
                "targetType", "BOOLEAN", "targetNullable", false));
        entry.put("sourceElementType", null);
        entry.put("targetElementType", null);
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("graph", graph);
        raw.put("conditions", Map.of("gate", condition));
        raw.put("edgeInputMappings", Map.of("a", Map.of("mode", "MAPPED", "entries", List.of(entry)),
                "b", Map.of("mode", "PASSTHROUGH", "entries", List.of())));
        raw.put("release", Map.of("authoringDigest", AUTHORING));
        Map<String, Object> extension = new LinkedHashMap<>();
        extension.put("nullable", java.util.Arrays.asList("kept", null));
        raw.put("extensions", extension);
        return raw;
    }

    public static Map<String, Object> rule() {
        PublishedExpressionPlan plan = plan();
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("ruleKey", "r");
        rule.put("portKey", "yes");
        rule.put("priority", 1);
        rule.put("definition", Map.of("providerCode", "OTHER", "providerContractVersion", "2", "dialectVersion", "D", "source", "(input.ok == true)"));
        rule.put("contextSchemaSnapshot", Map.of("schemaVersion", plan.contextSchemaSnapshot().schemaVersion(),
                "fields", plan.contextSchemaSnapshot().fields().stream().map(field -> {
                    Map<String, Object> value = new LinkedHashMap<>(Map.of("path", field.path(), "type", field.type().name(),
                            "required", field.required(), "nullable", field.nullable(), "dataClassification", field.dataClassification()));
                    value.put("elementType", null);
                    return value;
                }).toList()));
        Map<String, Object> limits = new LinkedHashMap<>(Map.of("sourceBytes", 4096, "tokenCount", 512, "astNodes", 512, "astDepth", 32,
                "contextBytes", 65536, "contextDepth", 16, "collectionEntries", 512, "stringBytes", 8192, "aviatorLoopCount", 1000));
        limits.put("aviatorTimeoutMs", 50);
        limits.put("evaluationDeadlineMs", 100);
        limits.put("compileDeadlineMs", 200);
        rule.put("policySnapshot", Map.of("securityProfileVersion", "OTHER_PROFILE", "trustLevel", "UNTRUSTED_AUTHOR",
                "allowedVariableRoots", List.of("evaluation", "input", "workflow"), "allowedFunctions", List.of("contains", "exists", "include"), "hardLimits", limits));
        rule.put("engineArtifactVersion", plan.engineArtifactVersion());
        rule.put("securityProfileVersion", plan.securityProfileVersion());
        rule.put("normalizedExpressionDigest", plan.normalizedExpressionDigest());
        rule.put("functionRegistryDigest", plan.functionRegistryDigest());
        rule.put("contextSchemaDigest", plan.contextSchemaDigest());
        rule.put("policyDigest", plan.policyDigest());
        rule.put("resultType", "BOOLEAN");
        return rule;
    }

    public static PublishedExpressionPlan plan() {
        ExpressionContextSchema schema = new ExpressionContextSchema("workflow-condition-v1:"
                + WorkflowConditionCompilerTest.HASHER.inputContractDigest("input-contract", "v1"), List.of(
                field("evaluation.releaseDigest", ExpressionValueType.STRING), field("evaluation.ruleKey", ExpressionValueType.STRING),
                field("input.ok", ExpressionValueType.BOOLEAN), field("workflow.flowCode", ExpressionValueType.STRING),
                field("workflow.nodeKey", ExpressionValueType.STRING), field("workflow.version", ExpressionValueType.NUMBER)));
        ExpressionPolicy policy = new ExpressionPolicy("OTHER_PROFILE", ExpressionTrustLevel.UNTRUSTED_AUTHOR,
                Set.of("evaluation", "input", "workflow"), Set.of("contains", "exists", "include"), ExpressionHardLimits.defaults());
        return WorkflowConditionCompilerTest.plan(new ExpressionCompileRequest(new ExpressionPlanIdentity(ExpressionScopeKey.app(11), "workflow-template", "9001", 3, "gate", "r"),
                new ExpressionDefinition("OTHER", "2", "D", "(input.ok == true)"), schema, policy, ExpectedResultType.BOOLEAN));
    }

    private static ExpressionSchemaField field(String path, ExpressionValueType type) {
        return new ExpressionSchemaField(path, type, null, false, true, "NORMAL");
    }
}
