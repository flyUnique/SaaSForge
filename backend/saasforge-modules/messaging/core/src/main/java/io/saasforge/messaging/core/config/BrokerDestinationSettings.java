package io.saasforge.messaging.core.config;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.saasforge.messaging.core.MessageBrokerType;
import java.util.Map;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
@JsonSubTypes({
    @JsonSubTypes.Type(value = TopicDestination.class, name = "TOPIC"),
    @JsonSubTypes.Type(value = RabbitDestination.class, name = "RABBIT")
})
public sealed interface BrokerDestinationSettings permits TopicDestination, RabbitDestination {
    void validateFor(MessageBrokerType broker);
    Map<String, String> transportValues();
}
