package io.saasforge.im.port;

import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImContent;

public interface ImDeliveryPort {
    Result deliver(Delivery delivery);
    record Claim(Long id, long version, int attempt, String token, java.time.Instant until) {
        @Override public String toString() { return "ImDeliveryClaim[id=" + id + ", attempt=" + attempt + "]"; }
    }

    record Delivery(ImScope scope, ImChannel channel, Long conversationId, Long messageId,
                    Long recipientId, String externalConversationKey, String identityReference, Long externalBindingId,
                    String deliveryKey, ImContent content, Long recipientSessionId, Claim claim) {
        @Override public String toString() { return "ImDelivery[messageId=" + messageId + ", claim=" + claim + "]"; }
    }
    record Result(Outcome outcome, String receipt, String failureCode) {
        public Result { java.util.Objects.requireNonNull(outcome); }
    }
    enum Outcome { ACCEPTED, RETRYABLE, REJECTED, UNKNOWN }
}
