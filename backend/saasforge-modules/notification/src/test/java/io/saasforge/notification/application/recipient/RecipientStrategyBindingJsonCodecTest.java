package io.saasforge.notification.application.recipient;

import io.saasforge.notification.application.NotificationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RecipientStrategyBindingJsonCodecTest {

    private final RecipientStrategyBindingJsonCodec codec = new RecipientStrategyBindingJsonCodec();
    @ParameterizedTest
    @ValueSource(strings = {
            "[{\"strategyType\":\"FIXED_RECIPIENTS\",\"unknown\":true}]",
            "[{\"strategyType\":\"FIXED_RECIPIENTS\",\"strategyType\":\"IAM_AUDIENCE\"}]"
    })
    void rejectsIgnoredPropertiesAndAmbiguousStrategies(String input) {
        assertThatThrownBy(() -> codec.parse(input)).isInstanceOf(NotificationException.class);
    }

    @Test
    void parsesStrategyBindingArrayAndDefaultsRequiredToTrue() {
        List<RecipientStrategyBinding> bindings = codec.parse("""
                [{"strategyType":"FIXED_RECIPIENTS","channels":["INBOX"],"configPayload":{"recipients":[]}}]
                """);

        assertThat(bindings).hasSize(1);
        assertThat(bindings.getFirst().strategyType()).isEqualTo("FIXED_RECIPIENTS");
        assertThat(bindings.getFirst().requiredOrDefault()).isTrue();
    }

    @Test
    void rejectsOldFlatRecipientArray() {
        assertThatThrownBy(() -> codec.parse("""
                [{"recipientType":"CUSTOMER","recipientId":"5001"}]
                """))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining("recipient strategy");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "failed for private contact",
            "failed for private phone reference",
            "verification code reference is invalid",
            "bank account reference is invalid",
            "provider credential reference is invalid"
    })
    void replacesSensitiveErrorSummaryWithGenericMessage(String sensitiveMessage) {
        RecipientStrategyResolutionSummary summary = new RecipientStrategyResolutionSummary(
                "FIXED_RECIPIENTS",
                List.of(),
                0,
                RecipientStrategyResolutionStatus.FAILED,
                "RESOLUTION_FAILED",
                sensitiveMessage
        );

        assertThat(summary.errorMessage()).isEqualTo("recipient strategy resolution failed");
    }
}
