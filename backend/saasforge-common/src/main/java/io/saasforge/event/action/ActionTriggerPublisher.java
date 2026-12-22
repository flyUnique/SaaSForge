package io.saasforge.event.action;

import io.saasforge.event.model.EventContext;

import java.util.Map;

public interface ActionTriggerPublisher {

    ActionTriggerEnvelope publishSucceeded(
            String actionCode,
            int schemaVersion,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            EventContext context
    );
}
