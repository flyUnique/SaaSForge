package io.saasforge.expression.aviator.safev1;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class SafeV1TypeChecker {
    public ExpressionValueType check(
            SafeV1Ast ast,
            ExpressionContextSchema schema,
            ExpressionPolicy policy) {
        Objects.requireNonNull(ast, "ast");
        Objects.requireNonNull(schema, "schema");
        Objects.requireNonNull(policy, "policy");
        if (!"AVIATOR_SAFE_V1".equals(policy.securityProfileVersion())) {
            throw failure(ExpressionErrorCode.EXPRESSION_POLICY_REJECTED, "SAFE_V1 policy is required");
        }
        Map<String, ExpressionSchemaField> fields = new HashMap<>();
        for (ExpressionSchemaField field : schema.fields()) {
            fields.put(field.path(), field);
        }
        CheckedType result = check(ast, fields, policy);
        if (result.type() != ExpressionValueType.BOOLEAN || result.nullable()) {
            throw failure(ExpressionErrorCode.EXPRESSION_TYPE_MISMATCH,
                    "SAFE_V1 expression result must be BOOLEAN");
        }
        return result.type();
    }

    private CheckedType check(
            SafeV1Ast ast,
            Map<String, ExpressionSchemaField> fields,
            ExpressionPolicy policy) {
        return switch (ast) {
            case SafeV1Ast.BooleanLiteral ignored -> CheckedType.notNull(ExpressionValueType.BOOLEAN);
            case SafeV1Ast.NullLiteral ignored -> new CheckedType(ExpressionValueType.NULL, null, true);
            case SafeV1Ast.NumberLiteral ignored -> CheckedType.notNull(ExpressionValueType.NUMBER);
            case SafeV1Ast.StringLiteral ignored -> CheckedType.notNull(ExpressionValueType.STRING);
            case SafeV1Ast.FieldPath fieldPath -> field(fieldPath, fields, policy);
            case SafeV1Ast.FunctionCall call -> function(call, fields, policy);
            case SafeV1Ast.UnaryExpression expression -> unary(expression, fields, policy);
            case SafeV1Ast.BinaryExpression expression -> binary(expression, fields, policy);
        };
    }

    private CheckedType field(
            SafeV1Ast.FieldPath fieldPath,
            Map<String, ExpressionSchemaField> fields,
            ExpressionPolicy policy) {
        String value = fieldPath.value();
        String root = value.substring(0, value.indexOf('.'));
        if (!policy.allowedVariableRoots().contains(root)) {
            throw failure(ExpressionErrorCode.EXPRESSION_REFERENCE_INVALID, "SAFE_V1 reference is invalid");
        }
        ExpressionSchemaField field = fields.get(value);
        if (field == null) {
            throw failure(ExpressionErrorCode.EXPRESSION_REFERENCE_INVALID, "SAFE_V1 reference is invalid");
        }
        return new CheckedType(
                field.type(), field.elementType(), field.nullable() || !field.required());
    }

    private CheckedType function(
            SafeV1Ast.FunctionCall call,
            Map<String, ExpressionSchemaField> fields,
            ExpressionPolicy policy) {
        if (!policy.allowedFunctions().contains(call.name())) {
            throw failure(ExpressionErrorCode.EXPRESSION_FUNCTION_FORBIDDEN, "SAFE_V1 function is forbidden");
        }
        List<CheckedType> arguments = call.arguments().stream().map(argument -> check(argument, fields, policy)).toList();
        return switch (call.name()) {
            case "include" -> include(arguments);
            case "contains" -> contains(arguments);
            case "exists" -> exists(arguments);
            default -> throw failure(ExpressionErrorCode.EXPRESSION_FUNCTION_FORBIDDEN,
                    "SAFE_V1 function is forbidden");
        };
    }

    private CheckedType unary(
            SafeV1Ast.UnaryExpression expression,
            Map<String, ExpressionSchemaField> fields,
            ExpressionPolicy policy) {
        CheckedType operand = check(expression.operand(), fields, policy);
        require(operand.type() == ExpressionValueType.BOOLEAN && !operand.nullable());
        return CheckedType.notNull(ExpressionValueType.BOOLEAN);
    }

    private CheckedType binary(
            SafeV1Ast.BinaryExpression expression,
            Map<String, ExpressionSchemaField> fields,
            ExpressionPolicy policy) {
        CheckedType left = check(expression.left(), fields, policy);
        CheckedType right = check(expression.right(), fields, policy);
        return switch (expression.operator()) {
            case AND, OR -> logical(left, right);
            case EQUAL, NOT_EQUAL -> equality(left, right);
            case GREATER, GREATER_OR_EQUAL, LESS, LESS_OR_EQUAL -> comparison(left, right);
        };
    }

    private CheckedType include(List<CheckedType> arguments) {
        require(arguments.size() == 2 && arguments.get(0).type() == ExpressionValueType.LIST
                && !arguments.get(0).nullable() && arguments.get(1).type() != ExpressionValueType.NULL
                && !arguments.get(1).nullable()
                && arguments.get(0).elementType() == arguments.get(1).type());
        return CheckedType.notNull(ExpressionValueType.BOOLEAN);
    }

    private CheckedType contains(List<CheckedType> arguments) {
        require(arguments.size() == 2 && arguments.stream().allMatch(argument -> argument.type() == ExpressionValueType.STRING
                && !argument.nullable()));
        return CheckedType.notNull(ExpressionValueType.BOOLEAN);
    }

    private CheckedType exists(List<CheckedType> arguments) {
        require(arguments.size() == 1 && arguments.getFirst().type() != ExpressionValueType.NULL);
        return CheckedType.notNull(ExpressionValueType.BOOLEAN);
    }

    private CheckedType logical(CheckedType left, CheckedType right) {
        require(left.type() == ExpressionValueType.BOOLEAN && !left.nullable()
                && right.type() == ExpressionValueType.BOOLEAN && !right.nullable());
        return CheckedType.notNull(ExpressionValueType.BOOLEAN);
    }

    private CheckedType equality(CheckedType left, CheckedType right) {
        if (left.type() == ExpressionValueType.NULL) {
            require(right.nullable() && right.type() != ExpressionValueType.NULL);
        } else if (right.type() == ExpressionValueType.NULL) {
            require(left.nullable());
        } else {
            require(left.type() == right.type()
                    && left.elementType() == right.elementType()
                    && !left.nullable() && !right.nullable());
        }
        return CheckedType.notNull(ExpressionValueType.BOOLEAN);
    }

    private CheckedType comparison(CheckedType left, CheckedType right) {
        require(!left.nullable() && !right.nullable() && left.type() == right.type()
                && (left.type() == ExpressionValueType.NUMBER || left.type() == ExpressionValueType.STRING));
        return CheckedType.notNull(ExpressionValueType.BOOLEAN);
    }

    private static void require(boolean condition) {
        if (!condition) {
            throw failure(ExpressionErrorCode.EXPRESSION_TYPE_MISMATCH, "SAFE_V1 types are incompatible");
        }
    }

    private static ExpressionException failure(ExpressionErrorCode code, String message) {
        return ExpressionException.safe(code, message,
                List.of(new io.saasforge.expression.error.ExpressionDiagnostic(code.name(), "/source", 1, 1, code)));
    }

    private record CheckedType(
            ExpressionValueType type,
            ExpressionValueType elementType,
            boolean nullable) {
        private static CheckedType notNull(ExpressionValueType type) {
            return new CheckedType(type, null, false);
        }
    }
}
