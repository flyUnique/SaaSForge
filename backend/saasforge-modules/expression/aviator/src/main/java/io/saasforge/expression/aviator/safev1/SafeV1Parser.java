package io.saasforge.expression.aviator.safev1;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionValueType;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class SafeV1Parser {
    private final SafeV1TypeChecker typeChecker;
    private final SafeV1CanonicalEmitter emitter;

    public SafeV1Parser() {
        this(new SafeV1TypeChecker(), new SafeV1CanonicalEmitter());
    }

    SafeV1Parser(SafeV1TypeChecker typeChecker, SafeV1CanonicalEmitter emitter) {
        this.typeChecker = Objects.requireNonNull(typeChecker, "typeChecker");
        this.emitter = Objects.requireNonNull(emitter, "emitter");
    }

    public SafeV1Ast parse(String source, ExpressionHardLimits limits) {
        return parseInternal(source, limits).ast();
    }

    public SafeV1Inspection inspect(
            String source,
            ExpressionContextSchema schema,
            ExpressionPolicy policy) {
        Objects.requireNonNull(schema, "schema");
        Objects.requireNonNull(policy, "policy");
        ParseResult result = parseInternal(source, policy.hardLimits());
        ExpressionValueType resultType = typeChecker.check(result.ast(), schema, policy);
        SafeV1CanonicalEmitter.Emission emission = emitter.emitInspection(result.ast());
        return new SafeV1Inspection(emission.source(), resultType, emission.variablePaths(), emission.functionNames(),
                result.tokenCount(), result.metrics().nodes(), result.metrics().depth());
    }

    private static ParseResult parseInternal(String source, ExpressionHardLimits limits) {
        Objects.requireNonNull(limits, "limits");
        List<SafeV1Token> tokens = new SafeV1Lexer(Objects.requireNonNull(source, "source"), limits).tokenize();
        ParserState state = new ParserState(tokens);
        SafeV1Ast ast = state.expression();
        SafeV1Token end = state.current();
        state.expect(SafeV1TokenType.EOF);
        SafeV1Ast.Metrics metrics = SafeV1Ast.metrics(ast);
        if (metrics.nodes() > limits.astNodes() || metrics.depth() > limits.astDepth()) {
            throw SafeV1Lexer.failure(ExpressionErrorCode.EXPRESSION_COMPLEXITY_EXCEEDED,
                    "SAFE_V1 complexity limit is exceeded", end.line(), end.column());
        }
        return new ParseResult(ast, tokens.size() - 1, metrics);
    }

    private record ParseResult(SafeV1Ast ast, int tokenCount, SafeV1Ast.Metrics metrics) {
    }

    private static final class ParserState {
        private final List<SafeV1Token> tokens;
        private int cursor;

        private ParserState(List<SafeV1Token> tokens) {
            this.tokens = tokens;
        }

        private SafeV1Ast expression() {
            return orExpression();
        }

        private SafeV1Ast orExpression() {
            SafeV1Ast result = andExpression();
            while (match(SafeV1TokenType.OR)) {
                result = new SafeV1Ast.BinaryExpression(result, SafeV1Ast.BinaryOperator.OR, andExpression());
            }
            return result;
        }

        private SafeV1Ast andExpression() {
            SafeV1Ast result = equalityExpression();
            while (match(SafeV1TokenType.AND)) {
                result = new SafeV1Ast.BinaryExpression(result, SafeV1Ast.BinaryOperator.AND, equalityExpression());
            }
            return result;
        }

        private SafeV1Ast equalityExpression() {
            SafeV1Ast result = comparisonExpression();
            while (true) {
                if (match(SafeV1TokenType.EQUAL)) {
                    result = new SafeV1Ast.BinaryExpression(result, SafeV1Ast.BinaryOperator.EQUAL, comparisonExpression());
                } else if (match(SafeV1TokenType.NOT_EQUAL)) {
                    result = new SafeV1Ast.BinaryExpression(result, SafeV1Ast.BinaryOperator.NOT_EQUAL,
                            comparisonExpression());
                } else {
                    return result;
                }
            }
        }

        private SafeV1Ast comparisonExpression() {
            SafeV1Ast left = unaryExpression();
            if (match(SafeV1TokenType.GREATER)) {
                return binary(left, SafeV1Ast.BinaryOperator.GREATER);
            }
            if (match(SafeV1TokenType.GREATER_OR_EQUAL)) {
                return binary(left, SafeV1Ast.BinaryOperator.GREATER_OR_EQUAL);
            }
            if (match(SafeV1TokenType.LESS)) {
                return binary(left, SafeV1Ast.BinaryOperator.LESS);
            }
            if (match(SafeV1TokenType.LESS_OR_EQUAL)) {
                return binary(left, SafeV1Ast.BinaryOperator.LESS_OR_EQUAL);
            }
            return left;
        }

        private SafeV1Ast binary(SafeV1Ast left, SafeV1Ast.BinaryOperator operator) {
            return new SafeV1Ast.BinaryExpression(left, operator, unaryExpression());
        }

        private SafeV1Ast unaryExpression() {
            if (match(SafeV1TokenType.NOT)) {
                return new SafeV1Ast.UnaryExpression(SafeV1Ast.UnaryOperator.NOT, unaryExpression());
            }
            return primary();
        }

        private SafeV1Ast primary() {
            if (match(SafeV1TokenType.BOOLEAN)) {
                return new SafeV1Ast.BooleanLiteral(Boolean.parseBoolean(previous().lexeme()));
            }
            if (match(SafeV1TokenType.NULL)) {
                return new SafeV1Ast.NullLiteral();
            }
            if (match(SafeV1TokenType.NUMBER)) {
                return new SafeV1Ast.NumberLiteral(new BigDecimal(previous().lexeme()));
            }
            if (match(SafeV1TokenType.STRING)) {
                return new SafeV1Ast.StringLiteral(previous().lexeme());
            }
            if (match(SafeV1TokenType.IDENTIFIER)) {
                return identifierPrimary(previous());
            }
            if (match(SafeV1TokenType.LEFT_PAREN)) {
                SafeV1Ast nested = expression();
                expect(SafeV1TokenType.RIGHT_PAREN);
                return nested;
            }
            throw syntax(current());
        }

        private SafeV1Ast identifierPrimary(SafeV1Token identifier) {
            if (match(SafeV1TokenType.LEFT_PAREN)) {
                List<SafeV1Ast> arguments = new ArrayList<>();
                if (!check(SafeV1TokenType.RIGHT_PAREN)) {
                    do {
                        arguments.add(expression());
                    } while (match(SafeV1TokenType.COMMA));
                }
                expect(SafeV1TokenType.RIGHT_PAREN);
                return new SafeV1Ast.FunctionCall(identifier.lexeme(), arguments);
            }
            if (!match(SafeV1TokenType.DOT)) {
                throw syntax(identifier);
            }
            StringBuilder path = new StringBuilder(identifier.lexeme());
            do {
                SafeV1Token segment = expect(SafeV1TokenType.IDENTIFIER);
                path.append('.').append(segment.lexeme());
            } while (match(SafeV1TokenType.DOT));
            return new SafeV1Ast.FieldPath(path.toString());
        }

        private boolean match(SafeV1TokenType expected) {
            if (!check(expected)) {
                return false;
            }
            cursor++;
            return true;
        }

        private SafeV1Token expect(SafeV1TokenType expected) {
            if (!check(expected)) {
                throw syntax(current());
            }
            return tokens.get(cursor++);
        }

        private boolean check(SafeV1TokenType expected) {
            return current().type() == expected;
        }

        private SafeV1Token previous() {
            return tokens.get(cursor - 1);
        }

        private SafeV1Token current() {
            return tokens.get(cursor);
        }

        private static RuntimeException syntax(SafeV1Token token) {
            return SafeV1Lexer.failure(ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID,
                    "SAFE_V1 syntax is invalid", token.line(), token.column());
        }
    }
}
