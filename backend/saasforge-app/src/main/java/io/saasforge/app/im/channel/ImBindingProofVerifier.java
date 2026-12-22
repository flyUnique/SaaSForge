package io.saasforge.app.im.channel;

import io.saasforge.im.core.ImChannel;
import io.saasforge.security.SecurityContext;
import io.saasforge.im.port.ImVerifiedBindingProof;

public interface ImBindingProofVerifier {
    ImVerifiedBindingProof verify(SecurityContext context, ImChannel channel, String externalSubject, String proof);
}
