package io.saasforge.notification.port;

import io.saasforge.notification.application.recipient.MessageRecipientStrategyDefinition;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyResolution;
import io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand;

public interface MessageRecipientStrategyResolverPort {

    MessageRecipientStrategyDefinition definition();

    default void validateConfigPayload(RecipientStrategyBinding binding) {
    }

    RecipientStrategyResolution resolve(ResolveMessageRecipientsCommand command);
}
