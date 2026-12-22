package io.saasforge.reporting.domain.formula;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class ReportExpressionEvaluator {
    private static final MathContext MATH_CONTEXT = MathContext.DECIMAL128;

    private final ReportFunctionRegistry registry;

    public ReportExpressionEvaluator(ReportFunctionRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    public ReportScalar evaluate(ReportExpression expression, ReportEvaluationContext context) {
        try {
            return evaluateUnchecked(Objects.requireNonNull(expression, "expression"),
                    Objects.requireNonNull(context, "context"));
        } catch (ReportFormulaException | ArithmeticException | DateTimeException | IllegalArgumentException exception) {
            return new ReportScalar.ErrorValue(ReportFormulaException.TYPE_ERROR, exception.getMessage());
        }
    }

    private ReportScalar evaluateUnchecked(ReportExpression expression, ReportEvaluationContext context) {
        return switch (expression) {
            case ReportExpression.Literal literal -> literal.value();
            case ReportExpression.ParameterRef parameter -> context.parameters().getOrDefault(parameter.parameterKey(), ReportScalar.nullValue());
            case ReportExpression.CellRef cell -> context.cells().getOrDefault(cell.cellKey(), ReportScalar.nullValue());
            case ReportExpression.RowFieldRef field -> context.currentRow().values().getOrDefault(field.fieldKey(), ReportScalar.nullValue());
            case ReportExpression.NodeRef node -> resolveNode(node, context);
            case ReportExpression.IndexedLookup lookup -> evaluateIndexedLookup(lookup, context);
            case ReportExpression.Unary unary -> evaluateUnary(unary, context);
            case ReportExpression.Binary binary -> evaluateBinary(binary, context);
            case ReportExpression.Conditional conditional -> evaluateConditional(conditional, context);
            case ReportExpression.FunctionCall call -> evaluateFunction(call, context);
            case ReportExpression.Aggregate ignored -> throw new ReportFormulaException("expression must be compiled into a plan node");
            case ReportExpression.Lookup ignored -> throw new ReportFormulaException("expression must be compiled into a plan node");
            case ReportExpression.MetricRef ignored -> throw new ReportFormulaException("expression must be compiled into a plan node");
            case ReportExpression.DatasetFieldRef ignored -> throw new ReportFormulaException("expression must be compiled into a plan node");
        };
    }

    private ReportScalar resolveNode(ReportExpression.NodeRef node, ReportEvaluationContext context) {
        ReportScalar value = context.nodeValues().get(node.nodeKey());
        if (value == null) throw new ReportFormulaException("missing scalar node value: " + node.nodeKey());
        return value;
    }

    private ReportScalar evaluateIndexedLookup(ReportExpression.IndexedLookup lookup, ReportEvaluationContext context) {
        ReportScalar key = evaluateUnchecked(lookup.key(), context);
        if (isError(key)) return key;
        if (isNull(key)) return defaultOrNull(lookup.defaultValue(), context);
        ReportScalar result = context.lookupResolver().resolve(lookup.indexKey(), key);
        if (result == null || isNull(result)) return defaultOrNull(lookup.defaultValue(), context);
        return result;
    }

    private ReportScalar defaultOrNull(ReportExpression defaultValue, ReportEvaluationContext context) {
        return defaultValue == null ? ReportScalar.nullValue() : evaluateUnchecked(defaultValue, context);
    }

    private ReportScalar evaluateUnary(ReportExpression.Unary unary, ReportEvaluationContext context) {
        ReportScalar operand = evaluateUnchecked(unary.operand(), context);
        if (isErrorOrNull(operand)) return operand;
        return switch (unary.operator()) {
            case NEGATE -> new ReportScalar.NumberValue(number(operand).negate(MATH_CONTEXT));
            case NOT -> new ReportScalar.BooleanValue(!bool(operand));
        };
    }

    private ReportScalar evaluateBinary(ReportExpression.Binary binary, ReportEvaluationContext context) {
        ReportScalar left = evaluateUnchecked(binary.left(), context);
        if (isError(left)) return left;
        if (binary.operator() == ReportBinaryOperator.AND && left instanceof ReportScalar.BooleanValue value && !value.value()) {
            return ReportScalar.bool(false);
        }
        if (binary.operator() == ReportBinaryOperator.OR && left instanceof ReportScalar.BooleanValue value && value.value()) {
            return ReportScalar.bool(true);
        }
        ReportScalar right = evaluateUnchecked(binary.right(), context);
        if (isError(right)) return right;
        if (isNull(left) || isNull(right)) return ReportScalar.nullValue();
        return switch (binary.operator()) {
            case ADD -> new ReportScalar.NumberValue(number(left).add(number(right), MATH_CONTEXT));
            case SUBTRACT -> new ReportScalar.NumberValue(number(left).subtract(number(right), MATH_CONTEXT));
            case MULTIPLY -> new ReportScalar.NumberValue(number(left).multiply(number(right), MATH_CONTEXT));
            case DIVIDE -> new ReportScalar.NumberValue(number(left).divide(number(right), MATH_CONTEXT));
            case MODULO -> new ReportScalar.NumberValue(number(left).remainder(number(right), MATH_CONTEXT));
            case EQUAL -> new ReportScalar.BooleanValue(compare(left, right) == 0);
            case NOT_EQUAL -> new ReportScalar.BooleanValue(compare(left, right) != 0);
            case GREATER_THAN -> new ReportScalar.BooleanValue(compare(left, right) > 0);
            case GREATER_THAN_OR_EQUAL -> new ReportScalar.BooleanValue(compare(left, right) >= 0);
            case LESS_THAN -> new ReportScalar.BooleanValue(compare(left, right) < 0);
            case LESS_THAN_OR_EQUAL -> new ReportScalar.BooleanValue(compare(left, right) <= 0);
            case AND -> new ReportScalar.BooleanValue(bool(left) && bool(right));
            case OR -> new ReportScalar.BooleanValue(bool(left) || bool(right));
        };
    }

    private ReportScalar evaluateConditional(ReportExpression.Conditional conditional, ReportEvaluationContext context) {
        ReportScalar condition = evaluateUnchecked(conditional.condition(), context);
        if (isErrorOrNull(condition)) return condition;
        return evaluateUnchecked(bool(condition) ? conditional.whenTrue() : conditional.whenFalse(), context);
    }

    private ReportScalar evaluateFunction(ReportExpression.FunctionCall call, ReportEvaluationContext context) {
        ReportFunction function = requireCallableFunction(call.functionKey(), call.arguments().size());
        return switch (call.functionKey()) {
            case "IF" -> evaluateIf(call.arguments(), context);
            case "COALESCE" -> evaluateCoalesce(call.arguments(), context);
            case "AND" -> evaluateAnd(call.arguments(), context);
            case "OR" -> evaluateOr(call.arguments(), context);
            case "NULLIF" -> evaluateNullIf(call.arguments(), context);
            case "IS_NULL" -> evaluateIsNull(call.arguments(), context);
            case "IS_ERROR" -> evaluateIsError(call.arguments(), context);
            default -> evaluateRegisteredFunction(function, call, context);
        };
    }

    private ReportScalar evaluateIf(List<ReportExpression> arguments, ReportEvaluationContext context) {
        requireArity("IF", arguments, 3, 3);
        ReportScalar condition = evaluateUnchecked(arguments.getFirst(), context);
        if (isErrorOrNull(condition)) return condition;
        return evaluateUnchecked(bool(condition) ? arguments.get(1) : arguments.get(2), context);
    }

    private ReportScalar evaluateCoalesce(List<ReportExpression> arguments, ReportEvaluationContext context) {
        requireArity("COALESCE", arguments, 1, Integer.MAX_VALUE);
        for (ReportExpression argument : arguments) {
            ReportScalar value = evaluateUnchecked(argument, context);
            if (isError(value) || !isNull(value)) return value;
        }
        return ReportScalar.nullValue();
    }

    private ReportScalar evaluateAnd(List<ReportExpression> arguments, ReportEvaluationContext context) {
        requireArity("AND", arguments, 1, Integer.MAX_VALUE);
        boolean foundNull = false;
        for (ReportExpression argument : arguments) {
            ReportScalar value = evaluateUnchecked(argument, context);
            if (isError(value)) return value;
            if (isNull(value)) { foundNull = true; continue; }
            if (!bool(value)) return ReportScalar.bool(false);
        }
        return foundNull ? ReportScalar.nullValue() : ReportScalar.bool(true);
    }

    private ReportScalar evaluateOr(List<ReportExpression> arguments, ReportEvaluationContext context) {
        requireArity("OR", arguments, 1, Integer.MAX_VALUE);
        boolean foundNull = false;
        for (ReportExpression argument : arguments) {
            ReportScalar value = evaluateUnchecked(argument, context);
            if (isError(value)) return value;
            if (isNull(value)) { foundNull = true; continue; }
            if (bool(value)) return ReportScalar.bool(true);
        }
        return foundNull ? ReportScalar.nullValue() : ReportScalar.bool(false);
    }

    private ReportScalar evaluateNullIf(List<ReportExpression> arguments, ReportEvaluationContext context) {
        requireArity("NULLIF", arguments, 2, 2);
        ReportScalar left = evaluateUnchecked(arguments.getFirst(), context);
        if (isError(left)) return left;
        ReportScalar right = evaluateUnchecked(arguments.get(1), context);
        if (isError(right)) return right;
        if (isNull(left) || isNull(right)) return left;
        return compare(left, right) == 0 ? ReportScalar.nullValue() : left;
    }

    private ReportScalar evaluateIsNull(List<ReportExpression> arguments, ReportEvaluationContext context) {
        requireArity("IS_NULL", arguments, 1, 1);
        ReportScalar value = evaluateUnchecked(arguments.getFirst(), context);
        if (isError(value)) return value;
        return ReportScalar.bool(isNull(value));
    }

    private ReportScalar evaluateIsError(List<ReportExpression> arguments, ReportEvaluationContext context) {
        requireArity("IS_ERROR", arguments, 1, 1);
        try {
            return ReportScalar.bool(isError(evaluateUnchecked(arguments.getFirst(), context)));
        } catch (ReportFormulaException | ArithmeticException | DateTimeException | IllegalArgumentException exception) {
            return ReportScalar.bool(true);
        }
    }

    private ReportScalar evaluateRegisteredFunction(ReportFunction function, ReportExpression.FunctionCall call,
                                                    ReportEvaluationContext context) {
        List<ReportScalar> arguments = new ArrayList<>();
        for (ReportExpression argument : call.arguments()) {
            ReportScalar value = evaluateUnchecked(argument, context);
            if (isError(value)) return value;
            if (isNull(value)) return value;
            arguments.add(value);
        }
        requireArgumentTypes(call.functionKey(), arguments, function.signature());
        return function.evaluate(List.copyOf(arguments), context);
    }

    private ReportFunction requireCallableFunction(String functionKey, int argumentCount) {
        ReportFunction function = registry.require(functionKey);
        if (function.kind() == ReportFunctionKind.AGGREGATE || function.kind() == ReportFunctionKind.LOOKUP) {
            throw new ReportFormulaException("function must be compiled into a plan node");
        }
        requireSignature(functionKey, argumentCount, function.signature());
        return function;
    }

    private static void requireSignature(String functionKey, int argumentCount, ReportFunctionSignature signature) {
        if (!signature.acceptsArgumentCount(argumentCount)) {
            throw new ReportFormulaException(functionKey + " has an invalid argument count");
        }
    }

    private static void requireArgumentTypes(String functionKey, List<ReportScalar> arguments,
                                             ReportFunctionSignature signature) {
        if (!signature.acceptsArgumentTypes(arguments.stream().map(ReportScalar::type).toList())) {
            throw new ReportFormulaException(functionKey + " has invalid argument types");
        }
    }

    private static void requireArity(String function, List<?> arguments, int minimum, int maximum) {
        if (arguments.size() < minimum || arguments.size() > maximum) {
            throw new ReportFormulaException(function + " has an invalid argument count");
        }
    }

    private static boolean isNull(ReportScalar value) { return value instanceof ReportScalar.NullValue; }
    private static boolean isError(ReportScalar value) { return value instanceof ReportScalar.ErrorValue; }
    private static boolean isErrorOrNull(ReportScalar value) { return isError(value) || isNull(value); }
    private static BigDecimal number(ReportScalar value) {
        if (value instanceof ReportScalar.NumberValue number) return number.value();
        throw new ReportFormulaException("number value required");
    }
    private static boolean bool(ReportScalar value) {
        if (value instanceof ReportScalar.BooleanValue bool) return bool.value();
        throw new ReportFormulaException("boolean value required");
    }
    private static int compare(ReportScalar left, ReportScalar right) {
        if (left instanceof ReportScalar.NumberValue leftNumber && right instanceof ReportScalar.NumberValue rightNumber) {
            return leftNumber.value().compareTo(rightNumber.value());
        }
        if (left.type() != right.type()) throw new ReportFormulaException("comparison values must have matching types");
        return switch (left) {
            case ReportScalar.TextValue leftText -> leftText.value().compareTo(((ReportScalar.TextValue) right).value());
            case ReportScalar.BooleanValue leftBoolean -> leftBoolean.value().compareTo(((ReportScalar.BooleanValue) right).value());
            case ReportScalar.DateValue leftDate -> leftDate.value().compareTo(((ReportScalar.DateValue) right).value());
            case ReportScalar.DateTimeValue leftDateTime -> leftDateTime.value().compareTo(((ReportScalar.DateTimeValue) right).value());
            default -> throw new ReportFormulaException("values cannot be compared");
        };
    }
}
