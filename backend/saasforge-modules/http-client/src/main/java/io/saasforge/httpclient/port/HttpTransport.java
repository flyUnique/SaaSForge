package io.saasforge.httpclient.port;
import io.saasforge.httpclient.core.model.HttpCallResponse;
import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
@FunctionalInterface
public interface HttpTransport {
    HttpCallResponse send(Request request);

    @FunctionalInterface
    interface ResponseHeaders {
        void receive(int statusCode, Instant observedAt);
    }

    record Request(URI uri, String method, Map<String,String> headers, byte[] body, List<InetAddress> approvedAddresses,
            Duration timeout, int maxResponseBytes, Set<String> responseHeaderNames, javax.net.ssl.SSLContext tlsContext,
            boolean retainResponseStatusOnBodyFailure, ResponseHeaders responseHeaders) {
        public Request(URI uri, String method, Map<String,String> headers, byte[] body, List<InetAddress> addresses,
                Duration timeout, int maxResponseBytes, Set<String> responseHeaderNames, javax.net.ssl.SSLContext tlsContext,
                boolean retainResponseStatusOnBodyFailure) {
            this(uri, method, headers, body, addresses, timeout, maxResponseBytes, responseHeaderNames, tlsContext,
                    retainResponseStatusOnBodyFailure, null);
        }
        public Request(URI uri, String method, Map<String,String> headers, byte[] body, List<InetAddress> addresses,
                Duration timeout, int maxResponseBytes, Set<String> responseHeaderNames, javax.net.ssl.SSLContext tlsContext) {
            this(uri, method, headers, body, addresses, timeout, maxResponseBytes, responseHeaderNames, tlsContext, false);
        }
        public Request(URI uri, String method, Map<String,String> headers, byte[] body, List<InetAddress> addresses,
                Duration timeout, int maxResponseBytes, Set<String> responseHeaderNames) {
            this(uri, method, headers, body, addresses, timeout, maxResponseBytes, responseHeaderNames, null);
        }
        public Request { headers=Map.copyOf(headers); body=body.clone(); approvedAddresses=List.copyOf(approvedAddresses); responseHeaderNames=Set.copyOf(responseHeaderNames); }
        @Override public byte[] body() { return body.clone(); }
        @Override public String toString() { return "HttpTransport.Request[content=REDACTED]"; }
    }
}
