package io.saasforge.notification.port;

import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Map;

public interface MessageDeliveryDispatchPort {

    void schedule(SecurityContext context, MessageDelivery delivery);

    default Map<Long, Long> httpJobIds(SecurityContext context, List<Long> deliveryIds) { return Map.of(); }

    default Long httpJobId(SecurityContext context,Long deliveryId) { return null; }

    default MessageDelivery dispatchHttp(io.saasforge.notification.application.DispatchMessageDeliveryCommand command) {
        throw new IllegalStateException("NOTIFICATION_HTTP_DISPATCH_UNAVAILABLE");
    }


    default void validateSelection(SecurityContext context,String mqBindingCode) {
        if (mqBindingCode!=null) throw new IllegalArgumentException("notification dispatch target selection is unavailable");
    }
    default void schedule(SecurityContext context,MessageDelivery delivery,String mqBindingCode) {
        validateSelection(context,mqBindingCode);schedule(context,delivery);
    }


}
