package io.saasforge.im.port;

import io.saasforge.security.SecurityContext;

public interface ImAuthorizationPort {
    SecurityContext currentForSend(SecurityContext context);
    /**
     * Resolves current read authority from local identity and permission state.
     * Final result and delivery checks may call this inside a short transaction;
     * implementations must not perform network I/O.
     */
    SecurityContext currentForRead(SecurityContext context);
    void requireConfigurationManager(SecurityContext context);
    void requireMembershipManager(SecurityContext context, Long conversationId);
    void requireHandler(SecurityContext context, Long conversationId);
    void requireFeedbackRead(SecurityContext context);
    void requireFeedbackWrite(SecurityContext context);
    void requireDiagnosticRead(SecurityContext context);
}
