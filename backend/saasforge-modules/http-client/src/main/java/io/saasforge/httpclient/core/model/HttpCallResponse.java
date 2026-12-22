package io.saasforge.httpclient.core.model;

import java.util.Map;

public record HttpCallResponse(int statusCode, Map<String,String> headers, byte[] body, long durationMillis) {
    public HttpCallResponse { headers=Map.copyOf(headers); body=body.clone(); }
    @Override public byte[] body() { return body.clone(); }
    @Override public String toString() { return "HttpCallResponse[statusCode="+statusCode+", content=REDACTED]"; }
}
