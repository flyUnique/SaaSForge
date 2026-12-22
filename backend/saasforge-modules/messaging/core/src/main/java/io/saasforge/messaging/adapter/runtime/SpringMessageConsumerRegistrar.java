package io.saasforge.messaging.adapter.runtime;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageConsumerBinding;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.port.BrokerConsumerRegistrar;
import io.saasforge.messaging.port.BrokerConsumerSwitch;
import io.saasforge.messaging.port.MessageHandler;
import org.springframework.beans.factory.InitializingBean;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

public final class SpringMessageConsumerRegistrar implements InitializingBean {

    private final Map<String, MessageChannel> channels;
    private final List<MessageHandler> handlers;
    private final Map<MessageBrokerType, BrokerConsumerRegistrar> registrars;
    private final Map<MessageBrokerType, BrokerConsumerSwitch> brokerConsumerSwitches;
    private final Predicate<String> consumerEnabled;

    public SpringMessageConsumerRegistrar(
            Map<String, MessageChannel> channels,
            List<MessageHandler> handlers,
            List<BrokerConsumerRegistrar> registrars,
            List<BrokerConsumerSwitch> brokerConsumerSwitches,
            Predicate<String> consumerEnabled
    ) {
        this.channels = Map.copyOf(Objects.requireNonNull(channels, "channels must not be null"));
        this.handlers = List.copyOf(Objects.requireNonNull(handlers, "handlers must not be null"));
        this.registrars = registrarMap(registrars);
        this.brokerConsumerSwitches = brokerConsumerSwitchMap(brokerConsumerSwitches);
        this.consumerEnabled = Objects.requireNonNull(consumerEnabled, "consumerEnabled must not be null");
    }

    @Override
    public void afterPropertiesSet() {
        Map<String, MessageHandler> uniqueHandlers = new LinkedHashMap<>();
        for (MessageHandler handler : handlers) {
            MessageHandler effectiveHandler = Objects.requireNonNull(handler, "handler must not be null");
            if (!consumerEnabled.test(effectiveHandler.consumerCode())) {
                continue;
            }
            if (uniqueHandlers.putIfAbsent(effectiveHandler.consumerCode(), effectiveHandler) != null) {
                throw new MessageException("multiple message handlers configured for consumer "
                        + effectiveHandler.consumerCode());
            }
            register(effectiveHandler);
        }
    }

    private void register(MessageHandler handler) {
        MessageChannel channel = channels.get(handler.channelCode());
        if (channel == null) {
            throw new MessageException("message channel is not configured for handler "
                    + handler.consumerCode() + ": " + handler.channelCode());
        }
        if (!brokerConsumerEnabled(channel.brokerType())) {
            return;
        }
        BrokerConsumerRegistrar registrar = registrars.get(channel.brokerType());
        if (registrar == null) {
            throw new MessageException("message consumer registrar is not configured for broker "
                    + channel.brokerType() + " used by handler " + handler.consumerCode());
        }
        registrar.register(new MessageConsumerBinding(handler.consumerCode(), channel));
    }

    private boolean brokerConsumerEnabled(MessageBrokerType brokerType) {
        BrokerConsumerSwitch brokerConsumerSwitch = brokerConsumerSwitches.get(brokerType);
        return brokerConsumerSwitch == null || brokerConsumerSwitch.enabled();
    }

    private static Map<MessageBrokerType, BrokerConsumerRegistrar> registrarMap(
            List<BrokerConsumerRegistrar> registrars
    ) {
        Map<MessageBrokerType, BrokerConsumerRegistrar> registrarMap = new LinkedHashMap<>();
        for (BrokerConsumerRegistrar registrar : Objects.requireNonNull(registrars, "registrars must not be null")) {
            BrokerConsumerRegistrar effectiveRegistrar = Objects.requireNonNull(registrar, "registrar must not be null");
            if (registrarMap.putIfAbsent(effectiveRegistrar.brokerType(), effectiveRegistrar) != null) {
                throw new MessageException("multiple message consumer registrars configured for broker "
                        + effectiveRegistrar.brokerType());
            }
        }
        return Map.copyOf(registrarMap);
    }

    private static Map<MessageBrokerType, BrokerConsumerSwitch> brokerConsumerSwitchMap(
            List<BrokerConsumerSwitch> brokerConsumerSwitches
    ) {
        Map<MessageBrokerType, BrokerConsumerSwitch> brokerConsumerSwitchMap = new LinkedHashMap<>();
        for (BrokerConsumerSwitch brokerConsumerSwitch
                : Objects.requireNonNull(brokerConsumerSwitches, "brokerConsumerSwitches must not be null")) {
            BrokerConsumerSwitch effectiveSwitch = Objects.requireNonNull(
                    brokerConsumerSwitch, "brokerConsumerSwitch must not be null"
            );
            if (brokerConsumerSwitchMap.putIfAbsent(effectiveSwitch.brokerType(), effectiveSwitch) != null) {
                throw new MessageException("multiple message consumer switches configured for broker "
                        + effectiveSwitch.brokerType());
            }
        }
        return Map.copyOf(brokerConsumerSwitchMap);
    }
}
