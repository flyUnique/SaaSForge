package io.saasforge.messaging.core.config;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum KafkaAuthentication {
    NONE, PLAIN, SCRAM_SHA_256, SCRAM_SHA_512;
    @JsonCreator public static KafkaAuthentication parse(String value) {
        if (value == null) throw new IllegalArgumentException("Kafka authentication is required");
        return valueOf(value.replace('-', '_'));
    }
    @JsonValue public String protocolName() { return name().replace('_', '-'); }
}
