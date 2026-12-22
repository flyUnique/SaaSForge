package io.saasforge.workflow.core.graph;

import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionDefinition;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.bool;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.digest;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.enumeration;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.exact;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.integer;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.list;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.nullableEnum;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.require;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.strings;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.text;
import static io.saasforge.workflow.core.graph.WorkflowCompiledWireValues.values;

/** Provider-free snapshot restoration. Core constructors recheck every published digest. */
final class WorkflowExpressionPlanWire {
    private static final Map<String, ExpressionValueType> METADATA = Map.of(
            "workflow.flowCode", ExpressionValueType.STRING, "workflow.version", ExpressionValueType.NUMBER,
            "workflow.nodeKey", ExpressionValueType.STRING, "evaluation.releaseDigest", ExpressionValueType.STRING,
            "evaluation.ruleKey", ExpressionValueType.STRING);

    PublishedExpressionPlan read(Map<String, Object> rule) {
        Map<String, Object> definition = exact(rule.get("definition"), "providerCode", "providerContractVersion", "dialectVersion", "source");
        Object source = definition.get("source");
        require(source instanceof String text && !text.isBlank());
        ExpressionDefinition expression = new ExpressionDefinition(text(definition.get("providerCode")),
                text(definition.get("providerContractVersion")), text(definition.get("dialectVersion")), (String) source);
        ExpressionContextSchema schema = schema(rule.get("contextSchemaSnapshot"));
        ExpressionPolicy policy = policy(rule.get("policySnapshot"));
        require(((String) source).getBytes(StandardCharsets.UTF_8).length <= policy.hardLimits().sourceBytes());
        require(enumeration(ExpectedResultType.class, rule.get("resultType")) == ExpectedResultType.BOOLEAN);
        return new PublishedExpressionPlan(expression, schema, policy, text(rule.get("engineArtifactVersion")),
                text(rule.get("securityProfileVersion")), digest(rule.get("normalizedExpressionDigest")),
                digest(rule.get("functionRegistryDigest")), digest(rule.get("contextSchemaDigest")),
                digest(rule.get("policyDigest")), ExpectedResultType.BOOLEAN);
    }

    private ExpressionContextSchema schema(Object raw) {
        Map<String, Object> schema = exact(raw, "schemaVersion", "fields");
        String version = text(schema.get("schemaVersion"));
        require(version.matches("workflow-condition-v1:sha256:[0-9a-f]{64}"));
        List<ExpressionSchemaField> fields = new ArrayList<>();
        List<WorkflowDataField> inputFields = new ArrayList<>();
        Set<String> metadata = new java.util.HashSet<>();
        String previous = null;
        for (Object item : list(schema.get("fields"))) {
            Map<String, Object> field = exact(item, "path", "type", "elementType", "nullable", "required", "dataClassification");
            String path = text(field.get("path"));
            require(previous == null || previous.compareTo(path) < 0);
            previous = path;
            ExpressionValueType type = enumeration(ExpressionValueType.class, field.get("type"));
            require(type != ExpressionValueType.NULL);
            ExpressionSchemaField parsed = new ExpressionSchemaField(path, type, nullableEnum(ExpressionValueType.class, field.get("elementType")),
                    bool(field.get("nullable")), bool(field.get("required")), text(field.get("dataClassification")));
            WorkflowDataClassification classification = enumeration(WorkflowDataClassification.class, parsed.dataClassification());
            require(!classification.isSensitive());
            if (path.startsWith("input.")) {
                require(scalar(type) || type == ExpressionValueType.LIST && scalar(parsed.elementType()));
                inputFields.add(new WorkflowDataField(path.substring(6), WorkflowDataType.valueOf(type.name()),
                        parsed.elementType() == null ? null : WorkflowDataType.valueOf(parsed.elementType().name()),
                        parsed.required(), parsed.nullable(), classification, true, false));
            } else {
                require(METADATA.get(path) == type && parsed.elementType() == null && !parsed.nullable()
                        && parsed.required() && classification == WorkflowDataClassification.NORMAL);
                metadata.add(path);
            }
            fields.add(parsed);
        }
        require(metadata.equals(METADATA.keySet()));
        new WorkflowDataSchema("compiled", "v1", WorkflowDataClassification.NORMAL, true, inputFields);
        return new ExpressionContextSchema(version, fields);
    }

    private boolean scalar(ExpressionValueType type) {
        return type == ExpressionValueType.BOOLEAN || type == ExpressionValueType.NUMBER || type == ExpressionValueType.STRING;
    }

    private ExpressionPolicy policy(Object raw) {
        Map<String, Object> policy = exact(raw, "securityProfileVersion", "trustLevel", "allowedVariableRoots", "allowedFunctions", "hardLimits");
        ExpressionTrustLevel trust = enumeration(ExpressionTrustLevel.class, policy.get("trustLevel"));
        require(trust == ExpressionTrustLevel.UNTRUSTED_AUTHOR);
        Set<String> roots = Set.copyOf(strings(policy.get("allowedVariableRoots"), true));
        require(Set.of("input", "workflow", "variables", "evaluation").containsAll(roots));
        Map<String, Object> limit = exact(policy.get("hardLimits"), "sourceBytes", "tokenCount", "astNodes", "astDepth",
                "contextBytes", "contextDepth", "collectionEntries", "stringBytes", "aviatorLoopCount", "aviatorTimeoutMs",
                "evaluationDeadlineMs", "compileDeadlineMs");
        ExpressionHardLimits limits = new ExpressionHardLimits(integer(limit.get("sourceBytes")), integer(limit.get("tokenCount")),
                integer(limit.get("astNodes")), integer(limit.get("astDepth")), integer(limit.get("contextBytes")),
                integer(limit.get("contextDepth")), integer(limit.get("collectionEntries")), integer(limit.get("stringBytes")),
                integer(limit.get("aviatorLoopCount")), duration(limit.get("aviatorTimeoutMs")),
                duration(limit.get("evaluationDeadlineMs")), duration(limit.get("compileDeadlineMs")));
        return new ExpressionPolicy(text(policy.get("securityProfileVersion")), trust, roots,
                Set.copyOf(strings(policy.get("allowedFunctions"), true)), limits);
    }

    private Duration duration(Object raw) {
        long millis = io.saasforge.workflow.core.condition.WorkflowConditionValues.integer(raw);
        require(millis > 0);
        return Duration.ofMillis(millis);
    }

    Map<String, Object> write(PublishedExpressionPlan plan) {
        ExpressionDefinition definition = plan.definition();
        ExpressionPolicy policy = plan.policySnapshot();
        ExpressionHardLimits limits = policy.hardLimits();
        Map<String, Object> value = values("definition", values("providerCode", definition.providerCode(), "providerContractVersion", definition.providerContractVersion(),
                "dialectVersion", definition.dialectVersion(), "source", definition.source()));
        value.put("contextSchemaSnapshot", values("schemaVersion", plan.contextSchemaSnapshot().schemaVersion(),
                "fields", plan.contextSchemaSnapshot().fields().stream().map(field -> values("path", field.path(), "type", field.type().name(),
                        "elementType", field.elementType() == null ? null : field.elementType().name(), "nullable", field.nullable(),
                        "required", field.required(), "dataClassification", field.dataClassification())).toList()));
        value.put("policySnapshot", values("securityProfileVersion", policy.securityProfileVersion(), "trustLevel", policy.trustLevel().name(),
                "allowedVariableRoots", policy.allowedVariableRoots().stream().sorted().toList(), "allowedFunctions", policy.allowedFunctions().stream().sorted().toList(),
                "hardLimits", values("sourceBytes", limits.sourceBytes(), "tokenCount", limits.tokenCount(), "astNodes", limits.astNodes(), "astDepth", limits.astDepth(),
                        "contextBytes", limits.contextBytes(), "contextDepth", limits.contextDepth(), "collectionEntries", limits.collectionEntries(), "stringBytes", limits.stringBytes(),
                        "aviatorLoopCount", limits.aviatorLoopCount(), "aviatorTimeoutMs", millis(limits.aviatorTimeout()),
                        "evaluationDeadlineMs", millis(limits.evaluationDeadline()), "compileDeadlineMs", millis(limits.compileDeadline()))));
        value.put("engineArtifactVersion", plan.engineArtifactVersion());
        value.put("securityProfileVersion", plan.securityProfileVersion());
        value.put("normalizedExpressionDigest", plan.normalizedExpressionDigest());
        value.put("functionRegistryDigest", plan.functionRegistryDigest());
        value.put("contextSchemaDigest", plan.contextSchemaDigest());
        value.put("policyDigest", plan.policyDigest());
        value.put("resultType", plan.resultType().name());
        return value;
    }

    private int millis(Duration duration) {
        require(duration.equals(Duration.ofMillis(duration.toMillis())));
        return Math.toIntExact(duration.toMillis());
    }
}
