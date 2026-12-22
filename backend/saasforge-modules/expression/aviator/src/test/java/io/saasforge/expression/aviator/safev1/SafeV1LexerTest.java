package io.saasforge.expression.aviator.safev1;

import io.saasforge.expression.policy.ExpressionHardLimits;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class SafeV1LexerTest {

    @ParameterizedTest(name = "tracks {0} from its first column")
    @MethodSource("twoCharacterOperators")
    void tracksTwoCharacterOperatorsFromTheirExactStartColumn(
            String lexeme,
            SafeV1TokenType type) {
        SafeV1Token token = new SafeV1Lexer(
                "true\n  " + lexeme + " false",
                ExpressionHardLimits.defaults())
                .tokenize().stream()
                .filter(candidate -> candidate.type() == type)
                .findFirst()
                .orElseThrow();

        assertThat(token.lexeme()).isEqualTo(lexeme);
        assertThat(token.line()).isEqualTo(2);
        assertThat(token.column()).isEqualTo(3);
    }

    @Test
    void lexesNegativeIntegersAndDecimalsAsSingleNumberTokens() {
        var tokens = new SafeV1Lexer(
                "input.amount == -1 && input.amount >= -1.2300",
                ExpressionHardLimits.defaults())
                .tokenize();

        assertThat(tokens)
                .filteredOn(token -> token.type() == SafeV1TokenType.NUMBER)
                .extracting(SafeV1Token::lexeme)
                .containsExactly("-1", "-1.2300");
    }

    @Test
    void tracksNegativeNumberFromItsSignOnLaterLine() {
        SafeV1Token token = new SafeV1Lexer(
                "true\n  -1.2300 == 0",
                ExpressionHardLimits.defaults())
                .tokenize().stream()
                .filter(candidate -> candidate.type() == SafeV1TokenType.NUMBER)
                .findFirst()
                .orElseThrow();

        assertThat(token.lexeme()).isEqualTo("-1.2300");
        assertThat(token.line()).isEqualTo(2);
        assertThat(token.column()).isEqualTo(3);
    }

    private static Stream<Arguments> twoCharacterOperators() {
        return Stream.of(
                Arguments.of("!=", SafeV1TokenType.NOT_EQUAL),
                Arguments.of(">=", SafeV1TokenType.GREATER_OR_EQUAL),
                Arguments.of("<=", SafeV1TokenType.LESS_OR_EQUAL));
    }
}
