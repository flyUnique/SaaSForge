package io.saasforge.expression.aviator.safev1;

import io.saasforge.expression.schema.ExpressionValueType;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

public sealed interface SafeV1Ast permits SafeV1Ast.BooleanLiteral, SafeV1Ast.NullLiteral,
        SafeV1Ast.NumberLiteral, SafeV1Ast.StringLiteral, SafeV1Ast.FieldPath,
        SafeV1Ast.FunctionCall, SafeV1Ast.UnaryExpression, SafeV1Ast.BinaryExpression {

    record BooleanLiteral(boolean value) implements SafeV1Ast {
    }

    record NullLiteral() implements SafeV1Ast {
    }

    record NumberLiteral(BigDecimal value) implements SafeV1Ast {
        public NumberLiteral {
            Objects.requireNonNull(value, "value");
        }
    }

    record StringLiteral(String value) implements SafeV1Ast {
        public StringLiteral {
            Objects.requireNonNull(value, "value");
        }
    }

    record FieldPath(String value) implements SafeV1Ast {
        public FieldPath {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("value is required");
            }
        }
    }

    record FunctionCall(String name, List<SafeV1Ast> arguments) implements SafeV1Ast {
        public FunctionCall {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("name is required");
            }
            arguments = List.copyOf(Objects.requireNonNull(arguments, "arguments"));
        }
    }

    record UnaryExpression(UnaryOperator operator, SafeV1Ast operand) implements SafeV1Ast {
        public UnaryExpression {
            Objects.requireNonNull(operator, "operator");
            Objects.requireNonNull(operand, "operand");
        }
    }

    record BinaryExpression(SafeV1Ast left, BinaryOperator operator, SafeV1Ast right) implements SafeV1Ast {
        public BinaryExpression {
            Objects.requireNonNull(left, "left");
            Objects.requireNonNull(operator, "operator");
            Objects.requireNonNull(right, "right");
        }
    }

    enum UnaryOperator {
        NOT("!");

        private final String source;

        UnaryOperator(String source) {
            this.source = source;
        }

        String source() {
            return source;
        }
    }

    enum BinaryOperator {
        OR("||", 1),
        AND("&&", 2),
        EQUAL("==", 3),
        NOT_EQUAL("!=", 3),
        GREATER(">", 4),
        GREATER_OR_EQUAL(">=", 4),
        LESS("<", 4),
        LESS_OR_EQUAL("<=", 4);

        private final String source;
        private final int precedence;

        BinaryOperator(String source, int precedence) {
            this.source = source;
            this.precedence = precedence;
        }

        String source() {
            return source;
        }

        int precedence() {
            return precedence;
        }
    }

    static Metrics metrics(SafeV1Ast ast) {
        return switch (ast) {
            case BooleanLiteral ignored -> new Metrics(1, 1);
            case NullLiteral ignored -> new Metrics(1, 1);
            case NumberLiteral ignored -> new Metrics(1, 1);
            case StringLiteral ignored -> new Metrics(1, 1);
            case FieldPath ignored -> new Metrics(1, 1);
            case FunctionCall call -> aggregate(call.arguments());
            case UnaryExpression expression -> wrap(metrics(expression.operand()));
            case BinaryExpression expression -> combine(metrics(expression.left()), metrics(expression.right()));
        };
    }

    private static Metrics aggregate(List<SafeV1Ast> children) {
        int nodes = 1;
        int depth = 1;
        for (SafeV1Ast child : children) {
            Metrics metrics = metrics(child);
            nodes += metrics.nodes();
            depth = Math.max(depth, metrics.depth() + 1);
        }
        return new Metrics(nodes, depth);
    }

    private static Metrics wrap(Metrics child) {
        return new Metrics(child.nodes() + 1, child.depth() + 1);
    }

    private static Metrics combine(Metrics left, Metrics right) {
        return new Metrics(left.nodes() + right.nodes() + 1, Math.max(left.depth(), right.depth()) + 1);
    }

    record Metrics(int nodes, int depth) {
    }
}
