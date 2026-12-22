package io.saasforge.im.port;

import io.saasforge.im.core.ImDelivery;
import io.saasforge.im.core.ImScope;
import java.util.List;
import java.time.Instant;

public interface ImDeliveryRepository {
    int insertDelivery(ImDelivery r);
    ImDelivery findDelivery(ImScope s, Long id);
    int updateDelivery(ImDelivery r, long expectedVersion);
    List<ImDelivery> scanDueSystem(Instant now, int limit);
    List<ImDelivery> deliveries(ImScope s, Long conversationId, Long afterId, int limit);
    int releaseHeld(ImScope s, Long messageId, Long actorId, Instant now);
    ImDelivery forMessage(ImScope s, Long messageId);
}
