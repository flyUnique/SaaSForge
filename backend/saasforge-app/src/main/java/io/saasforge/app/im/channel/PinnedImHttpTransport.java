package io.saasforge.app.im.channel;

import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImRules;

/** IM protocol bounds atop the shared original-host TLS and pinned DNS transport. */
public final class PinnedImHttpTransport implements ImHttpTransport {
    private final BoundedPinnedHttpTransport transport;

    public PinnedImHttpTransport() { this(new BoundedPinnedHttpTransport()); }

    public PinnedImHttpTransport(javax.net.ssl.SSLContext sslContext) {
        this(new BoundedPinnedHttpTransport(sslContext));
    }

    private PinnedImHttpTransport(BoundedPinnedHttpTransport transport) { this.transport = transport; }

    @Override
    public Response post(Request request) {
        ImRules.require(
                !request.approvedAddresses().isEmpty()
                        && request.body().length <= ImSignedProtocol.MAX_BODY_BYTES,
                "IM_HTTP_REQUEST_INVALID");
        try {
            var response =
                    transport.post(
                            new BoundedPinnedHttpTransport.Request(
                                    request.uri(),
                                    request.approvedAddresses(),
                                    request.headers(),
                                    request.body(),
                                    request.timeout(),
                                    8192,
                                    java.util.Set.of("x-im-timestamp", "x-im-signature")));
            return new Response(response.status(), response.headers(), response.body());
        } catch (IllegalStateException failure) {
            if ("HTTP_OUTCOME_UNKNOWN".equals(failure.getMessage())) {
                throw new IllegalStateException("IM_HTTP_ACCEPTANCE_UNKNOWN", failure);
            }
            throw new ImException("IM_" + failure.getMessage());
        }
    }
}
