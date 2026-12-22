package io.saasforge.app.agent.mcp;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.config.TlsConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultHostnameVerifier;
import org.apache.hc.client5.http.ssl.SSLConnectionSocketFactoryBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.util.Timeout;

import java.io.BufferedReader;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Original-host TLS and validated DNS pinning, following the e-sign transfer transport. */
public final class PinnedAgentMcpHttpTransport implements StreamableHttpAgentMcpClient.JsonRpcHttpTransport {
    private static final ObjectMapper MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final ScheduledExecutorService DEADLINES = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "agent-mcp-deadlines");
        thread.setDaemon(true);
        return thread;
    });

    private final javax.net.ssl.SSLContext sslContext;

    public PinnedAgentMcpHttpTransport() {
        this(null);
    }

    PinnedAgentMcpHttpTransport(javax.net.ssl.SSLContext sslContext) {
        this.sslContext = sslContext;
    }

    @Override
    public StreamableHttpAgentMcpClient.HttpTransportResponse post(StreamableHttpAgentMcpClient.HttpTransportRequest request) {
        return exchange(request, new ServerMessageBudget(), false, request.deadlineNanos());
    }

    private StreamableHttpAgentMcpClient.HttpTransportResponse exchange(
            StreamableHttpAgentMcpClient.HttpTransportRequest request, ServerMessageBudget budget, boolean serverReply,
            long deadline) {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
            throw new AgentMcpClientException("MCP_DEADLINE_EXCEEDED");
        }
        Timeout timeout = Timeout.of(Duration.ofNanos(remaining));
        var manager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(new PinnedDnsResolver(request.uri().getHost(), request.approvedAddresses()))
                .setSSLSocketFactory(SSLConnectionSocketFactoryBuilder.create().setSslContext(sslContext)
                        .setHostnameVerifier(new DefaultHostnameVerifier()).build())
                .setDefaultTlsConfig(TlsConfig.custom().setHandshakeTimeout(timeout).build())
                .setMaxConnTotal(1).setMaxConnPerRoute(1).build();
        StreamableHttpAgentMcpClient.HttpTransportResponse result;
        try (var client = HttpClients.custom().setConnectionManager(manager)
                .setDefaultRequestConfig(RequestConfig.custom().setRedirectsEnabled(false)
                        .setConnectTimeout(timeout).setConnectionRequestTimeout(timeout).setResponseTimeout(timeout).build())
                .disableRedirectHandling().disableAutomaticRetries().disableCookieManagement().disableAuthCaching()
                .disableContentCompression().build()) {
            HttpUriRequestBase http = new HttpUriRequestBase(request.method(), request.uri());
            request.headers().forEach(http::setHeader);
            if ("POST".equals(request.method())) {
                http.setEntity(new StringEntity(request.body(), ContentType.APPLICATION_JSON));
            }
            var cancellation = DEADLINES.schedule(http::cancel,
                    Math.max(1L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            try {
                // Response-handler execute() consumes/drains entities after the handler returns. Own the
                // response lifecycle instead: a matched SSE result or rejection terminates the socket immediately.
                requireBeforeDeadline(deadline);
                var response = client.execute(http);
                try {
                    requireBeforeDeadline(deadline);
                    String contentType = header(response, "Content-Type");
                    String sessionId = header(response, "Mcp-Session-Id");
                    String body;
                    if (serverReply) {
                        // Responses to our server-request replies are HTTP acknowledgements, never a new RPC stream.
                        body = "";
                    } else {
                        InputStream input = new BoundedResponseInputStream(response.getEntity() == null
                                ? InputStream.nullInputStream() : response.getEntity().getContent(), request.maxResponseBytes());
                        body = contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith("text/event-stream")
                                ? readEvents(input, request, sessionId, deadline, budget)
                                : new String(input.readAllBytes(), StandardCharsets.UTF_8);
                    }
                    result = new StreamableHttpAgentMcpClient.HttpTransportResponse(response.getCode(), contentType,
                            body, sessionId);
                } finally {
                    response.close(CloseMode.IMMEDIATE);
                }
            } finally {
                cancellation.cancel(false);
            }
        } catch (AgentMcpClientException exception) {
            throw exception;
        } catch (java.io.IOException exception) {
            requireBeforeDeadline(deadline);
            throw new AgentMcpClientException("MCP_NETWORK_ERROR");
        }
        requireBeforeDeadline(deadline);
        return result;
    }

    private static void requireBeforeDeadline(long deadline) {
        if (deadline - System.nanoTime() <= 0) {
            throw new AgentMcpClientException("MCP_DEADLINE_EXCEEDED");
        }
    }

    private String readEvents(InputStream input, StreamableHttpAgentMcpClient.HttpTransportRequest request,
            String sessionId, long deadline, ServerMessageBudget budget) throws IOException {
        JsonNode outgoing = request.body().isBlank() ? MAPPER.nullNode() : MAPPER.readTree(request.body());
        JsonNode expectedId = outgoing.get("id");
        BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
        StringBuilder received = new StringBuilder();
        StringBuilder data = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            requireBeforeDeadline(deadline);
            received.append(line).append('\n');
            if (!line.isEmpty()) {
                if (line.startsWith("data:")) {
                    if (!data.isEmpty()) {
                        data.append('\n');
                    }
                    data.append(line.substring(5).stripLeading());
                }
                continue;
            }
            if (data.isEmpty()) {
                continue;
            }
            JsonNode message = MAPPER.readTree(data.toString());
            data.setLength(0);
            if (message == null || !message.isObject() || !"2.0".equals(message.path("jsonrpc").asText())) {
                throw new AgentMcpClientException("MCP_RESPONSE_INVALID");
            }
            if (!message.has("method") && expectedId != null && expectedId.equals(message.get("id"))
                    && (message.has("result") ^ message.has("error"))) {
                return received.toString();
            }
            budget.receive();
            if (message.has("method") && message.has("id")) {
                if (expectedId == null) {
                    throw new AgentMcpClientException("MCP_SERVER_REQUEST_UNEXPECTED");
                }
                replyToServerRequest(request, outgoing, message, sessionId, deadline, budget);
            }
        }
        requireBeforeDeadline(deadline);
        throw new AgentMcpClientException("MCP_RESPONSE_ID_MISMATCH");
    }

    private void replyToServerRequest(StreamableHttpAgentMcpClient.HttpTransportRequest request, JsonNode outgoing,
            JsonNode message, String responseSessionId, long deadline, ServerMessageBudget budget) {
        JsonNode id = message.get("id");
        if ((!id.isTextual() && !id.isIntegralNumber()) || !message.path("method").isTextual()
                || message.has("result") || message.has("error")) {
            throw new AgentMcpClientException("MCP_SERVER_REQUEST_INVALID");
        }
        budget.reply();
        var reply = MAPPER.createObjectNode().put("jsonrpc", "2.0");
        reply.set("id", id);
        if ("ping".equals(message.path("method").asText())) {
            reply.putObject("result");
        } else {
            reply.putObject("error").put("code", -32601).put("message", "Method not supported");
        }
        var headers = new LinkedHashMap<String, String>();
        if (request.serverReplyCredentials() == null) {
            headers.putAll(request.headers());
        } else {
            for (String key : List.of("Content-Type", "Accept", "Mcp-Protocol-Version", "Mcp-Session-Id")) {
                if (request.headers().containsKey(key)) headers.put(key, request.headers().get(key));
            }
        }
        // Initialization may already assign the session in the still-open HTTP response headers.
        // Other responses cannot replace the session chosen by the protocol client.
        if ("initialize".equals(outgoing.path("method").asText()) && responseSessionId != null) {
            if (!responseSessionId.matches("[\\x21-\\x7E]{1,256}")) {
                throw new AgentMcpClientException("MCP_SESSION_INVALID");
            }
            headers.put("Mcp-Session-Id", responseSessionId);
        }
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
            throw new AgentMcpClientException("MCP_DEADLINE_EXCEEDED");
        }
        var authorization = request.serverReplyCredentials();
        var acknowledgement = authorization == null
                ? reply(request, reply, headers, Duration.ofNanos(remaining), deadline, budget)
                : authorization.dispatch(Duration.ofNanos(remaining), (authentication, permitTime) -> {
                    var secrets = new AgentMcpResponseSecrets(authentication);
                    if (secrets.contains(headers.get("Mcp-Session-Id"))) {
                        throw new AgentMcpClientException("MCP_SESSION_INVALID");
                    }
                    if (secrets.contains(id.asText())) {
                        throw new AgentMcpClientException("MCP_SERVER_REQUEST_INVALID");
                    }
                    headers.putAll(authentication);
                    return reply(request, reply, headers, permitTime, deadline, budget);
                });
        if (acknowledgement.statusCode() != 202) {
            throw new AgentMcpClientException("MCP_SERVER_REPLY_REJECTED");
        }
    }

    private StreamableHttpAgentMcpClient.HttpTransportResponse reply(
            StreamableHttpAgentMcpClient.HttpTransportRequest request, JsonNode body, Map<String, String> headers,
            Duration permitTime, long deadline, ServerMessageBudget budget) {
        long replyDeadline = Math.min(deadline, System.nanoTime() + permitTime.toNanos());
        return exchange(new StreamableHttpAgentMcpClient.HttpTransportRequest(request.uri(), headers, body.toString(),
                permitTime, request.approvedAddresses(), "POST"), budget, true, replyDeadline);
    }

    private static final class ServerMessageBudget {
        private int messages;
        private int replies;

        private void receive() {
            if (++messages > 256) {
                throw new AgentMcpClientException("MCP_SERVER_MESSAGE_LIMIT");
            }
        }

        private void reply() {
            if (++replies > 32) {
                throw new AgentMcpClientException("MCP_SERVER_REQUEST_LIMIT");
            }
        }
    }

    /** Stream decoding and every error path share the same byte bound; close is owned by the HTTP response. */
    private static final class BoundedResponseInputStream extends FilterInputStream {
        private final int maxBytes;
        private int bytes;

        private BoundedResponseInputStream(InputStream input, int maxBytes) {
            super(input);
            this.maxBytes = maxBytes;
        }

        @Override
        public int read() throws IOException {
            int value = in.read();
            if (value != -1) {
                account(1);
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int count = in.read(buffer, offset,
                    Math.min(length, maxBytes - bytes + 1));
            if (count > 0) {
                account(count);
            }
            return count;
        }

        private void account(int count) {
            bytes += count;
            if (bytes > maxBytes) {
                throw new AgentMcpClientException("MCP_RESPONSE_TOO_LARGE");
            }
        }
    }

    private static String header(org.apache.hc.core5.http.HttpMessage response, String name) {
        var value = response.getFirstHeader(name);
        return value == null ? null : value.getValue();
    }

    static final class PinnedDnsResolver implements DnsResolver {
        private final String host;
        private final InetAddress address;

        PinnedDnsResolver(String host, List<InetAddress> addresses) {
            if (host == null || addresses.isEmpty()) {
                throw new AgentMcpClientException("MCP_EGRESS_ADDRESS_DENIED");
            }
            this.host = host;
            this.address = addresses.getFirst();
        }

        @Override public InetAddress[] resolve(String requested) throws UnknownHostException {
            requireHost(requested);
            return new InetAddress[] {address};
        }
        @Override public String resolveCanonicalHostname(String requested) throws UnknownHostException {
            requireHost(requested);
            return host;
        }
        private void requireHost(String requested) throws UnknownHostException {
            if (!host.equalsIgnoreCase(requested)) {
                throw new UnknownHostException("unapproved MCP host");
            }
        }
    }
}
