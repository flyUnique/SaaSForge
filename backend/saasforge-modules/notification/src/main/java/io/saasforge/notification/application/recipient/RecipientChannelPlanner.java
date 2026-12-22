package io.saasforge.notification.application.recipient;

import io.saasforge.notification.domain.MessageChannel;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class RecipientChannelPlanner {

    public List<PlannedRecipientDelivery> plan(
            List<RecipientStrategyBinding> bindings,
            List<ResolvedMessageRecipient> recipients
    ) {
        List<RecipientStrategyBinding> strategyBindings = bindings == null ? List.of() : List.copyOf(bindings);
        List<ResolvedMessageRecipient> resolvedRecipients = recipients == null ? List.of() : List.copyOf(recipients);
        return strategyBindings.stream()
                .flatMap(binding -> resolvedRecipients.stream()
                        .filter(recipient -> binding.strategyType().equals(recipient.sourceStrategyType()))
                        .flatMap(recipient -> matchingChannels(binding.channels(), recipient.channels()).stream()
                                .map(channel -> new PlannedRecipientDelivery(channel, recipient))))
                .toList();
    }

    private static Set<MessageChannel> matchingChannels(
            List<MessageChannel> bindingChannels,
            List<MessageChannel> recipientChannels
    ) {
        Set<MessageChannel> result = new LinkedHashSet<>(recipientChannels == null ? List.of() : recipientChannels);
        if (bindingChannels != null && !bindingChannels.isEmpty()) {
            result.retainAll(bindingChannels);
        }
        return result;
    }
}
