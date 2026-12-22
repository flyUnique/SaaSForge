package io.saasforge.notification.port;

import io.saasforge.notification.application.TemplateRouteStrategyBinding;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteResolution;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteStrategyDefinition;
import io.saasforge.notification.application.templateroute.ResolveMessageTemplateRouteCommand;

public interface MessageTemplateRouteStrategyResolverPort {

    MessageTemplateRouteStrategyDefinition definition();

    default void validateConfigPayload(TemplateRouteStrategyBinding binding) {
    }

    MessageTemplateRouteResolution resolve(ResolveMessageTemplateRouteCommand command);
}
