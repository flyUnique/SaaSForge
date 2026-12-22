package io.saasforge.app.im.channel;

import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;

public interface ImHttpTransport {
    Response post(Request request);
    record Request(URI uri, List<InetAddress> approvedAddresses, Map<String, String> headers, byte[] body, Duration timeout) {
        public Request { approvedAddresses = List.copyOf(approvedAddresses); headers = Map.copyOf(headers); body = body.clone(); }
        @Override public byte[] body() { return body.clone(); }
        @Override public String toString() { return "ImHttpExchange[REDACTED]"; }
    }
    record Response(int status, Map<String, String> headers, byte[] body) {
        public Response { headers = Map.copyOf(headers); body = body.clone(); }
        @Override public byte[] body() { return body.clone(); }
        @Override public String toString() { return "ImHttpExchange[REDACTED]"; }
    }
}
