package io.saasforge.app.im.channel;

import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.port.ImDeliveryPort;
import io.saasforge.im.port.ImVerifiedChannelProof;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.function.Consumer;

/** Callback-scoped native HMAC access. A verified fact carries no key material. */
public interface ImSignedChannelKeys {
    ImVerifiedChannelProof verify(ImChannel channel, SecurityContext requester, ImSignedProtocol.VerificationWindow window,
            Consumer<byte[]> verifier);

    /** Authorize one signed request and verify its receipt without handing the caller the signing key. */
    ImDeliveryPort.Result send(ImDeliveryPort.Delivery delivery, ImExternalBinding recipient,
            byte[] body, SignedTransport transport);

    @FunctionalInterface
    interface SignedTransport {
        ImHttpTransport.Response post(String timestamp, String signature, Instant deadline);
    }
}
