package io.saasforge.httpclient.port;

import java.net.URI;
import java.util.Map;

public record UnsignedHttpRequest(URI uri, String method, Map<String, String> headers, byte[] body) {
    public UnsignedHttpRequest { headers = Map.copyOf(headers); body = body.clone(); }
    @Override public byte[] body() { return body.clone(); }
    @Override public String toString() { return "UnsignedHttpRequest[REDACTED]"; }
}
