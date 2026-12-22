package io.saasforge.messaging.port;

import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishCommand;

public interface MessagePublisher {

    MessageEnvelope publish(MessagePublishCommand command);

    /** Requires transactional RELIABLE_OUTBOX admission; never degrades to direct delivery. */
    default MessageEnvelope publishRequired(MessagePublishCommand command) {
        throw new UnsupportedOperationException("required message publication is unavailable");
    }

    MessageEnvelope publishAfterCommit(MessagePublishCommand command);
}
