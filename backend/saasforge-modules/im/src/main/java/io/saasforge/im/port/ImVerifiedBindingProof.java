package io.saasforge.im.port;

import java.util.Objects;

/** Consumed with the binding insert. The fingerprint never contains a reusable proof. */
public record ImVerifiedBindingProof(String fingerprint, ImVerifiedChannelProof authority) {
    public ImVerifiedBindingProof {
        if (fingerprint == null || !fingerprint.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("IM_BINDING_FINGERPRINT_INVALID");
        }
        Objects.requireNonNull(authority);
    }
}
