package io.saasforge.im.port;

import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImDelivery;
import io.saasforge.security.SecurityContext;

/** The app binds the two purpose-specific credentials while the channel owner transaction is open. */
public interface ImChannelCredentials {
    record Selection(Long ingressCredentialId, Long outboundCredentialId) { }

    void bind(SecurityContext context, ImChannel channel, Selection selection);

    /** Pin the current outbound material in the conversation-owned claim transaction. */
    void pinOutbound(ImChannel channel, ImDelivery claimed);

    void requireBound(SecurityContext context, ImChannel channel);
}
