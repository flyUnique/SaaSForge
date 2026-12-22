package io.saasforge.messaging.core;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.RocketMqConnectionSettings;
import io.saasforge.messaging.core.config.RabbitConnectionSettings;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.port.BrokerMessageSender;
import io.saasforge.messaging.port.MessageTargetSender;
import io.saasforge.security.ExecutionScope;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Explicit unit fixtures, never loaded by the runtime or used as DB fallback. */
public final class MessagingTestTargets {
    private MessagingTestTargets() { }
    public static MessageTargetReference reference(ExecutionScope scope,Long app) {
        return new MessageTargetReference(scope==ExecutionScope.APP?MetadataOwner.app(app):MetadataOwner.global(),103L,101L,102L);
    }
    public static ResolvedMessageTarget target(MessageChannel channel,ExecutionScope scope,Long app) {
        return new ResolvedMessageTarget(reference(scope,app),channel,scope==ExecutionScope.APP?MetadataOwner.app(app):MetadataOwner.global(),settings(channel.brokerType()));
    }
    public static BrokerConnectionSettings settings(MessageBrokerType broker) {
        return switch (broker) {
            case KAFKA -> new KafkaConnectionSettings(List.of("fixture:9092"),"PLAINTEXT","NONE",Duration.ofSeconds(3));
            case ROCKETMQ -> new RocketMqConnectionSettings(List.of("fixture:9876"),"fixture-producer",false,MessagingCredentialKind.NONE,Duration.ofSeconds(3));
            case RABBITMQ -> new RabbitConnectionSettings(List.of("fixture:5672"),"/",false,Duration.ofSeconds(3));
        };
    }
    public static MessagingTargetResolver resolver(Map<String,MessageChannel> channels) {
        var resolver=mock(MessagingTargetResolver.class);
        when(resolver.resolve(any(),any())).thenAnswer(call -> {
            MessagePublishCommand command=call.getArgument(0);
            var channel=channels.get(command.channelCode());
            if (channel==null) throw new MessageException("message channel is not configured: "+command.channelCode());
            return target(channel,command.executionScope(),command.sourceAppId());
        });
        when(resolver.restore(any(),any(),any(),any())).thenAnswer(call -> {
            io.saasforge.security.ExecutionScope scope=call.getArgument(0);
            Long app=call.getArgument(2);
            return target(channels.values().iterator().next(),scope,app);
        });
        return resolver;
    }
    public static MessageReceiveContext source(MessageEnvelope envelope,String consumer) {
        return new MessageReceiveContext(envelope.target().connectionId(),envelope.target().connectionRevisionId(),501L,502L,
                envelope.target().bindingOwner(),consumer,new MessageChannel(envelope.channelCode(),envelope.brokerType(),MessagePublishMode.RELIABLE_OUTBOX,new MessageDestination(Map.of())));
    }
    public static MessagingTargetResolver consumerResolver() {
        return resolver(Map.of("domain-event",new MessageChannel("domain-event",MessageBrokerType.ROCKETMQ,MessagePublishMode.RELIABLE_OUTBOX,new MessageDestination(Map.of()))));
    }
    public static MessageTargetSender sender(List<BrokerMessageSender> senders) {
        return (target,envelope) -> {
            var sender=senders.stream().filter(value -> value.brokerType()==target.channel().brokerType()).findFirst()
                    .orElseThrow(() -> new MessageException("message sender is not configured for broker "+target.channel().brokerType()));
            sender.send(envelope,target.channel());
        };
    }
}
