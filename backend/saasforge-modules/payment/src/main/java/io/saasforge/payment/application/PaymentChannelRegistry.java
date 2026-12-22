package io.saasforge.payment.application;

import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.port.PaymentChannelPort;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class PaymentChannelRegistry {

    private final Map<PaymentChannel, PaymentChannelPort> channels;

    public PaymentChannelRegistry(List<PaymentChannelPort> channelPorts) {
        Objects.requireNonNull(channelPorts, "channelPorts must not be null");
        Map<PaymentChannel, PaymentChannelPort> configured = new EnumMap<>(PaymentChannel.class);
        for (PaymentChannelPort channelPort : channelPorts) {
            PaymentChannelPort requiredPort = Objects.requireNonNull(channelPort, "channelPort must not be null");
            PaymentChannel channel = Objects.requireNonNull(requiredPort.channel(), "channel must not be null");
            if (configured.putIfAbsent(channel, requiredPort) != null) {
                throw new IllegalArgumentException("duplicate payment channel: " + channel);
            }
        }
        this.channels = Map.copyOf(configured);
    }

    public PaymentChannelPort require(PaymentChannel channel) {
        PaymentChannel requiredChannel = Objects.requireNonNull(channel, "channel must not be null");
        PaymentChannelPort port = channels.get(requiredChannel);
        if (port == null) {
            throw PaymentException.channelUnavailable();
        }
        return port;
    }
}
