package io.saasforge.sandbox.e2b;

import io.saasforge.common.http.BoundedHttpResponseBodies;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;
import com.google.protobuf.Parser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class E2bConnectRpcTransport {

    private static final int HEADER_BYTES = 5;
    private static final int FLAG_COMPRESSED = 0x01;
    private static final int FLAG_END_STREAM = 0x02;
    private static final int KNOWN_FLAGS = FLAG_COMPRESSED | FLAG_END_STREAM;
    private static final ScheduledExecutorService STREAM_DEADLINES = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "e2b-stream-deadlines");
        thread.setDaemon(true);
        return thread;
    });

    private final HttpClient httpClient;
    private final Duration requestTimeout;
    private final int maxMessageBytes;
    private final Clock clock;
    private final boolean allowInsecureHttpForTests;
    private final ObjectMapper objectMapper;

    public E2bConnectRpcTransport(
            Duration requestTimeout,
            int maxMessageBytes,
            Clock clock,
            boolean allowInsecureHttpForTests
    ) {
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("requestTimeout must be positive");
        }
        if (maxMessageBytes <= 0) {
            throw new IllegalArgumentException("maxMessageBytes must be positive");
        }
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(requestTimeout)
                .build();
        this.requestTimeout = requestTimeout;
        this.maxMessageBytes = maxMessageBytes;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.allowInsecureHttpForTests = allowInsecureHttpForTests;
        this.objectMapper = new tools.jackson.databind.json.JsonMapper();
    }

    public <T extends MessageLite> T unary(
            Endpoint endpoint,
            String service,
            String method,
            MessageLite request,
            Parser<T> parser,
            Instant deadline
    ) {
        List<T> messages = exchange(endpoint, service, method, List.of(request), parser, deadline, false);
        if (messages.size() != 1) {
            throw protocol("E2B Connect unary response must contain exactly one message");
        }
        return messages.getFirst();
    }

    public <T extends MessageLite> List<T> serverStreaming(
            Endpoint endpoint,
            String service,
            String method,
            MessageLite request,
            Parser<T> parser,
            Instant deadline
    ) {
        return exchange(endpoint, service, method, List.of(request), parser, deadline, true);
    }

    public <T extends MessageLite> List<T> serverStreamingUntil(
            Endpoint endpoint,
            String service,
            String method,
            MessageLite request,
            Parser<T> parser,
            Instant deadline,
            Predicate<T> stopAfter
    ) {
        return streamUntil(endpoint, service, method, request, parser, deadline, stopAfter, false);
    }

    public <T extends MessageLite> List<T> pollStream(
            Endpoint endpoint, String service, String method, MessageLite request, Parser<T> parser,
            Instant deadline, Predicate<T> stopAfter
    ) {
        return streamUntil(endpoint, service, method, request, parser, deadline, stopAfter, true);
    }

    private <T extends MessageLite> List<T> streamUntil(
            Endpoint endpoint, String service, String method, MessageLite request, Parser<T> parser,
            Instant deadline, Predicate<T> stopAfter, boolean allowPartialOnDeadline
    ) {
        Objects.requireNonNull(endpoint, "endpoint must not be null");
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(parser, "parser must not be null");
        Objects.requireNonNull(stopAfter, "stopAfter must not be null");
        byte[] requestBytes = request.toByteArray();
        if (requestBytes.length > maxMessageBytes) {
            throw protocol("E2B Connect request exceeds the message size limit");
        }
        URI uri = endpoint.rpc(service, method, allowInsecureHttpForTests);
        HttpRequest httpRequest = request(endpoint, uri, frame(0, requestBytes), deadline, false);
        HttpResponse<InputStream> response;
        try {
            response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new E2bDataPlaneException("E2B Connect request was interrupted", exception, true);
        } catch (IOException exception) {
            throw new E2bDataPlaneException("E2B Connect request did not receive an authoritative response",
                    exception, true);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            closeQuietly(response.body());
            throw new E2bDataPlaneException("E2B Connect request failed", response.statusCode(),
                    "http_" + response.statusCode(), response.statusCode() >= 500 || response.statusCode() == 408);
        }
        long contentLength = response.headers().firstValueAsLong("Content-Length").orElse(-1L);
        if (contentLength > maximumResponseBytes()) {
            closeQuietly(response.body());
            throw protocol("E2B Connect response exceeds the message size limit");
        }
        List<T> messages = new ArrayList<>();
        AtomicBoolean expired = new AtomicBoolean();
        long remainingNanos = Math.max(1L, Duration.between(clock.instant(), deadline).toNanos());
        var timer = STREAM_DEADLINES.schedule(() -> {
            expired.set(true);
            closeQuietly(response.body());
        }, remainingNanos, TimeUnit.NANOSECONDS);
        try (InputStream input = response.body()) {
            return readUntil(input, parser, stopAfter, messages);
        } catch (IOException exception) {
            if (expired.get()) {
                if (allowPartialOnDeadline) { return List.copyOf(messages); }
                throw new E2bDataPlaneException("E2B Connect stream deadline expired", exception, true);
            }
            throw new E2bDataPlaneException("E2B Connect response stream failed", exception, true);
        } catch (E2bDataPlaneException exception) {
            if (expired.get()) {
                if (allowPartialOnDeadline) { return List.copyOf(messages); }
                throw new E2bDataPlaneException("E2B Connect stream deadline expired", exception, true);
            }
            throw exception;
        } finally {
            timer.cancel(false);
        }
    }

    public <T extends MessageLite> T clientStreaming(
            Endpoint endpoint,
            String service,
            String method,
            List<? extends MessageLite> requests,
            Parser<T> parser,
            Instant deadline
    ) {
        List<T> messages = exchange(endpoint, service, method, requests, parser, deadline, false);
        if (messages.size() != 1) {
            throw protocol("E2B Connect client-streaming response must contain exactly one message");
        }
        return messages.getFirst();
    }

    private <T extends MessageLite> List<T> exchange(
            Endpoint endpoint,
            String service,
            String method,
            List<? extends MessageLite> requests,
            Parser<T> parser,
            Instant deadline,
            boolean streaming
    ) {
        Objects.requireNonNull(endpoint, "endpoint must not be null");
        Objects.requireNonNull(requests, "requests must not be null");
        if (requests.isEmpty()) {
            throw new IllegalArgumentException("Connect request stream must not be empty");
        }
        Objects.requireNonNull(parser, "parser must not be null");
        URI uri = endpoint.rpc(service, method, allowInsecureHttpForTests);
        ByteArrayOutputStream requestBody = new ByteArrayOutputStream();
        for (MessageLite request : requests) {
            Objects.requireNonNull(request, "request stream must not contain null");
            byte[] requestBytes = request.toByteArray();
            if (requestBytes.length > maxMessageBytes) {
                throw protocol("E2B Connect request exceeds the message size limit");
            }
            byte[] framed = frame(0, requestBytes);
            if (requestBody.size() > maximumResponseBytes() - framed.length) {
                throw protocol("E2B Connect request stream exceeds the size limit");
            }
            requestBody.writeBytes(framed);
        }
        HttpRequest httpRequest = request(endpoint, uri, requestBody.toByteArray(), deadline, streaming);
        HttpResponse<byte[]> response;
        var responseStatus = new AtomicInteger();
        var boundedBody = BoundedHttpResponseBodies.bytes(Math.toIntExact(maximumResponseBytes()));
        try {
            response = httpClient.send(httpRequest, info -> {
                responseStatus.set(info.statusCode());
                return boundedBody.apply(info);
            });
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new E2bDataPlaneException("E2B Connect request was interrupted", exception, true);
        } catch (IOException exception) {
            if (BoundedHttpResponseBodies.exceedsBudget(exception)) {
                int status = responseStatus.get();
                if (status < 200 || status >= 300) throw httpFailure(status);
                throw protocol("E2B Connect response exceeds the message size limit");
            }
            throw new E2bDataPlaneException("E2B Connect request did not receive an authoritative response",
                    exception, true);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw httpFailure(response.statusCode());
        }
        long contentLength = response.headers().firstValueAsLong("Content-Length").orElse(-1L);
        if (contentLength > maximumResponseBytes()) {
            throw protocol("E2B Connect response exceeds the message size limit");
        }
        return decode(response.body(), parser, streaming);
    }

    private static E2bDataPlaneException httpFailure(int status) {
        return new E2bDataPlaneException("E2B Connect request failed", status,
                "http_" + status, status >= 500 || status == 408);
    }

    private HttpRequest request(
            Endpoint endpoint,
            URI uri,
            byte[] body,
            Instant deadline,
            boolean longLivedStream
    ) {
        return HttpRequest.newBuilder(uri)
                .timeout(operationTimeout(deadline, longLivedStream))
                .header("Content-Type", "application/connect+proto")
                .header("Accept", "application/connect+proto")
                .header("Connect-Protocol-Version", "1")
                .header("Authorization", "Basic " + java.util.Base64.getEncoder().encodeToString(
                        (endpoint.username() + ":").getBytes(StandardCharsets.US_ASCII)))
                .header("X-Access-Token", endpoint.accessToken())
                .header("E2B-Traffic-Access-Token", endpoint.trafficToken())
                .header("E2b-Sandbox-Id", endpoint.sandboxId())
                .header("E2b-Sandbox-Port", Integer.toString(E2bEndpointResolver.ENVD_PORT))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
    }

    private <T extends MessageLite> List<T> readUntil(
            InputStream input,
            Parser<T> parser,
            Predicate<T> stopAfter,
            List<T> messages
    ) throws IOException {
        long totalBytes = 0L;
        while (true) {
            byte[] header = input.readNBytes(HEADER_BYTES);
            if (header.length == 0) {
                throw protocol("E2B Connect response is missing the end-stream frame");
            }
            if (header.length != HEADER_BYTES) {
                throw protocol("E2B Connect response contains a truncated frame header");
            }
            int flags = Byte.toUnsignedInt(header[0]);
            int length = ByteBuffer.wrap(header, 1, 4).getInt();
            if ((flags & ~KNOWN_FLAGS) != 0 || (flags & FLAG_COMPRESSED) != 0) {
                throw protocol("E2B Connect response contains unsupported frame flags");
            }
            if (length < 0 || length > maxMessageBytes) {
                throw protocol("E2B Connect frame exceeds the message size limit");
            }
            totalBytes += HEADER_BYTES + (long) length;
            if (totalBytes > maximumResponseBytes()) {
                throw protocol("E2B Connect response exceeds the message size limit");
            }
            byte[] body = input.readNBytes(length);
            if (body.length != length) {
                throw protocol("E2B Connect response contains a truncated frame");
            }
            if ((flags & FLAG_END_STREAM) != 0) {
                verifyEndStream(body);
                return List.copyOf(messages);
            }
            T message;
            try {
                message = parser.parseFrom(body);
            } catch (InvalidProtocolBufferException exception) {
                throw new E2bDataPlaneException("E2B Connect response is not valid protobuf",
                        exception, false);
            }
            messages.add(message);
            if (stopAfter.test(message)) {
                return List.copyOf(messages);
            }
        }
    }

    private <T extends MessageLite> List<T> decode(byte[] bytes, Parser<T> parser, boolean streaming) {
        if (bytes.length > maximumResponseBytes()) {
            throw protocol("E2B Connect response exceeds the message size limit");
        }
        List<T> messages = new ArrayList<>();
        int offset = 0;
        boolean ended = false;
        while (offset < bytes.length) {
            if (bytes.length - offset < HEADER_BYTES) {
                throw protocol("E2B Connect response contains a truncated frame header");
            }
            int flags = Byte.toUnsignedInt(bytes[offset]);
            int length = ByteBuffer.wrap(bytes, offset + 1, 4).getInt();
            offset += HEADER_BYTES;
            if ((flags & ~KNOWN_FLAGS) != 0) {
                throw protocol("E2B Connect response contains unsupported frame flags");
            }
            if ((flags & FLAG_COMPRESSED) != 0) {
                throw protocol("E2B Connect response compression is unsupported");
            }
            if (length < 0 || length > maxMessageBytes) {
                throw protocol("E2B Connect frame exceeds the message size limit");
            }
            if (bytes.length - offset < length) {
                throw protocol("E2B Connect response contains a truncated frame");
            }
            byte[] body = java.util.Arrays.copyOfRange(bytes, offset, offset + length);
            offset += length;
            if ((flags & FLAG_END_STREAM) != 0) {
                if (ended || offset != bytes.length) {
                    throw protocol("E2B Connect end-stream frame must be last");
                }
                ended = true;
                verifyEndStream(body);
            } else {
                try {
                    messages.add(parser.parseFrom(body));
                } catch (InvalidProtocolBufferException exception) {
                    throw new E2bDataPlaneException("E2B Connect response is not valid protobuf",
                            exception, false);
                }
            }
        }
        if (!ended) {
            throw protocol("E2B Connect response is missing the end-stream frame");
        }
        if (!streaming && messages.size() > 1) {
            throw protocol("E2B Connect unary response contains multiple messages");
        }
        return List.copyOf(messages);
    }

    private void verifyEndStream(byte[] body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode error = root.path("error");
            if (!error.isMissingNode() && !error.isNull()) {
                String code = safeCode(error.path("code").asText("unknown"));
                throw new E2bDataPlaneException("E2B Connect request failed with " + code,
                        200, code, false);
            }
        } catch (E2bDataPlaneException exception) {
            throw exception;
        } catch (JacksonException exception) {
            throw new E2bDataPlaneException("E2B Connect end-stream metadata is malformed", exception, false);
        }
    }

    private Duration operationTimeout(Instant deadline, boolean longLivedStream) {
        Objects.requireNonNull(deadline, "deadline must not be null");
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (remaining.isZero() || remaining.isNegative()) {
            throw new E2bDataPlaneException("E2B Connect operation deadline has expired", 0,
                    "deadline_exceeded", false);
        }
        if (longLivedStream) {
            return remaining;
        }
        return remaining.compareTo(requestTimeout) < 0 ? remaining : requestTimeout;
    }

    private long maximumResponseBytes() {
        return Math.min(128L * 1024L * 1024L, Math.multiplyExact(maxMessageBytes + (long) HEADER_BYTES, 64L));
    }

    private static void closeQuietly(InputStream input) {
        try {
            input.close();
        } catch (IOException ignored) {
        }
    }

    private static byte[] frame(int flags, byte[] body) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream(HEADER_BYTES + body.length);
            output.write(flags);
            output.write(ByteBuffer.allocate(4).putInt(body.length).array());
            output.write(body);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("failed to encode E2B Connect frame", exception);
        }
    }

    private static String safeCode(String value) {
        String normalized = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
        return normalized.isBlank() ? "unknown" : normalized.substring(0, Math.min(normalized.length(), 64));
    }

    private static E2bDataPlaneException protocol(String message) {
        return new E2bDataPlaneException(message, 0, "protocol_error", false);
    }

    public record Endpoint(URI baseUri, String sandboxId, String accessToken, String trafficToken, String username) {

        public Endpoint(URI baseUri, String sandboxId, String accessToken, String trafficToken) {
            this(baseUri, sandboxId, accessToken, trafficToken, "user");
        }

        Endpoint asRoot() { return new Endpoint(baseUri, sandboxId, accessToken, trafficToken, "root"); }

        public Endpoint {
            Objects.requireNonNull(baseUri, "baseUri must not be null");
            sandboxId = requireSafeText(sandboxId, "sandboxId");
            accessToken = requireSafeText(accessToken, "accessToken");
            trafficToken = requireSafeText(trafficToken, "trafficToken");
            if (!"user".equals(username) && !"root".equals(username)) {
                throw new IllegalArgumentException("E2B execution user must be fixed by the adapter");
            }
            if (baseUri.getScheme() == null || baseUri.getHost() == null || baseUri.getUserInfo() != null
                    || baseUri.getQuery() != null || baseUri.getFragment() != null) {
                throw new IllegalArgumentException("baseUri must be an absolute origin URI");
            }
        }

        private URI rpc(String service, String method, boolean allowInsecureHttpForTests) {
            String scheme = baseUri.getScheme().toLowerCase(Locale.ROOT);
            boolean loopback = "127.0.0.1".equals(baseUri.getHost()) || "localhost".equals(baseUri.getHost());
            if (!"https".equals(scheme) && !(allowInsecureHttpForTests && "http".equals(scheme) && loopback)) {
                throw new IllegalArgumentException("E2B data-plane endpoint must use HTTPS");
            }
            String expectedPrefix = E2bEndpointResolver.ENVD_PORT + "-"
                    + sandboxId.toLowerCase(Locale.ROOT) + ".";
            if ("https".equals(scheme)
                    && !baseUri.getHost().toLowerCase(Locale.ROOT).startsWith(expectedPrefix)) {
                throw new IllegalArgumentException("E2B data-plane endpoint does not belong to the sandbox");
            }
            String safeService = rpcName(service, "service");
            String safeMethod = rpcName(method, "method");
            String origin = baseUri.getScheme() + "://" + baseUri.getAuthority();
            return URI.create(origin + "/" + safeService + "/" + safeMethod);
        }

        @Override
        public String toString() {
            return "Endpoint[baseUri=" + baseUri + ", sandboxId=" + sandboxId
                    + ", accessToken=REDACTED, trafficToken=REDACTED]";
        }

        private static String rpcName(String value, String name) {
            if (value == null || !value.matches("[A-Za-z][A-Za-z0-9_.]{0,127}")) {
                throw new IllegalArgumentException(name + " must be a safe RPC name");
            }
            return value;
        }

        private static String requireSafeText(String value, String name) {
            if (value == null || value.isBlank() || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
                throw new IllegalArgumentException(name + " must not be blank or contain line breaks");
            }
            return value;
        }
    }
}
