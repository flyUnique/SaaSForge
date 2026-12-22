package io.saasforge.expression.aviator.safev1;

import io.saasforge.expression.error.ExpressionErrorCode;
import org.junit.jupiter.api.Test;

import static io.saasforge.expression.aviator.safev1.SafeV1TestFixtures.assertRejected;
import static io.saasforge.expression.aviator.safev1.SafeV1TestFixtures.orChain;

class SafeV1ComplexityTest {
    private final SafeV1Parser parser = new SafeV1Parser();

    @Test
    void enforcesUtf8TokenAstAndDepthLimitsBeforeAviatorCompilation() {
        assertRejected("!".repeat(33) + "true", ExpressionErrorCode.EXPRESSION_COMPLEXITY_EXCEEDED);
        assertRejected(orChain(513), ExpressionErrorCode.EXPRESSION_COMPLEXITY_EXCEEDED);
        assertRejected("'" + "a".repeat(8193) + "' == ''",
                ExpressionErrorCode.EXPRESSION_COMPLEXITY_EXCEEDED);
        assertRejected(" ".repeat(4096) + "true", ExpressionErrorCode.EXPRESSION_COMPLEXITY_EXCEEDED);
    }

    private void assertRejected(String source, ExpressionErrorCode code) {
        SafeV1TestFixtures.assertRejected(parser, source, code);
    }
}
