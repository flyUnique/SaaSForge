package io.saasforge.notification.application.recipient;

import java.util.List;

public record RecipientStrategyResolution(
        List<ResolvedMessageRecipient> resolvedRecipients,
        RecipientStrategyResolutionSummary summary
) {

    public RecipientStrategyResolution {
        resolvedRecipients = resolvedRecipients == null ? List.of() : List.copyOf(resolvedRecipients);
    }
}
