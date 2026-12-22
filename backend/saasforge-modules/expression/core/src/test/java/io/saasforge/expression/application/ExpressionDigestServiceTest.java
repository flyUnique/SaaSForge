package io.saasforge.expression.application;

import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpressionDigestServiceTest {
    private final ExpressionDigestService digests = new ExpressionDigestService();

    @Test
    void canonicalDigestIsMapOrderIndependentButSchemaAndPolicySensitive() {
        String first = digests.sha256(Map.of("b", 2, "a", new BigDecimal("1.00")));
        String reordered = digests.sha256(new LinkedHashMap<>(Map.of("a", new BigDecimal("1.0"), "b", 2)));

        assertThat(first).isEqualTo(reordered).startsWith("sha256:");
        assertThat(digests.contextSchemaDigest(schema(false)))
                .isNotEqualTo(digests.contextSchemaDigest(schema(true)));
        assertThat(digests.policyDigest(policy(Set.of("include"))))
                .isNotEqualTo(digests.policyDigest(policy(Set.of("contains"))));
    }

    @Test
    void rejectsNumbersWhoseExpandedCanonicalFormExceedsTheSafetyBound() {
        assertThatThrownBy(() -> digests.canonicalJson(new BigDecimal("1E+100000")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnpairedSurrogatesInsteadOfHashingReplacementBytes() {
        assertThatThrownBy(() -> digests.sha256("\uD800"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnknownNumberClassesWithoutExecutingTheirMethods() {
        AtomicBoolean invoked = new AtomicBoolean();
        Number hostile = new Number() {
            @Override
            public int intValue() {
                return signal();
            }

            @Override
            public long longValue() {
                return signal();
            }

            @Override
            public float floatValue() {
                return signal();
            }

            @Override
            public double doubleValue() {
                return signal();
            }

            @Override
            public String toString() {
                signal();
                return "0";
            }

            private int signal() {
                invoked.set(true);
                throw new AssertionError("Hostile Number method must not be invoked");
            }
        };

        assertThatThrownBy(() -> digests.canonicalJson(hostile))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only known immutable JSON numbers can be canonicalized");
        assertThat(invoked).isFalse();
    }

    private static ExpressionContextSchema schema(boolean nullable) {
        return new ExpressionContextSchema("1", List.of(
                new ExpressionSchemaField(
                        "input.amount", ExpressionValueType.NUMBER, null,
                        nullable, true, "INTERNAL")));
    }

    private static ExpressionPolicy policy(Set<String> functions) {
        return new ExpressionPolicy(
                "AVIATOR_SAFE_V1",
                ExpressionTrustLevel.UNTRUSTED_AUTHOR,
                Set.of("input", "workflow", "variables", "evaluation"),
                functions,
                ExpressionHardLimits.defaults());
    }
}
