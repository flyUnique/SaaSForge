package io.saasforge.event.catalog;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DefaultEventCatalogTest {

    @Test
    void exposesOnlyNotificationDefinitions() {
        EventDefinition visible = definition("payment.succeeded", true);
        EventDefinition internal = definition("payment.callback-recorded", false);
        EventCatalog catalog = new DefaultEventCatalog(List.of(
                provider("payment", "payment-events", visible, internal)
        ));

        assertThat(catalog.find("payment.succeeded", 1)).contains(visible);
        assertThat(catalog.notificationDefinitions()).containsExactly(visible);
    }

    @Test
    void exposesProviderIdentityAsPartOfContract() {
        EventDefinitionProvider provider = provider("payment", "payment-events");

        assertThat(provider.sourceModule()).isEqualTo("payment");
        assertThat(provider.providerId()).isEqualTo("payment-events");
    }

    @Test
    void rejectsDefinitionOwnedByDifferentModule() {
        EventDefinition paymentEvent = definition("payment.succeeded", true);

        assertThatThrownBy(() -> new DefaultEventCatalog(List.of(
                provider("workflow", "workflow-events", paymentEvent)
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("providerId=workflow-events")
                .hasMessageContaining("providerSourceModule=workflow")
                .hasMessageContaining("definitionSourceModule=payment");
    }

    @Test
    void rejectsDuplicateTypeAndVersion() {
        EventDefinition duplicated = definition("payment.succeeded", true);

        assertThatThrownBy(() -> new DefaultEventCatalog(List.of(
                provider("payment", "payment-primary-events", duplicated),
                provider("payment", "payment-shadow-events", duplicated)
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("payment.succeeded")
                .hasMessageContaining("schemaVersion=1")
                .hasMessageContaining("payment-primary-events")
                .hasMessageContaining("payment-shadow-events");
    }

    @Test
    void rejectsSensitiveTemplateField() {
        assertThatThrownBy(() -> new EventFieldDefinition(
                "bankAccount",
                EventFieldType.STRING,
                true,
                false,
                true,
                true,
                "银行账号"
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sensitive");
    }

    @Test
    void eventDefinitionDefaultsMetadataForExistingConstructor() {
        EventDefinition definition = definition("payment.succeeded", true);

        assertThat(definition.recommendedStrategyTypes()).isEmpty();
        assertThat(definition.sampleVariables()).isEmpty();
    }

    @Test
    void eventDefinitionCopiesRecommendationMetadata() {
        Map<String, String> sampleVariables = new LinkedHashMap<>();
        sampleVariables.put("code", "123456");
        EventDefinition definition = new EventDefinition(
                "verification.sms-code-requested",
                "验证码短信请求",
                "请求发送短信验证码",
                "verification",
                "verification_challenge",
                1,
                true,
                Map.of("code", field("code")),
                List.of("VERIFICATION_CHALLENGE_RECIPIENT"),
                sampleVariables
        );
        sampleVariables.clear();

        assertThat(definition.recommendedStrategyTypes())
                .containsExactly("VERIFICATION_CHALLENGE_RECIPIENT");
        assertThat(definition.sampleVariables()).containsEntry("code", "123456");
        assertThatThrownBy(() -> definition.recommendedStrategyTypes().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> definition.sampleVariables().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    private static EventDefinition definition(String eventType, boolean notificationTriggerable) {
        EventFieldDefinition paymentId = field("paymentId");
        return new EventDefinition(
                eventType,
                "支付事件",
                "支付领域事件",
                "payment",
                "payment",
                1,
                notificationTriggerable,
                Map.of(paymentId.fieldName(), paymentId)
        );
    }

    private static EventFieldDefinition field(String fieldName) {
        return new EventFieldDefinition(
                fieldName,
                EventFieldType.STRING,
                true,
                true,
                true,
                false,
                fieldName
        );
    }

    private static EventDefinitionProvider provider(
            String sourceModule,
            String providerId,
            EventDefinition... definitions
    ) {
        return new TestEventDefinitionProvider(sourceModule, providerId, List.of(definitions));
    }

    private record TestEventDefinitionProvider(
            String sourceModule,
            String providerId,
            List<EventDefinition> definitions
    ) implements EventDefinitionProvider {
    }
}
