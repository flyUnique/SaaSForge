package io.saasforge.im.port;

import io.saasforge.im.core.ImScope;

/** Durable work registration joins the current IM transaction; no execution or network work here. */
public interface ImWorkSchedulingPort {
    void dispatch(ImScope scope, Long dispatchId);
    void delivery(ImScope scope, Long deliveryId);
}
