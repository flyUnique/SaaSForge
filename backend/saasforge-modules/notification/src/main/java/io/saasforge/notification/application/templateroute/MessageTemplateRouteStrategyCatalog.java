package io.saasforge.notification.application.templateroute;

import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.application.TemplateRouteStrategyBinding;
import io.saasforge.notification.port.MessageTemplateRouteStrategyResolverPort;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class MessageTemplateRouteStrategyCatalog {

    private final Map<String, MessageTemplateRouteStrategyResolverPort> resolversByStrategyType;
    private final List<MessageTemplateRouteStrategyDefinition> definitions;

    public MessageTemplateRouteStrategyCatalog(List<MessageTemplateRouteStrategyResolverPort> resolvers) {
        Map<String, MessageTemplateRouteStrategyResolverPort> indexedResolvers = new LinkedHashMap<>();
        List<MessageTemplateRouteStrategyResolverPort> source = resolvers == null ? List.of() : resolvers;
        for (MessageTemplateRouteStrategyResolverPort resolver : source) {
            MessageTemplateRouteStrategyResolverPort nonNullResolver = Objects.requireNonNull(
                    resolver,
                    "resolver must not be null"
            );
            MessageTemplateRouteStrategyDefinition definition = Objects.requireNonNull(
                    nonNullResolver.definition(),
                    "resolver definition must not be null"
            );
            MessageTemplateRouteStrategyResolverPort existing = indexedResolvers.putIfAbsent(
                    definition.strategyType(),
                    nonNullResolver
            );
            if (existing != null) {
                throw new IllegalStateException("duplicate template route strategy type: " + definition.strategyType());
            }
        }
        resolversByStrategyType = Map.copyOf(indexedResolvers);
        definitions = indexedResolvers.values().stream()
                .map(MessageTemplateRouteStrategyResolverPort::definition)
                .sorted(Comparator.comparing(MessageTemplateRouteStrategyDefinition::sourceModule)
                        .thenComparing(MessageTemplateRouteStrategyDefinition::strategyType))
                .toList();
    }

    public List<MessageTemplateRouteStrategyDefinition> definitions() {
        return definitions;
    }

    public MessageTemplateRouteStrategyDefinition requireDefinition(String strategyType) {
        MessageTemplateRouteStrategyResolverPort resolver = resolversByStrategyType.get(strategyType);
        if (resolver == null) {
            throw new NotificationException(
                    ErrorType.BAD_REQUEST,
                    "NOTIFICATION_TEMPLATE_ROUTE_STRATEGY_UNKNOWN",
                    "template route strategy is unknown: " + strategyType
            );
        }
        return resolver.definition();
    }

    public void validateBinding(TemplateBinding binding) {
        Objects.requireNonNull(binding, "binding must not be null");
        TemplateRouteStrategyBinding routeStrategy = binding.routeStrategy();
        if (routeStrategy == null) {
            return;
        }
        MessageTemplateRouteStrategyResolverPort resolver = resolversByStrategyType.get(routeStrategy.strategyType());
        if (resolver == null) {
            requireDefinition(routeStrategy.strategyType());
            return;
        }
        resolver.validateConfigPayload(routeStrategy);
    }

    public MessageTemplateRouteResolution resolve(ResolveMessageTemplateRouteCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        TemplateRouteStrategyBinding routeStrategy = command.binding().routeStrategy();
        if (routeStrategy == null) {
            return MessageTemplateRouteResolution.unmatched(
                    "NONE",
                    "NOTIFICATION_TEMPLATE_ROUTE_STRATEGY_MISSING",
                    "template route strategy is missing"
            );
        }
        MessageTemplateRouteStrategyResolverPort resolver = resolversByStrategyType.get(routeStrategy.strategyType());
        if (resolver == null) {
            requireDefinition(routeStrategy.strategyType());
        }
        return resolver.resolve(command);
    }
}
