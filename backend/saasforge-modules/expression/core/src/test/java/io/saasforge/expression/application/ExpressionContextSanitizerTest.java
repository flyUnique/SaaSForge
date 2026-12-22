package io.saasforge.expression.application;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.net.URL;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpressionContextSanitizerTest {
    private final ExpressionContextSanitizer sanitizer = new ExpressionContextSanitizer();

    @Test
    void exposesTheExistingStrictLimitConstructorWithoutChangingDefaults() throws Exception {
        assertThat(Modifier.isPublic(ExpressionContextSanitizer.class.getDeclaredConstructor(
                ExpressionHardLimits.class, ExpressionDigestService.class).getModifiers())).isTrue();
        ExpressionHardLimits defaults = ExpressionHardLimits.defaults();
        ExpressionHardLimits strict = new ExpressionHardLimits(defaults.sourceBytes(), defaults.tokenCount(),
                defaults.astNodes(), defaults.astDepth(), 32, defaults.contextDepth(), defaults.collectionEntries(),
                3, defaults.aviatorLoopCount(), defaults.aviatorTimeout(), defaults.evaluationDeadline(),
                defaults.compileDeadline());
        ExpressionContextSchema empty = new ExpressionContextSchema("1", List.of());
        assertThatThrownBy(() -> new ExpressionContextSanitizer(strict, new ExpressionDigestService())
                .sanitize(Map.of("value", "four"), empty))
                .isInstanceOf(ExpressionException.class)
                .extracting(failure -> ((ExpressionException) failure).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_INPUT_LIMIT_EXCEEDED);
        assertThat(sanitizer.sanitize(Map.of("value", "four", "number", 2L), empty))
                .containsEntry("value", "four").containsEntry("number", new BigDecimal("2"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void deepCopiesJsonValuesNormalizesNumbersAndRejectsObjectsBeforeGetterInvocation() {
        AtomicBoolean getterCalled = new AtomicBoolean();
        Object malicious = new Object() {
            public String getSecret() {
                getterCalled.set(true);
                return "do-not-read";
            }
        };

        Map<String, Object> sanitized = sanitizer.sanitize(
                Map.of("input", Map.of("amount", 10.50D), "variables", List.of("HK")), schema());

        assertThat(((Map<?, ?>) sanitized.get("input")).get("amount"))
                .isEqualTo(new BigDecimal("10.5"));
        assertThatThrownBy(() -> ((Map<String, Object>) sanitized.get("input")).put("x", 1))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> sanitizer.sanitize(Map.of("input", malicious), schema()))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_CONTEXT_INVALID);
        assertThat(getterCalled).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void retainsNullJsonValuesInAnImmutableDeepCopy() {
        Map<String, Object> input = new java.util.LinkedHashMap<>();
        input.put("optionalAmount", null);

        Map<String, Object> sanitized = sanitizer.sanitize(
                Map.of("input", input),
                new ExpressionContextSchema("1", List.of(
                        new ExpressionSchemaField(
                                "input", ExpressionValueType.OBJECT, null,
                                false, true, "INTERNAL"))));

        assertThat(((Map<?, ?>) sanitized.get("input")).get("optionalAmount")).isNull();
        assertThatThrownBy(() -> ((Map<String, Object>) sanitized.get("input")).put("next", null))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsExponentNumbersBeforeTheirExpandedFormCanExceedTheContextLimit() {
        assertThatThrownBy(() -> sanitizer.sanitize(
                Map.of("input", Map.of("amount", new BigDecimal("1E+1000000000"))), schema()))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_INPUT_LIMIT_EXCEEDED);
    }

    @ParameterizedTest(name = "normalizes JSON number {0}")
    @MethodSource("jsonNumbers")
    void acceptsOnlyKnownImmutableJsonNumberRepresentations(String ignored, Number value, String expected) {
        Map<String, Object> sanitized = sanitizer.sanitize(
                Map.of("input", Map.of("amount", value)), schema());

        assertThat(((Map<?, ?>) sanitized.get("input")).get("amount"))
                .isEqualTo(new BigDecimal(expected));
    }

    @Test
    void rejectsAnExecutableNumberSubclassWithoutInvokingAnyOfItsMethods() {
        AtomicBoolean invoked = new AtomicBoolean();
        Number hostile = new HostileNumber(invoked);

        assertThatThrownBy(() -> sanitizer.sanitize(
                Map.of("input", Map.of("amount", hostile)), schema()))
                .isInstanceOf(ExpressionException.class)
                .satisfies(throwable -> {
                    ExpressionException exception = (ExpressionException) throwable;
                    assertThat(exception.code()).isEqualTo(ExpressionErrorCode.EXPRESSION_CONTEXT_INVALID);
                    assertThat(exception.getMessage()).isEqualTo("Expression context is invalid");
                });
        assertThat(invoked).isFalse();
    }

    @Test
    void rejectsListElementsThatDoNotMatchTheDeclaredScalarElementType() {
        ExpressionContextSchema numericList = new ExpressionContextSchema("list-v1", List.of(
                new ExpressionSchemaField(
                        "variables.values", ExpressionValueType.LIST, ExpressionValueType.NUMBER,
                        false, true, "INTERNAL")));

        assertThatThrownBy(() -> sanitizer.sanitize(
                Map.of("variables", Map.of("values", List.of(1, "2"))), numericList))
                .isInstanceOf(ExpressionException.class)
                .extracting(throwable -> ((ExpressionException) throwable).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_CONTEXT_INVALID);
        assertThat(sanitizer.sanitize(
                Map.of("variables", Map.of("values", List.of(1, 2))), numericList))
                .containsKey("variables");
    }

    @Test
    void mapsMalformedCanonicalStringInputToTheStableContextError() {
        assertThatThrownBy(() -> sanitizer.sanitize(
                Map.of("input", "\uD800"),
                new ExpressionContextSchema("1", List.of(
                        new ExpressionSchemaField(
                                "input", ExpressionValueType.STRING, null,
                                false, true, "INTERNAL")))))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_CONTEXT_INVALID);
    }

    @ParameterizedTest
    @MethodSource("unsafeContexts")
    void rejectsUnsafeAndOversizedInputWithOnlyStableSafeCodes(Map<String, Object> context) {
        assertThatThrownBy(() -> sanitizer.sanitize(context, schema()))
                .isInstanceOf(ExpressionException.class)
                .satisfies(throwable -> {
                    ExpressionException exception = (ExpressionException) throwable;
                    assertThat(exception.code()).isIn(
                            ExpressionErrorCode.EXPRESSION_INPUT_LIMIT_EXCEEDED,
                            ExpressionErrorCode.EXPRESSION_CONTEXT_INVALID);
                    assertThat(exception.getMessage())
                            .doesNotContain("ByteArrayInputStream")
                            .doesNotContain("customer-value")
                            .doesNotContain("java.");
                });
    }

    private static Stream<Map<String, Object>> unsafeContexts() throws Exception {
        return Stream.of(
                Map.of("input", nestedMap(17)),
                Map.of("input", java.util.Collections.nCopies(513, "entry")),
                Map.of("input", "x".repeat(8193)),
                Map.of("input", contextOver65536Bytes()),
                Map.of("input", Double.NaN),
                Map.of("input", ExpressionContextSanitizerTest.class),
                Map.of("input", new IllegalStateException("customer-value")),
                Map.of("input", new ByteArrayInputStream(new byte[0])),
                Map.of("input", Path.of("/tmp/customer-value")),
                Map.of("input", new File("/tmp/customer-value")),
                Map.of("input", URI.create("https://example.test/customer-value").toURL()),
                Map.of("input", new ArbitraryPojo()));
    }

    private static Stream<Arguments> jsonNumbers() {
        return Stream.of(
                Arguments.of("byte", Byte.valueOf((byte) 1), "1"),
                Arguments.of("short", Short.valueOf((short) 2), "2"),
                Arguments.of("integer", Integer.valueOf(3), "3"),
                Arguments.of("long", Long.valueOf(4L), "4"),
                Arguments.of("big-integer", new BigInteger("5"), "5"),
                Arguments.of("big-decimal", new BigDecimal("6.00"), "6"),
                Arguments.of("float", Float.valueOf(7.5F), "7.5"),
                Arguments.of("double", Double.valueOf(8.5D), "8.5"));
    }

    private static Map<String, Object> nestedMap(int depth) {
        Map<String, Object> value = Map.of("value", "leaf");
        for (int index = 0; index < depth; index++) {
            value = Map.of("next", value);
        }
        return value;
    }

    private static Map<String, Object> contextOver65536Bytes() {
        Map<String, Object> value = new java.util.LinkedHashMap<>();
        for (int index = 0; index < 9; index++) {
            value.put("field" + index, "x".repeat(8192));
        }
        return value;
    }

    private static ExpressionContextSchema schema() {
        return new ExpressionContextSchema("1", List.of(
                new ExpressionSchemaField(
                        "input", ExpressionValueType.OBJECT, null,
                        false, true, "INTERNAL"),
                new ExpressionSchemaField(
                        "variables", ExpressionValueType.LIST, ExpressionValueType.STRING,
                        true, false, "INTERNAL")));
    }

    private static final class ArbitraryPojo {
        private String secret = "customer-value";

        public String getSecret() {
            return secret;
        }
    }

    private static final class HostileNumber extends Number {
        private final AtomicBoolean invoked;

        private HostileNumber(AtomicBoolean invoked) {
            this.invoked = invoked;
        }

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
    }
}
