package io.saasforge.messaging.port;

import io.saasforge.messaging.core.MessageEnvelope;

/** Owning channel proof for a wire frame, verified before credential admission. */
public interface MessageFrameProvenance {
    String channelCode();
    void requireProvenance(MessageEnvelope envelope);
}
