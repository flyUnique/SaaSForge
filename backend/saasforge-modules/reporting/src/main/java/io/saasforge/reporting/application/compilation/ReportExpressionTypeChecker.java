package io.saasforge.reporting.application.compilation;

import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.reporting.application.port.ReportMetricContract;
import io.saasforge.reporting.domain.formula.ReportBinaryOperator;
import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportFunction;
import io.saasforge.reporting.domain.formula.ReportFunctionKind;
import io.saasforge.reporting.domain.formula.ReportFunctionRegistry;
import io.saasforge.reporting.domain.formula.ReportFunctionScope;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportUnaryOperator;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.reporting.domain.plan.ReportValidationIssue;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedSet;

public final class ReportExpressionTypeChecker {

    private final ReportFunctionRegistry functions;

    public ReportExpressionTypeChecker(ReportFunctionRegistry functions) {
        this.functions = Objects.requireNonNull(functions, "functions");
    }

    ReportValueType typeOf(
            ReportExpression expression,
            TypingContext context,
            List<ReportValidationIssue> issues,
            SortedSet<ReportDependency> dependencies,
            String location
    ) {
        if (expression instanceof ReportExpression.Literal literal) {
            return literal.value().type();
        }
        if (expression instanceof ReportExpression.ParameterRef ref) {
            ReportValueType type = context.parameters().get(ref.parameterKey());
            return type == null
                    ? error("REPORT_UNKNOWN_PARAMETER", ref.parameterKey(), location, issues)
                    : type;
        }
        if (expression instanceof ReportExpression.CellRef ref) {
            ReportValueType type = context.cells().get(ref.cellKey());
            return type == null
                    ? error("REPORT_UNKNOWN_CELL", ref.cellKey(), location, issues)
                    : type;
        }
        if (expression instanceof ReportExpression.RowFieldRef ref) {
            if (!context.inItemBand() || context.currentDatasetKey() == null
                    || (ref.regionKey() != null && !ref.regionKey().equals(context.currentRegionKey()))) {
                return error("REPORT_ROW_FIELD_SCOPE", ref.fieldKey(), location, issues);
            }
            return datasetFieldType(context, context.currentDatasetKey(), ref.fieldKey(),
                    "REPORT_ROW_FIELD_UNKNOWN", location, issues);
        }
        if (expression instanceof ReportExpression.DatasetFieldRef ref) {
            return datasetFieldType(context, ref.datasetKey(), ref.fieldKey(),
                    "REPORT_DATASET_FIELD_UNKNOWN", location, issues);
        }
        if (expression instanceof ReportExpression.MetricRef ref) {
            ReportMetricContract metric = context.metrics().get(ref);
            if (metric == null) {
                return error("REPORT_METRIC_UNRESOLVED", ref.toString(), location, issues);
            }
            return metricType(metric.resultType());
        }
        if (expression instanceof ReportExpression.Lookup lookup) {
            ReportValueType keyType = typeOf(lookup.key(), context, issues, dependencies, location);
            ReportValueType expectedKeyType = datasetFieldType(context, lookup.datasetKey(),
                    lookup.keyField(), "REPORT_LOOKUP_KEY_FIELD_UNKNOWN", location, issues);
            ReportValueType valueType = datasetFieldType(context, lookup.datasetKey(),
                    lookup.valueField(), "REPORT_LOOKUP_VALUE_FIELD_UNKNOWN", location, issues);
            if (keyType != ReportValueType.ERROR && expectedKeyType != ReportValueType.ERROR
                    && keyType != expectedKeyType) {
                error("REPORT_LOOKUP_KEY_TYPE_MISMATCH", lookup.keyField(), location, issues);
            }
            if (lookup.defaultValue() != null) {
                ReportValueType defaultType = typeOf(lookup.defaultValue(), context, issues,
                        dependencies, location);
                if (defaultType != ReportValueType.ERROR && valueType != ReportValueType.ERROR
                        && defaultType != ReportValueType.NULL && defaultType != valueType) {
                    error("REPORT_LOOKUP_DEFAULT_TYPE_MISMATCH", lookup.valueField(), location, issues);
                }
            }
            return valueType;
        }
        if (expression instanceof ReportExpression.Aggregate aggregate) {
            ReportValueType sourceType = typeOf(aggregate.expression(), context, issues,
                    dependencies, location);
            return switch (aggregate.operation()) {
                case COUNT, COUNT_DISTINCT -> ReportValueType.NUMBER;
                case SUM, AVG -> sourceType == ReportValueType.NUMBER
                        ? ReportValueType.NUMBER
                        : error("REPORT_FORMULA_TYPE_ERROR", aggregate.operation().name(),
                        location, issues);
                case MIN, MAX -> sourceType == ReportValueType.ERROR ? ReportValueType.ERROR : sourceType;
            };
        }
        if (expression instanceof ReportExpression.NodeRef) {
            return ReportValueType.NUMBER;
        }
        if (expression instanceof ReportExpression.IndexedLookup lookup) {
            typeOf(lookup.key(), context, issues, dependencies, location);
            if (lookup.defaultValue() != null) {
                typeOf(lookup.defaultValue(), context, issues, dependencies, location);
            }
            return ReportValueType.NUMBER;
        }
        if (expression instanceof ReportExpression.Unary unary) {
            ReportValueType operand = typeOf(unary.operand(), context, issues, dependencies, location);
            if (unary.operator() == ReportUnaryOperator.NEGATE && operand != ReportValueType.NUMBER) {
                return error("REPORT_FORMULA_TYPE_ERROR", unary.operator().name(), location, issues);
            }
            if (unary.operator() == ReportUnaryOperator.NOT && operand != ReportValueType.BOOLEAN) {
                return error("REPORT_FORMULA_TYPE_ERROR", unary.operator().name(), location, issues);
            }
            return operand;
        }
        if (expression instanceof ReportExpression.Binary binary) {
            ReportValueType left = typeOf(binary.left(), context, issues, dependencies, location);
            ReportValueType right = typeOf(binary.right(), context, issues, dependencies, location);
            return binaryType(binary.operator(), left, right, location, issues);
        }
        if (expression instanceof ReportExpression.Conditional conditional) {
            ReportValueType condition = typeOf(conditional.condition(), context, issues,
                    dependencies, location);
            if (condition != ReportValueType.ERROR && condition != ReportValueType.BOOLEAN) {
                error("REPORT_FORMULA_TYPE_ERROR", "condition", location, issues);
            }
            ReportValueType whenTrue = typeOf(conditional.whenTrue(), context, issues,
                    dependencies, location);
            ReportValueType whenFalse = typeOf(conditional.whenFalse(), context, issues,
                    dependencies, location);
            if (whenTrue == ReportValueType.NULL) {
                return whenFalse;
            }
            if (whenFalse == ReportValueType.NULL || whenTrue == whenFalse) {
                return whenTrue;
            }
            if (whenTrue != ReportValueType.ERROR && whenFalse != ReportValueType.ERROR) {
                return error("REPORT_FORMULA_TYPE_ERROR", "conditional branches", location, issues);
            }
            return ReportValueType.ERROR;
        }
        ReportExpression.FunctionCall call = (ReportExpression.FunctionCall) expression;
        try {
            ReportFunction function = functions.require(call.functionKey());
            if (!function.allowedScopes().contains(context.scope())) {
                return error("REPORT_FUNCTION_SCOPE", call.functionKey(), location, issues);
            }
            if (function.kind() == ReportFunctionKind.LOOKUP) {
                return lookupFunctionType(call, function, context, issues, dependencies, location);
            }
            List<ReportValueType> argumentTypes = call.arguments().stream()
                    .map(argument -> typeOf(argument, context, issues, dependencies, location))
                    .toList();
            if (!function.signature().acceptsArgumentTypes(argumentTypes)) {
                return error("REPORT_FORMULA_TYPE_ERROR", call.functionKey(), location, issues);
            }
            dependencies.add(new ReportDependency(ReportDependencyType.REPORT_FUNCTION,
                    function.functionKey(), null, function.version(), function.contentDigest()));
            return switch (function.signature().returnInference()) {
                case FIXED -> function.signature().returnType();
                case IF_BRANCH -> argumentTypes.size() >= 2 ? argumentTypes.get(1) : ReportValueType.ERROR;
                case FIRST_NON_NULL_ARGUMENT -> argumentTypes.stream()
                        .filter(type -> type != ReportValueType.NULL)
                        .findFirst().orElse(ReportValueType.NULL);
                case LOOKUP_VALUE -> argumentTypes.size() >= 4 ? argumentTypes.get(3) : ReportValueType.ERROR;
            };
        } catch (RuntimeException exception) {
            return error("REPORT_UNKNOWN_FUNCTION", call.functionKey(), location, issues);
        }
    }

    private ReportValueType lookupFunctionType(
            ReportExpression.FunctionCall call,
            ReportFunction function,
            TypingContext context,
            List<ReportValidationIssue> issues,
            SortedSet<ReportDependency> dependencies,
            String location
    ) {
        List<ReportValueType> argumentTypes = call.arguments().stream()
                .map(argument -> typeOf(argument, context, issues, dependencies, location))
                .toList();
        if (!function.signature().acceptsArgumentTypes(argumentTypes)
                || call.arguments().size() < 4 || call.arguments().size() > 5) {
            return error("REPORT_FORMULA_TYPE_ERROR", call.functionKey(), location, issues);
        }
        String datasetKey = literalText(call.arguments().get(0));
        String keyField = literalText(call.arguments().get(1));
        String valueField = literalText(call.arguments().get(2));
        if (datasetKey == null || keyField == null || valueField == null) {
            return error("REPORT_LOOKUP_FUNCTION_ARGUMENT", call.functionKey(), location, issues);
        }
        ReportValueType keyType = argumentTypes.get(3);
        ReportValueType expectedKeyType = datasetFieldType(context, datasetKey, keyField,
                "REPORT_LOOKUP_KEY_FIELD_UNKNOWN", location, issues);
        ReportValueType valueType = datasetFieldType(context, datasetKey, valueField,
                "REPORT_LOOKUP_VALUE_FIELD_UNKNOWN", location, issues);
        if (keyType != ReportValueType.ERROR && expectedKeyType != ReportValueType.ERROR
                && keyType != expectedKeyType) {
            error("REPORT_LOOKUP_KEY_TYPE_MISMATCH", keyField, location, issues);
        }
        if (argumentTypes.size() == 5) {
            ReportValueType defaultType = argumentTypes.get(4);
            if (defaultType != ReportValueType.ERROR && valueType != ReportValueType.ERROR
                    && defaultType != ReportValueType.NULL && defaultType != valueType) {
                error("REPORT_LOOKUP_DEFAULT_TYPE_MISMATCH", valueField, location, issues);
            }
        }
        dependencies.add(new ReportDependency(ReportDependencyType.REPORT_FUNCTION,
                function.functionKey(), null, function.version(), function.contentDigest()));
        return valueType;
    }

    private static ReportValueType binaryType(
            ReportBinaryOperator operator,
            ReportValueType left,
            ReportValueType right,
            String location,
            List<ReportValidationIssue> issues
    ) {
        return switch (operator) {
            case ADD, SUBTRACT, MULTIPLY, DIVIDE, MODULO -> {
                if (left != ReportValueType.NUMBER || right != ReportValueType.NUMBER) {
                    yield error("REPORT_FORMULA_TYPE_ERROR", "numeric operands", location, issues);
                }
                yield ReportValueType.NUMBER;
            }
            case AND, OR -> {
                if (left != ReportValueType.BOOLEAN || right != ReportValueType.BOOLEAN) {
                    yield error("REPORT_FORMULA_TYPE_ERROR", "boolean operands", location, issues);
                }
                yield ReportValueType.BOOLEAN;
            }
            case EQUAL, NOT_EQUAL -> {
                if (left == ReportValueType.ERROR || right == ReportValueType.ERROR) {
                    yield ReportValueType.ERROR;
                }
                if (left != ReportValueType.NULL && right != ReportValueType.NULL
                        && left != right) {
                    yield error("REPORT_FORMULA_TYPE_ERROR", "equality operands", location, issues);
                }
                yield ReportValueType.BOOLEAN;
            }
            case GREATER_THAN, GREATER_THAN_OR_EQUAL, LESS_THAN, LESS_THAN_OR_EQUAL -> {
                if (left != right || left == ReportValueType.BOOLEAN || left == ReportValueType.ERROR) {
                    yield error("REPORT_FORMULA_TYPE_ERROR", "comparable operands", location, issues);
                }
                yield ReportValueType.BOOLEAN;
            }
        };
    }

    private static ReportValueType datasetFieldType(
            TypingContext context,
            String datasetKey,
            String fieldKey,
            String errorCode,
            String location,
            List<ReportValidationIssue> issues
    ) {
        Map<String, ReportValueType> fields = context.datasetFields().get(datasetKey);
        if (fields == null || !fields.containsKey(fieldKey)) {
            return error(errorCode, datasetKey + "." + fieldKey, location, issues);
        }
        return fields.get(fieldKey);
    }

    private static String literalText(ReportExpression expression) {
        if (expression instanceof ReportExpression.Literal literal
                && literal.value() instanceof ReportScalar.TextValue text) {
            return text.value();
        }
        return null;
    }

    static ReportValueType metricType(DimensionValueType type) {
        return switch (type) {
            case STRING -> ReportValueType.TEXT;
            case BOOLEAN -> ReportValueType.BOOLEAN;
            case DATE -> ReportValueType.DATE;
            case DATETIME -> ReportValueType.DATETIME;
            case INTEGER, DECIMAL -> ReportValueType.NUMBER;
        };
    }

    private static ReportValueType error(
            String code,
            String message,
            String location,
            List<ReportValidationIssue> issues
    ) {
        issues.add(new ReportValidationIssue(code, message, location, List.of()));
        return ReportValueType.ERROR;
    }

    record TypingContext(
            Map<String, ReportValueType> cells,
            Map<String, ReportValueType> parameters,
            Map<String, Map<String, ReportValueType>> datasetFields,
            Map<ReportExpression.MetricRef, ReportMetricContract> metrics,
            String currentRegionKey,
            String currentDatasetKey,
            boolean inItemBand,
            ReportFunctionScope scope
    ) {
        TypingContext {
            cells = Map.copyOf(cells);
            parameters = Map.copyOf(parameters);
            datasetFields = Map.copyOf(datasetFields);
            metrics = Map.copyOf(metrics);
            Objects.requireNonNull(scope, "scope");
        }
    }
}
