package io.saasforge.im.port;

import io.saasforge.im.core.ImChannel;
import io.saasforge.security.SecurityContext;

/** An in-process verification fact. The caller holds the owning channel and any external binding lock. */
@FunctionalInterface
public interface ImVerifiedChannelProof {
    void requireCurrent(SecurityContext context, ImChannel lockedChannel);
}
