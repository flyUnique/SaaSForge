package io.saasforge.im.port;

import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImChannel;
import io.saasforge.security.SecurityContext;

public interface ImIdentityPort {
    ImExecutionIdentity capture(SecurityContext context);
    SecurityContext validate(ImExecutionIdentity identity);
    ImVerifiedBindingProof verifyBinding(SecurityContext context, ImChannel channel, String externalSubject, String proof);
}
