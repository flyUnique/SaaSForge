package io.saasforge.notification.application.recipient;

import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class MessageRecipientStrategyCatalog {

    private final Map<String, MessageRecipientStrategyResolverPort> resolversByStrategyType;
    private final List<MessageRecipientStrategyDefinition> definitions;

    public MessageRecipientStrategyCatalog(List<MessageRecipientStrategyResolverPort> resolvers) {
        Map<String, MessageRecipientStrategyResolverPort> indexedResolvers = new LinkedHashMap<>();
        List<MessageRecipientStrategyResolverPort> source = resolvers == null ? List.of() : resolvers;
        for (MessageRecipientStrategyResolverPort resolver : source) {
            MessageRecipientStrategyResolverPort nonNullResolver = Objects.requireNonNull(
                    resolver,
                    "resolver must not be null"
            );
            MessageRecipientStrategyDefinition definition = Objects.requireNonNull(
                    nonNullResolver.definition(),
                    "resolver definition must not be null"
            );
            MessageRecipientStrategyResolverPort existing = indexedResolvers.putIfAbsent(
                    definition.strategyType(),
                    nonNullResolver
            );
            if (existing != null) {
                throw new IllegalStateException("duplicate recipient strategy type: " + definition.strategyType());
            }
        }
        resolversByStrategyType = Map.copyOf(indexedResolvers);
        definitions = indexedResolvers.values().stream()
                .map(MessageRecipientStrategyResolverPort::definition)
                .sorted(Comparator.comparing(MessageRecipientStrategyDefinition::sourceModule)
                        .thenComparing(MessageRecipientStrategyDefinition::strategyType))
                .toList();
    }

    public List<MessageRecipientStrategyDefinition> definitions() {
        return definitions;
    }

    public MessageRecipientStrategyDefinition requireDefinition(String strategyType) {
        MessageRecipientStrategyResolverPort resolver = resolversByStrategyType.get(strategyType);
        if (resolver == null) {
            throw new NotificationException(
                    ErrorType.BAD_REQUEST,
                    "NOTIFICATION_RECIPIENT_STRATEGY_UNKNOWN",
                    "recipient strategy is unknown: " + strategyType
            );
        }
        return resolver.definition();
    }

    public void validateBinding(RecipientStrategyBinding binding) {
        Objects.requireNonNull(binding, "binding must not be null");
        MessageRecipientStrategyResolverPort resolver = resolversByStrategyType.get(binding.strategyType());
        if (resolver == null) {
            requireDefinition(binding.strategyType());
            return;
        }
        resolver.validateConfigPayload(binding);
    }

    public List<RecipientStrategyResolution> resolve(
            ResolveMessageRecipientsCommand command,
            List<RecipientStrategyBinding> bindings,
            List<MessageChannel> templateChannels
    ) {
        Objects.requireNonNull(command, "command must not be null");
        List<RecipientStrategyBinding> source = bindings == null ? List.of() : List.copyOf(bindings);
        return source.stream()
                .map(binding -> resolveBinding(command, binding, templateChannels))
                .toList();
    }

    private RecipientStrategyResolution resolveBinding(
            ResolveMessageRecipientsCommand command,
            RecipientStrategyBinding binding,
            List<MessageChannel> templateChannels
    ) {
        MessageRecipientStrategyResolverPort resolver = resolversByStrategyType.get(binding.strategyType());
        MessageRecipientStrategyDefinition definition = requireDefinition(binding.strategyType());
        List<MessageChannel> requestedChannels = resolveRequestedChannels(binding, definition, templateChannels);
        if (requestedChannels.isEmpty()) {
            return new RecipientStrategyResolution(
                    List.of(),
                    new RecipientStrategyResolutionSummary(
                            binding.strategyType(),
                            requestedChannels,
                            0,
                            RecipientStrategyResolutionStatus.SKIPPED,
                            null,
                            null
                    )
            );
        }
        try {
            return resolver.resolve(new ResolveMessageRecipientsCommand(
                    command.context(),
                    command.triggerId(),
                    command.triggerKey(),
                    command.bizType(),
                    command.bizId(),
                    command.variables(),
                    requestedChannels,
                    binding.configPayload()
            ));
        } catch (RuntimeException exception) {
            return new RecipientStrategyResolution(
                    List.of(),
                    new RecipientStrategyResolutionSummary(
                            binding.strategyType(),
                            requestedChannels,
                            0,
                            RecipientStrategyResolutionStatus.FAILED,
                            "RECIPIENT_STRATEGY_RESOLUTION_FAILED",
                            exception.getMessage()
                    )
            );
        }
    }

    static List<MessageChannel> resolveRequestedChannels(
            RecipientStrategyBinding binding,
            MessageRecipientStrategyDefinition definition,
            List<MessageChannel> templateChannels
    ) {
        List<MessageChannel> requestedChannels = binding.channels().isEmpty()
                ? definition.defaultChannels()
                : binding.channels();
        Set<MessageChannel> templateChannelSet = templateChannels == null
                ? Set.of()
                : Set.copyOf(templateChannels);
        LinkedHashSet<MessageChannel> resolved = new LinkedHashSet<>();
        for (MessageChannel channel : requestedChannels) {
            if (templateChannelSet.contains(channel)) {
                resolved.add(channel);
            }
        }
        return List.copyOf(resolved);
    }
}
