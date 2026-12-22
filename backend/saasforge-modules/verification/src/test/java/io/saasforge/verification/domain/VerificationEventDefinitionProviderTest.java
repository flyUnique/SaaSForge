package io.saasforge.verification.domain;

import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventFieldType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VerificationEventDefinitionProviderTest {

    @Test
    void registersNotificationTriggerableSmsCodeRequestedEvent() {
        VerificationEventDefinitionProvider provider = new VerificationEventDefinitionProvider();

        assertThat(provider.sourceModule()).isEqualTo("verification");
        assertThat(provider.providerId()).isEqualTo("verification-events");

        EventDefinition definition = provider.definitions().stream()
                .filter(item -> item.eventType().equals(
                        VerificationEventDefinitionProvider.SMS_CODE_REQUESTED_EVENT_TYPE
                ))
                .findFirst()
                .orElseThrow();

        assertThat(definition.notificationTriggerable()).isTrue();
        assertThat(definition.schemaVersion())
                .isEqualTo(VerificationEventDefinitionProvider.SMS_CODE_REQUESTED_SCHEMA_VERSION);
        assertThat(definition.fields().get("code").templateAllowed()).isTrue();
        assertThat(definition.fields().get("code").fieldType()).isEqualTo(EventFieldType.STRING);
        assertThat(definition.fields().get("challengeId").fieldType()).isEqualTo(EventFieldType.LONG_ID);
        assertThat(definition.fields().get("challengeId").templateAllowed()).isFalse();
        assertThat(definition.fields().get("bizType").conditionAllowed()).isTrue();
        assertThat(definition.fields().get("bizId").conditionAllowed()).isTrue();
        assertThat(definition.recommendedStrategyTypes())
                .containsExactly("VERIFICATION_CHALLENGE_RECIPIENT");
        assertThat(definition.sampleVariables()).containsEntry("challengeId", "3001");
    }

    @Test
    void registersNotificationTriggerableEmailCodeRequestedEvent() {
        VerificationEventDefinitionProvider provider = new VerificationEventDefinitionProvider();

        EventDefinition definition = provider.definitions().stream()
                .filter(item -> item.eventType().equals(
                        VerificationEventDefinitionProvider.EMAIL_CODE_REQUESTED_EVENT_TYPE
                ))
                .findFirst()
                .orElseThrow();

        assertThat(definition.notificationTriggerable()).isTrue();
        assertThat(definition.schemaVersion())
                .isEqualTo(VerificationEventDefinitionProvider.EMAIL_CODE_REQUESTED_SCHEMA_VERSION);
        assertThat(definition.fields().get("code").templateAllowed()).isTrue();
        assertThat(definition.recommendedStrategyTypes())
                .containsExactly("VERIFICATION_CHALLENGE_RECIPIENT");
    }
}
