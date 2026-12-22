package io.saasforge.credential.adapter.signing;

import java.util.Map;

/** Authentication headers are a short-lived internal capability and never a management response. */
public record SignedHttpHeaders(Map<String,String> headers) {
    public SignedHttpHeaders { headers = Map.copyOf(headers); }
    @Override public String toString() { return "SignedHttpHeaders[REDACTED]"; }
}
