package io.saasforge.expression.aviator.safev1;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

public final class SafeV1CanonicalEmitter {
    public String emit(SafeV1Ast ast) {
        return emitInspection(ast).source();
    }

    Emission emitInspection(SafeV1Ast ast) {
        Objects.requireNonNull(ast, "ast");
        LinkedHashSet<String> variablePaths = new LinkedHashSet<>();
        LinkedHashSet<String> functionNames = new LinkedHashSet<>();
        return new Emission(emit(ast, 0, false, variablePaths, functionNames),
                List.copyOf(variablePaths), List.copyOf(functionNames));
    }

    private String emit(
            SafeV1Ast ast,
            int parentPrecedence,
            boolean rightChild,
            LinkedHashSet<String> variablePaths,
            LinkedHashSet<String> functionNames) {
        return switch (ast) {
            case SafeV1Ast.BooleanLiteral literal -> Boolean.toString(literal.value());
            case SafeV1Ast.NullLiteral ignored -> "nil";
            case SafeV1Ast.NumberLiteral literal -> number(literal.value());
            case SafeV1Ast.StringLiteral literal -> string(literal.value());
            case SafeV1Ast.FieldPath fieldPath -> {
                variablePaths.add(fieldPath.value());
                yield fieldPath.value();
            }
            case SafeV1Ast.FunctionCall call -> {
                functionNames.add(call.name());
                List<String> arguments = new ArrayList<>();
                for (SafeV1Ast argument : call.arguments()) {
                    arguments.add(emit(argument, 0, false, variablePaths, functionNames));
                }
                yield call.name() + "(" + String.join(", ", arguments) + ")";
            }
            case SafeV1Ast.UnaryExpression expression -> parenthesizeIfNeeded(
                    expression.operator().source() + emit(expression.operand(), 5, true, variablePaths, functionNames),
                    5, parentPrecedence, rightChild, false);
            case SafeV1Ast.BinaryExpression expression -> binary(expression, parentPrecedence, rightChild,
                    variablePaths, functionNames);
        };
    }

    private String binary(
            SafeV1Ast.BinaryExpression expression,
            int parentPrecedence,
            boolean rightChild,
            LinkedHashSet<String> variablePaths,
            LinkedHashSet<String> functionNames) {
        int precedence = expression.operator().precedence();
        String source = emit(expression.left(), precedence, false, variablePaths, functionNames)
                + " " + expression.operator().source() + " "
                + emit(expression.right(), precedence, true, variablePaths, functionNames);
        boolean preserveRightAssociativity = rightChild && precedence == parentPrecedence;
        return parenthesizeIfNeeded(source, precedence, parentPrecedence, false, preserveRightAssociativity);
    }

    private String parenthesizeIfNeeded(
            String source,
            int precedence,
            int parentPrecedence,
            boolean rightChild,
            boolean preserveRightAssociativity) {
        if (precedence < parentPrecedence || preserveRightAssociativity) {
            return "(" + source + ")";
        }
        return source;
    }

    private static String number(BigDecimal value) {
        BigDecimal normalized = value.stripTrailingZeros();
        return normalized.signum() == 0 ? "0" : normalized.toPlainString();
    }

    private static String string(String value) {
        StringBuilder escaped = new StringBuilder("'");
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '\\' -> escaped.append("\\\\");
                case '\'' -> escaped.append("\\'");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (Character.isISOControl(character)) {
                        escaped.append(String.format("\\u%04x", (int) character));
                    } else {
                        escaped.append(character);
                    }
                }
            }
        }
        return escaped.append('\'').toString();
    }

    record Emission(String source, List<String> variablePaths, List<String> functionNames) {
    }
}
