package io.saasforge.common.http;

import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.config.TlsConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultHostnameVerifier;
import org.apache.hc.client5.http.ssl.SSLConnectionSocketFactoryBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.util.Timeout;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Original hostname TLS + pinned approved DNS, direct sockets, no redirects, cookies or library
 * retries.
 */
public final class BoundedPinnedHttpTransport {
    public static final int MAX_REQUEST_BYTES = 2 * 1024 * 1024;
    private final javax.net.ssl.SSLContext sslContext;
    public BoundedPinnedHttpTransport() { this(defaultSslContext()); }
    public BoundedPinnedHttpTransport(javax.net.ssl.SSLContext sslContext) { this.sslContext = java.util.Objects.requireNonNull(sslContext); }
    private static javax.net.ssl.SSLContext defaultSslContext() {
        try { return javax.net.ssl.SSLContext.getDefault(); }
        catch (java.security.NoSuchAlgorithmException failure) { throw new IllegalStateException("HTTP_TLS_UNAVAILABLE"); }
    }

    public record Request(
            java.net.URI uri,
            java.util.List<InetAddress> approvedAddresses,
            java.util.Map<String, String> headers,
            byte[] body,
            java.time.Duration timeout,
            int maxResponseBytes,
            java.util.Set<String> responseHeaderNames) {
        public Request(
                java.net.URI uri,
                java.util.List<InetAddress> approvedAddresses,
                java.util.Map<String, String> headers,
                byte[] body,
                java.time.Duration timeout,
                int maxResponseBytes) {
            this(
                    uri,
                    approvedAddresses,
                    headers,
                    body,
                    timeout,
                    maxResponseBytes,
                    java.util.Set.of());
        }

        public Request {
            responseHeaderNames = java.util.Set.copyOf(responseHeaderNames);
            approvedAddresses = java.util.List.copyOf(approvedAddresses);
            headers = java.util.Map.copyOf(headers);
            body = body.clone();
            require(
                    uri != null
                            && uri.getHost() != null
                            && !approvedAddresses.isEmpty()
                            && timeout != null
                            && !timeout.isZero()
                            && !timeout.isNegative()
                            && timeout.compareTo(java.time.Duration.ofSeconds(300)) <= 0
                            && maxResponseBytes > 0
                            && maxResponseBytes <= 16 * 1024 * 1024
                            && body.length <= MAX_REQUEST_BYTES,
                    "HTTP_REQUEST_INVALID");
        }

        @Override
        public String toString() { return "BoundedHttp[redacted]"; }

        @Override
        public byte[] body() {
            return body.clone();
        }
    }

    public record Response(int status, java.util.Map<String, String> headers, byte[] body) {
        public Response {
            headers = java.util.Map.copyOf(headers);
            body = body.clone();
        }

        @Override
        public String toString() { return "BoundedHttp[redacted]"; }

        @Override
        public byte[] body() {
            return body.clone();
        }
    }

    private static void require(boolean condition, String code) {
        if (!condition) {
            throw new IllegalStateException(code);
        }
    }

    private static final ScheduledExecutorService DEADLINES =
            Executors.newSingleThreadScheduledExecutor(
                    task -> {
                        Thread thread = new Thread(task, "bounded-http-deadline");
                        thread.setDaemon(true);
                        return thread;
                    });

    public static final class Failure extends IllegalStateException {
        private final Integer statusCode;
        public Failure(String code, Integer statusCode) { super(code); this.statusCode = statusCode; }
        public Integer statusCode() { return statusCode; }
    }

    public Response post(Request request) { return send("POST", request); }

    /** Revalidate an owned effect immediately before creating the connection. */
    public Response post(Request request, Runnable beforeSend) {
        return post(request, beforeSend, request::body);
    }

    /** The admitted body is materialized after the permit succeeds and before any socket opens. */
    public Response post(Request request, Runnable beforeSend, java.util.function.Supplier<byte[]> admittedBody) {
        return send("POST", request, java.util.Objects.requireNonNull(beforeSend), false, true,
                java.util.Objects.requireNonNull(admittedBody), java.util.Map::of);
    }

    /** Append authorization fields to the approved query after the owner confirms dispatch. */
    public Response postWithAdmittedQuery(Request request, Runnable beforeSend,
            java.util.function.Supplier<java.util.Map<String, String>> admittedQuery) {
        return send("POST", request, java.util.Objects.requireNonNull(beforeSend), false, true, request::body,
                java.util.Objects.requireNonNull(admittedQuery));
    }

    /** Receive status at the response headers and close the connection without reading the body. */
    public int postForStatus(Request request, Runnable beforeSend) {
        return send("POST", request, java.util.Objects.requireNonNull(beforeSend), true, false, request::body, java.util.Map::of).status();
    }

    public Response send(String method, Request request) {
        return send(method, request, () -> { }, false, false, request::body, java.util.Map::of);
    }

    /** The caller can use a received status even if the body cannot be read. */
    public Response sendRetainingResponseStatus(String method, Request request, java.util.function.IntConsumer responseHeaders) {
        return send(method, request, () -> { }, false, false, request::body, java.util.Map::of,
                MAX_REQUEST_BYTES, request.timeout(), ContentType.APPLICATION_JSON, java.util.Objects.requireNonNull(responseHeaders));
    }

    private Response send(String method, Request request, Runnable beforeSend, boolean statusOnly,
            boolean classifyConnectionFailure, java.util.function.Supplier<byte[]> body,
            java.util.function.Supplier<java.util.Map<String, String>> query) {

        return send(method, request, beforeSend, statusOnly, classifyConnectionFailure, body, query,
                MAX_REQUEST_BYTES, request.timeout(), ContentType.APPLICATION_JSON, null);
    }

    /** Dedicated owner protocols may explicitly admit a larger, already verified body. */
    public Response sendBounded(String method, Request request, byte[] body, int maxRequestBytes,
            java.time.Duration connectTimeout, Runnable beforeSend) {
        require(maxRequestBytes > 0 && maxRequestBytes <= 128 * 1024 * 1024 && body.length <= maxRequestBytes,
                "HTTP_REQUEST_INVALID");
        ContentType contentType = "application/octet-stream".equals(request.headers().get("Content-Type"))
                ? ContentType.APPLICATION_OCTET_STREAM : ContentType.APPLICATION_JSON;
        return send(method, request, beforeSend, false, false, () -> body, java.util.Map::of,
                maxRequestBytes, connectTimeout, contentType, null);
    }

    private Response send(String method, Request request, Runnable beforeSend, boolean statusOnly,
            boolean classifyConnectionFailure, java.util.function.Supplier<byte[]> body,
            java.util.function.Supplier<java.util.Map<String, String>> query, int maxRequestBytes,
            java.time.Duration connectTimeout, ContentType contentType, java.util.function.IntConsumer responseHeaders) {
        Timeout timeout = Timeout.of(request.timeout());
        var manager =
                PoolingHttpClientConnectionManagerBuilder.create()
                        .setDnsResolver(
                                new DnsResolver() {
                                    @Override
                                    public InetAddress[] resolve(String host)
                                            throws UnknownHostException {
                                        requireHost(host);
                                        return new InetAddress[] {
                                            request.approvedAddresses().getFirst()
                                        };
                                    }

                                    @Override
                                    public String resolveCanonicalHostname(String host)
                                            throws UnknownHostException {
                                        requireHost(host);
                                        return request.uri().getHost();
                                    }

                                    private void requireHost(String host)
                                            throws UnknownHostException {
                                        if (!request.uri().getHost().equalsIgnoreCase(host)) {
                                            throw new UnknownHostException("HTTP_HOST_DENIED");
                                        }
                                    }
                                })
                        .setSSLSocketFactory(
                                SSLConnectionSocketFactoryBuilder.create().setSslContext(sslContext)
                                        .setHostnameVerifier(new DefaultHostnameVerifier())
                                        .build())
                        .setDefaultTlsConfig(
                                TlsConfig.custom().setHandshakeTimeout(timeout).build())
                        .setMaxConnTotal(1)
                        .setMaxConnPerRoute(1)
                        .build();
        try (var client =
                HttpClients.custom()
                        .setConnectionManager(manager)
                        .setDefaultRequestConfig(
                                RequestConfig.custom()
                                        .setRedirectsEnabled(false)
                                        .setConnectTimeout(Timeout.of(connectTimeout))
                                        .setConnectionRequestTimeout(timeout)
                                        .setResponseTimeout(timeout)
                                        .build())
                        .disableRedirectHandling()
                        .disableAutomaticRetries()
                        .disableCookieManagement()
                        .disableAuthCaching()
                        .disableContentCompression()
                        .build()) {
            var http = new HttpUriRequestBase(method, request.uri());
            request.headers().forEach(http::setHeader);
            var cancellation =
                    DEADLINES.schedule(
                            http::cancel, request.timeout().toNanos(), TimeUnit.NANOSECONDS);
            try {
                beforeSend.run();
                try {
                    var admitted = query.get();
                    if (!admitted.isEmpty()) http.setUri(appendQuery(request.uri(), admitted));
                } catch (RuntimeException invalid) {
                    throw new Failure("HTTP_REQUEST_NOT_SENT", null);
                }
                if (!"GET".equals(method)) {
                    try {
                        byte[] bytes = body.get();
                        require(bytes != null && bytes.length <= maxRequestBytes, "HTTP_REQUEST_INVALID");
                        http.setEntity(new ByteArrayEntity(bytes, contentType));
                    } catch (RuntimeException invalid) {
                        throw new Failure("HTTP_REQUEST_NOT_SENT", null);
                    }
                }
                if (http.isCancelled() && classifyConnectionFailure) throw new Failure("HTTP_REQUEST_NOT_SENT", null);
                var response = client.execute(http);
                try {
                    if (responseHeaders != null) { responseHeaders.accept(response.getCode()); }
                    if (statusOnly) return new Response(response.getCode(), java.util.Map.of(), new byte[0]);
                    InputStream input =
                            response.getEntity() == null
                                    ? InputStream.nullInputStream()
                                    : response.getEntity().getContent();
                    byte[] bytes = input.readNBytes(request.maxResponseBytes() + 1);
                    if (bytes.length > request.maxResponseBytes()) throw new Failure("HTTP_RESPONSE_TOO_LARGE", response.getCode());
                    var headers = new LinkedHashMap<String, String>();
                    for (var header : response.getHeaders()) {
                        String name = header.getName().toLowerCase(Locale.ROOT);
                        if (request.responseHeaderNames().contains(name)) {
                            if (headers.putIfAbsent(name, header.getValue()) != null) {
                                throw new Failure("HTTP_RESPONSE_INVALID", response.getCode());
                            }
                        }
                    }
                    return new Response(response.getCode(), headers, bytes);
                } catch (java.io.IOException failure) {
                    if (responseHeaders != null) throw new Failure("HTTP_RESPONSE_BODY_UNAVAILABLE", response.getCode());
                    throw failure;
                } finally {
                    response.close(CloseMode.IMMEDIATE);
                }
            } catch (java.io.IOException failure) {
                if (classifyConnectionFailure && (failure instanceof java.net.ConnectException
                        || failure instanceof java.net.NoRouteToHostException)) {
                    throw new Failure("HTTP_CONNECTION_NOT_ESTABLISHED", null);
                }
                if (statusOnly && (http.isCancelled() || failure instanceof java.net.SocketTimeoutException)) {
                    throw new Failure("HTTP_TIMEOUT", null);
                }
                throw failure;
            } finally {
                cancellation.cancel(false);
            }
        } catch (java.io.IOException failure) {
            throw new Failure("HTTP_OUTCOME_UNKNOWN", null);
        }
    }

    private static java.net.URI appendQuery(java.net.URI uri, java.util.Map<String, String> fields) {
        if (fields.isEmpty()) return uri;
        require("https".equalsIgnoreCase(uri.getScheme()) && uri.getRawFragment() == null
                && uri.getRawUserInfo() == null, "HTTP_REQUEST_INVALID");
        var names = new java.util.HashSet<String>();
        if (uri.getRawQuery() != null) {
            for (String item : uri.getRawQuery().split("&", -1)) {
                String name = item.split("=", 2)[0];
                names.add(java.net.URLDecoder.decode(name, java.nio.charset.StandardCharsets.UTF_8).toLowerCase(Locale.ROOT));
            }
        }
        var result = new StringBuilder(uri.toASCIIString());
        String separator = uri.getRawQuery() == null ? "?" : "&";
        for (var field : fields.entrySet()) {
            String name = field.getKey();
            require(name.matches("[A-Za-z0-9_-]{1,64}") && names.add(name.toLowerCase(Locale.ROOT))
                    && field.getValue() != null, "HTTP_REQUEST_INVALID");
            result.append(separator).append(name).append('=')
                    .append(java.net.URLEncoder.encode(field.getValue(), java.nio.charset.StandardCharsets.UTF_8));
            separator = "&";
        }
        return java.net.URI.create(result.toString());
    }

}
