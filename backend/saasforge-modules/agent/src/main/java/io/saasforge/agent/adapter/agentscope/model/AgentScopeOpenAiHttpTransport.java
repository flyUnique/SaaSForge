package io.saasforge.agent.adapter.agentscope.model;

import io.saasforge.ai.adapter.provider.openaicompatible.OpenAiEnvironmentGateway;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.common.http.BoundedHttpResponseBodies;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.agentscope.core.model.transport.HttpRequest;
import io.agentscope.core.model.transport.HttpResponse;
import io.agentscope.core.model.transport.HttpTransport;
import io.agentscope.core.model.transport.HttpTransportException;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Function;

final class AgentScopeOpenAiHttpTransport implements HttpTransport {
    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    private static final JsonMapper JSON = new JsonMapper();

    @FunctionalInterface
    private interface Authorization {
        HttpResponse send(Function<ProviderHttpCredentials.Lease, HttpResponse> action);
    }

    private final HttpClient client;
    private final URI endpoint;
    private final AiModelProfile profile;
    private final Duration timeout;
    private final Authorization authorization;

    AgentScopeOpenAiHttpTransport(ProviderHttpCredentials credentials, ProviderHttpCredentials.Route route,
            AgentScopeModelObservation.HttpAttempt attempt, AiModelProfile profile, Duration timeout) {
        this(credentials.httpClient(), route.endpoint(), profile, timeout,
                action -> credentials.use(new ProviderHttpCredentials.Request(route, attempt,
                        ProviderHttpCredentials.Operation.AGENT_MODEL, profile.code(), profile.modelName(), timeout), action));
    }

    AgentScopeOpenAiHttpTransport(OpenAiEnvironmentGateway gateway, AiModelProfile profile, Duration timeout) {
        this(gateway.httpClient(), gateway.chatCompletions(true), profile, timeout,
                action -> action.apply(gateway.lease(gateway.chatCompletions(true), timeout)));
    }

    private AgentScopeOpenAiHttpTransport(HttpClient client, URI endpoint, AiModelProfile profile, Duration timeout,
            Authorization authorization) {
        if (client.followRedirects() != HttpClient.Redirect.NEVER) throw new ProviderHttpCredentials.Denied();
        this.client = client;
        this.endpoint = endpoint;
        this.profile = profile;
        this.timeout = timeout;
        this.authorization = authorization;
    }

    @Override
    public HttpResponse execute(HttpRequest request) {
        try {
            if (!"POST".equals(request.getMethod()) || !endpoint.equals(ProviderHttpCredentials.Route.canonicalEndpoint(URI.create(request.getUrl())))
                    || !profile.modelName().equals(JSON.readTree(request.getBody()).path("model").asText())) {
                throw new ProviderHttpCredentials.Denied();
            }
            return authorization.send(lease -> send(request, lease));
        } catch (RuntimeException failure) {
            if (failure instanceof HttpTransportException safe) throw safe;
            throw new HttpTransportException("AGENT_MODEL_PROVIDER_TRANSPORT_REFUSED");
        }
    }

    private HttpResponse send(HttpRequest request, ProviderHttpCredentials.Lease lease) {
        var outgoing = java.net.http.HttpRequest.newBuilder(endpoint)
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(request.getBody()));
        request.getHeaders().forEach((name, value) -> {
            if (name.equalsIgnoreCase("Content-Type") || name.equalsIgnoreCase("Accept")
                    || name.equalsIgnoreCase("User-Agent") && io.agentscope.core.Version.getUserAgent().equals(value)) {
                outgoing.header(name, value);
            }
        });
        String authorization = lease.dispatch(endpoint, Thread.currentThread()::isInterrupted);
        Duration remaining = lease.remaining();
        if (remaining.isZero() || remaining.isNegative()) throw new ProviderHttpCredentials.Denied();
        try {
            var response = client.send(outgoing.timeout(remaining.compareTo(timeout) < 0 ? remaining : timeout)
                    .header("Authorization", authorization).build(), BoundedHttpResponseBodies.bytes(MAX_RESPONSE_BYTES));
            lease.returned();
            String body = response.statusCode() >= 200 && response.statusCode() < 300
                    ? new String(response.body(), StandardCharsets.UTF_8) : "";
            lease.requireNoEcho(body);
            if (!body.isEmpty()) inspectEcho(JSON.readTree(body), lease);
            return HttpResponse.builder().statusCode(response.statusCode()).body(body).build();
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new HttpTransportException("AGENT_MODEL_PROVIDER_INTERRUPTED");
        } catch (IOException failed) {
            throw new HttpTransportException("AGENT_MODEL_PROVIDER_OUTCOME_UNKNOWN");
        }
    }

    private static void inspectEcho(tools.jackson.databind.JsonNode node, ProviderHttpCredentials.Lease lease) {
        if (node == null) return;
        if (node.isTextual()) lease.requireNoEcho(node.asText());
        if (node.isObject()) node.propertyNames().forEach(lease::requireNoEcho);
        node.forEach(child -> inspectEcho(child, lease));
    }

    @Override
    public Flux<String> stream(HttpRequest request) {
        // This SDK model is explicitly configured for non-streaming Chat Completions.
        return Flux.error(new HttpTransportException("AGENT_MODEL_PROVIDER_STREAM_UNSUPPORTED"));
    }

    @Override
    public void close() { }
}
