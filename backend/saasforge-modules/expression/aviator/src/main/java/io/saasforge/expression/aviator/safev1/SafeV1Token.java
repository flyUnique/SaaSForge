package io.saasforge.expression.aviator.safev1;

import java.util.Objects;

record SafeV1Token(SafeV1TokenType type, String lexeme, int line, int column) {
    SafeV1Token {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(lexeme, "lexeme");
        if (line < 1 || column < 1) {
            throw new IllegalArgumentException("line and column must be positive");
        }
    }
}
