package io.saasforge.bi.application.port;

import io.saasforge.security.SecurityContext;

@FunctionalInterface
public interface BiShareQueryAuthorityPort {
    BiQueryShareAuthority capture(SecurityContext issuer, Long queryVersionId);
}
