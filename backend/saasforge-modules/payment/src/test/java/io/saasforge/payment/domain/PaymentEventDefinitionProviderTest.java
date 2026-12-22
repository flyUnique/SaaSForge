package io.saasforge.payment.domain;

import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentEventDefinitionProviderTest {

    @Test
    void definesPaymentSucceededNotificationContract() {
        PaymentEventDefinitionProvider provider = new PaymentEventDefinitionProvider();
        EventDefinition definition = provider.definitions().stream()
                .findFirst()
                .orElseThrow();

        assertThat(provider.definitions()).hasSize(1);
        assertThat(provider.sourceModule()).isEqualTo("payment");
        assertThat(provider.providerId()).isEqualTo("payment-events");
        assertThat(definition.eventType()).isEqualTo(PaymentSucceeded.EVENT_TYPE);
        assertThat(definition.sourceModule()).isEqualTo("payment");
        assertThat(definition.aggregateType()).isEqualTo("payment");
        assertThat(definition.schemaVersion()).isEqualTo(1);
        assertThat(definition.notificationTriggerable()).isTrue();
        assertThat(definition.fields()).containsOnlyKeys(
                "paymentId", "paymentNo", "bizType", "bizId", "amount", "currency"
        );

        assertFieldPolicy(definition, "paymentId", EventFieldType.LONG_ID, false, false);
        assertFieldPolicy(definition, "paymentNo", EventFieldType.STRING, true, true);
        assertFieldPolicy(definition, "bizType", EventFieldType.STRING, true, true);
        assertFieldPolicy(definition, "bizId", EventFieldType.STRING, true, false);
        assertFieldPolicy(definition, "amount", EventFieldType.DECIMAL, true, true);
        assertFieldPolicy(definition, "currency", EventFieldType.STRING, true, true);
    }

    @Test
    void paymentSucceededUsesStableEventTypeConstant() {
        PaymentSucceeded event = new PaymentSucceeded(
                1001L,
                "P1001",
                "bill",
                "B1001",
                new BigDecimal("88.50"),
                "HKD"
        );

        assertThat(event.eventType()).isEqualTo(PaymentSucceeded.EVENT_TYPE);
        assertThat(PaymentSucceeded.EVENT_TYPE).isEqualTo("payment.succeeded");
    }

    private static void assertFieldPolicy(
            EventDefinition definition,
            String fieldName,
            EventFieldType fieldType,
            boolean conditionAllowed,
            boolean templateAllowed
    ) {
        EventFieldDefinition field = definition.fields().get(fieldName);

        assertThat(field.fieldType()).isEqualTo(fieldType);
        assertThat(field.required()).isTrue();
        assertThat(field.conditionAllowed()).isEqualTo(conditionAllowed);
        assertThat(field.templateAllowed()).isEqualTo(templateAllowed);
        assertThat(field.sensitive()).isFalse();
    }
}
