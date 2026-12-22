package io.saasforge.fileparsing.application.toolflow.compile;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionEvaluationRequest;
import io.saasforge.expression.model.ExpressionExecutionMode;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.expression.port.ExpressionProviderDescriptorResolver;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseEvalDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionResult;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;

/** Uses the shared bounded expression runtime, including validation-only compilation. */
public final class FileParseFlowExpressionAdapter {
    private final ExpressionCompiler compiler;
    private final ExpressionEvaluator evaluator;
    private final ExpressionProviderDescriptorResolver descriptors;

    public FileParseFlowExpressionAdapter(ExpressionCompiler compiler, ExpressionEvaluator evaluator,
            ExpressionProviderDescriptorResolver descriptors) {
        this.compiler = Objects.requireNonNull(compiler);
        this.evaluator = Objects.requireNonNull(evaluator);
        this.descriptors = Objects.requireNonNull(descriptors);
    }

    public FileParseFlowExpressionPlan compile(FileParseEvalDefinition definition,
            Map<String, FileParseFlowPortSchema> inputs, ExpressionPlanIdentity identity, FileParseFlowCompileRequest.Mode mode) {
        var coordinates = new ExpressionProviderCoordinates(definition.definition().providerCode(),
                definition.definition().providerContractVersion(), definition.definition().dialectVersion());
        var descriptor = descriptors.requireDescriptor(coordinates);
        requireAuthoring(descriptor, definition.resultType());
        if (!inputs.keySet().equals(definition.inputs().keySet())) throw new IllegalArgumentException("expression bindings do not match declared inputs");
        var fields = new ArrayList<ExpressionSchemaField>();
        inputs.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            if (!entry.getKey().matches("[A-Za-z_][A-Za-z0-9_]{0,63}")) throw new IllegalArgumentException("expression variable must be a single declared name");
            fields(entry.getValue(), "input." + entry.getKey(), true, fields);
        });
        var schema = new ExpressionContextSchema("file-parse-flow-input/v1", fields);
        var request = new ExpressionCompileRequest(identity, definition.definition(), schema,
                descriptor.authoringProfile().orElseThrow().policy(), definition.resultType());
        var expression = mode == FileParseFlowCompileRequest.Mode.VALIDATE ? compiler.compileForValidation(request) : compiler.compile(request);
        String bindingDigest = digest(Map.of("bindings", definition.inputs(), "ports", inputs));
        return new FileParseFlowExpressionPlan(expression, FileParseFlowExpressionPlan.Identity.of(identity), inputs,
                bindingDigest, descriptor.capabilities().digest());
    }

    public FileParseFlowExpressionResult evaluate(FileParseFlowExpressionPlan plan, Map<String, Object> boundInputs) {
        var expression = plan.expression();
        var descriptor = descriptors.requireDescriptor(new ExpressionProviderCoordinates(expression.definition().providerCode(),
                expression.definition().providerContractVersion(), expression.definition().dialectVersion()));
        requireAuthoring(descriptor, expression.resultType());
        if (!plan.capabilityDigest().equals(descriptor.capabilities().digest())) {
            throw new ExpressionException(ExpressionErrorCode.EXPRESSION_PLAN_DIGEST_MISMATCH, "Expression implementation changed");
        }
        Map<String, Object> immutable;
        try {
            immutable = FileParseFlowContracts.values(boundInputs, expression.policySnapshot().hardLimits().contextBytes());
            if (!immutable.keySet().equals(plan.inputs().keySet())) throw new IllegalArgumentException("missing or undeclared expression input");
            for (var entry : plan.inputs().entrySet()) entry.getValue().validateValue(JsonContractSupport.strictMapper().valueToTree(immutable.get(entry.getKey())));
        } catch (RuntimeException exception) {
            throw new ExpressionException(ExpressionErrorCode.EXPRESSION_CONTEXT_INVALID, "Flow expression inputs are invalid");
        }
        var result = evaluator.evaluate(expression, new ExpressionEvaluationRequest(plan.nativeIdentity(), Map.of("input", immutable)));
        validateResult(expression, result);
        var bounded = FileParseFlowContracts.json(JsonContractSupport.strictMapper().valueToTree(result.value()),
                expression.policySnapshot().hardLimits().stringBytes());
        String inputDigest = digest(immutable);
        String resultDigest = digest(Map.of("type", expression.resultType(), "value", bounded));
        return new FileParseFlowExpressionResult(expression.resultType(), result.value(), result.receipt(), plan.bindingDigest(), inputDigest, resultDigest);
    }

    /** Same bounded provider and schema machinery for a standalone test input. */
    public io.saasforge.expression.model.PublishedExpressionPlan compileBoundInput(
            io.saasforge.expression.model.ExpressionDefinition definition, ExpectedResultType type,
            FileParseFlowPortSchema input, ExpressionPlanIdentity identity, boolean validation) {
        var descriptor=descriptors.requireDescriptor(new ExpressionProviderCoordinates(definition.providerCode(),definition.providerContractVersion(),definition.dialectVersion()));
        requireAuthoring(descriptor,type);var values=new ArrayList<ExpressionSchemaField>();fields(input,"input",true,values);
        if(values.size()>512)throw new IllegalArgumentException("TOOL_DEBUG_EXPRESSION_SCHEMA_LIMIT");
        var request=new ExpressionCompileRequest(identity,definition,new ExpressionContextSchema("tool-debug/v1",values),
                descriptor.authoringProfile().orElseThrow().policy(),type);
        return validation?compiler.compileForValidation(request):compiler.compile(request);
    }
    public io.saasforge.expression.model.ExpressionEvaluationResult evaluateBoundInput(
            io.saasforge.expression.model.PublishedExpressionPlan plan,FileParseFlowPortSchema schema,
            ExpressionPlanIdentity identity,Map<String,Object> input) {
        var descriptor=descriptors.requireDescriptor(new ExpressionProviderCoordinates(plan.definition().providerCode(),plan.definition().providerContractVersion(),plan.definition().dialectVersion()));
        requireAuthoring(descriptor,plan.resultType());schema.validateValue(JsonContractSupport.strictMapper().valueToTree(input));
        var result=evaluator.evaluate(plan,new ExpressionEvaluationRequest(identity,Map.of("input",input)));validateResult(plan,result);return result;
    }
    private static void validateResult(io.saasforge.expression.model.PublishedExpressionPlan expression,
            io.saasforge.expression.model.ExpressionEvaluationResult result) {
        boolean valid = switch (expression.resultType()) {
            case BOOLEAN -> result.value() instanceof Boolean;
            case NUMBER -> result.value() instanceof BigDecimal;
            case STRING -> result.value() instanceof String;
        };
        if (!valid || result.receipt() == null || !"SUCCESS".equals(result.receipt().outcome())
                || !expression.definition().providerCode().equals(result.receipt().providerCode())
                || !expression.definition().dialectVersion().equals(result.receipt().dialectVersion())
                || !expression.normalizedExpressionDigest().equals(result.receipt().normalizedExpressionDigest())
                || !expression.policyDigest().equals(result.receipt().policyDigest())) {
            throw new ExpressionException(ExpressionErrorCode.EXPRESSION_RESULT_INVALID, "Flow expression result evidence is invalid");
        }
    }

    private static void requireAuthoring(ExpressionProviderDescriptor descriptor, ExpectedResultType resultType) {
        var profile = descriptor.authoringProfile().orElseThrow(() -> new ExpressionException(ExpressionErrorCode.EXPRESSION_POLICY_REJECTED, "Expression Provider is not authorable"));
        if (!descriptor.capabilities().supportedResultTypes().contains(resultType)) {
            throw new ExpressionException(ExpressionErrorCode.EXPRESSION_TYPE_MISMATCH, "Expression Provider does not support the requested result type");
        }
        if (!descriptor.capabilities().deterministic() || descriptor.capabilities().functions().stream().anyMatch(function -> !function.pure())
                || profile.policy().trustLevel() != ExpressionTrustLevel.UNTRUSTED_AUTHOR
                || profile.executionMode() != ExpressionExecutionMode.IN_PROCESS_SYNCHRONOUS) {
            throw new ExpressionException(ExpressionErrorCode.EXPRESSION_POLICY_REJECTED, "Flow expressions require a bounded pure authoring profile");
        }
    }

    private static void fields(FileParseFlowPortSchema schema, String path, boolean required, ArrayList<ExpressionSchemaField> fields) {
        if (schema.trusted()) throw new IllegalArgumentException("authorized sources cannot be expression values");
        ExpressionValueType type = expressionType(schema.type());
        ExpressionValueType elementType = type == ExpressionValueType.LIST ? expressionType(schema.items().type()) : null;
        fields.add(new ExpressionSchemaField(path, type, elementType, schema.nullable(), required, schema.classification()));
        if (type == ExpressionValueType.OBJECT) schema.properties().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            if (!entry.getKey().matches("[A-Za-z_][A-Za-z0-9_]{0,63}")) throw new IllegalArgumentException("expression object field is not addressable");
            fields(entry.getValue(), path + "." + entry.getKey(), required && schema.required().contains(entry.getKey()), fields);
        });
    }

    private static ExpressionValueType expressionType(String type) {
        return switch (type) {
            case "boolean" -> ExpressionValueType.BOOLEAN;
            case "number", "integer" -> ExpressionValueType.NUMBER;
            case "string" -> ExpressionValueType.STRING;
            case "object" -> ExpressionValueType.OBJECT;
            case "array" -> ExpressionValueType.LIST;
            case "null" -> ExpressionValueType.NULL;
            default -> throw new IllegalArgumentException("unsupported expression port type");
        };
    }

    private static String digest(Object value) {
        return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value));
    }
}
