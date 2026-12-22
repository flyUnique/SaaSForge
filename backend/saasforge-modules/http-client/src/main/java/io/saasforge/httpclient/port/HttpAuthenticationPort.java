package io.saasforge.httpclient.port;

import io.saasforge.httpclient.core.model.HttpCallContext;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;

import java.time.Instant;

@FunctionalInterface
public interface HttpAuthenticationPort {
    PreparedHttpAuthentication prepare(HttpCallContext context, HttpEndpointProfile profile, UnsignedHttpRequest request,
            Instant deadline);
}
