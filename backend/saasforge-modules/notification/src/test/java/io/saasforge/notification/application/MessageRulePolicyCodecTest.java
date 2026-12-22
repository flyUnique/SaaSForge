package io.saasforge.notification.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageRulePolicyCodecTest {
    @Test void parsesRateLimitAsAnExactIntegerWithoutExtractingOtherDigits() {
        assertThat(MessageRulePolicyCodec.rateLimitSeconds("{\"rateLimitSeconds\":12}")).isEqualTo(12);
        assertThat(MessageRulePolicyCodec.rateLimitSeconds("{}")).isZero();
    }
    @ParameterizedTest
    @ValueSource(strings = {"{\"rateLimitSeconds\":-12}", "{\"rateLimitSeconds\":1.2}",
            "{\"rateLimitSeconds\":\"12\"}", "{\"rateLimitSeconds\":12,\"other\":34}",
            "{\"rateLimitSeconds\":2147483648}", "{\"rateLimitSeconds\":12,\"rateLimitSeconds\":24}", "[]"})
    void rejectsMalformedOrUnsupportedThrottlePolicies(String input) {
        assertThatThrownBy(() -> MessageRulePolicyCodec.rateLimitSeconds(input)).isInstanceOf(NotificationException.class);
    }
    @Test void validatesNativeConditionsAgainstTheFieldsActuallyUsedAtRuntime() {
        assertThatCode(() -> MessageRulePolicyCodec.validate("{\"bizType\":\"GENERIC\",\"bizId\":\"external:17\"}",
                "{\"rateLimitSeconds\":12}", "{}", "GENERIC", "external:17")).doesNotThrowAnyException();
        assertThatThrownBy(() -> MessageRulePolicyCodec.validate("{\"bizType\":\"OTHER\"}", "{}", "{}", "GENERIC", null))
                .isInstanceOf(NotificationException.class);
        assertThatThrownBy(() -> MessageRulePolicyCodec.validate("{\"amount\":7}", "{}", "{}", null, null))
                .isInstanceOf(NotificationException.class);
    }
    @Test void unsupportedIdempotencyConfigurationIsBlockedInsteadOfSilentlyIgnored() {
        assertThatThrownBy(() -> MessageRulePolicyCodec.validate("{}", "{}", "{\"unknown\":true}", null, null))
                .isInstanceOf(NotificationException.class);
    }
}
