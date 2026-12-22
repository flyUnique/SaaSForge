package io.saasforge.notification.application.recipient;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RecipientChannelPlannerTest {

    private final RecipientChannelPlanner planner = new RecipientChannelPlanner();

    @Test
    void channelPlannerDoesNotCrossProductEmailRecipientWithSmsBinding() {
        List<PlannedRecipientDelivery> planned = planner.plan(
                List.of(emailBinding(), smsBinding()),
                List.of(emailRecipient())
        );

        assertThat(planned).extracting(PlannedRecipientDelivery::channel)
                .containsExactly(MessageChannel.EMAIL);
    }

    @Test
    void channelPlannerOnlyUsesBindingsFromRecipientSourceStrategy() {
        RecipientStrategyBinding anotherStrategyEmailBinding = new RecipientStrategyBinding(
                "ANOTHER_STRATEGY", List.of(MessageChannel.EMAIL), true, Map.of()
        );

        assertThat(planner.plan(List.of(anotherStrategyEmailBinding), List.of(emailRecipient()))).isEmpty();
    }

    @Test
    void channelPlannerUsesResolverFilteredChannelsWhenBindingUsesDefaults() {
        RecipientStrategyBinding defaultBinding = new RecipientStrategyBinding(
                "FIXED_RECIPIENTS", List.of(), true, Map.of()
        );

        assertThat(planner.plan(List.of(defaultBinding), List.of(emailRecipient())))
                .extracting(PlannedRecipientDelivery::channel)
                .containsExactly(MessageChannel.EMAIL);
    }

    private static RecipientStrategyBinding emailBinding() {
        return new RecipientStrategyBinding("FIXED_RECIPIENTS", List.of(MessageChannel.EMAIL), true, Map.of());
    }

    private static RecipientStrategyBinding smsBinding() {
        return new RecipientStrategyBinding("FIXED_RECIPIENTS", List.of(MessageChannel.SMS), true, Map.of());
    }

    private static ResolvedMessageRecipient emailRecipient() {
        return new ResolvedMessageRecipient(
                RecipientType.EMAIL_ADDRESS,
                "application:100:email",
                "hash",
                "a***@example.com",
                List.of(MessageChannel.EMAIL),
                "FIXED_RECIPIENTS"
        );
    }
}
