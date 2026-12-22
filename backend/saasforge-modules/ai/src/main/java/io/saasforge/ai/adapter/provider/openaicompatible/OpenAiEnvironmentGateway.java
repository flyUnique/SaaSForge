package io.saasforge.ai.adapter.provider.openaicompatible;

import io.saasforge.common.http.HttpCredentialEchoGuard;
import io.saasforge.common.http.ProviderHttpCredentials;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Direct OpenAI-compatible connection configured by the service operator. */
public final class OpenAiEnvironmentGateway {
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .proxy(HttpClient.Builder.NO_PROXY)
            .build();

    private final URI standardEndpoint;
    private final URI agentEndpoint;
    private final URI modelsEndpoint;
    private final String apiKey;

    public OpenAiEnvironmentGateway(String baseUrl, String apiKey) {
        if (baseUrl == null || baseUrl.isBlank()) throw new IllegalArgumentException("AI gateway URL is required");
        try {
            var uri = ProviderHttpCredentials.Route.canonicalEndpoint(URI.create(baseUrl));
            this.standardEndpoint = OpenAiCompatibleModelProvider.chatCompletionsUri(uri);
            this.agentEndpoint = OpenAiCompatibleModelProvider.agentScopeChatCompletionsUri(uri);
            this.modelsEndpoint = standardEndpoint.resolve("../models");
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("AI gateway URL must use HTTPS or loopback HTTP without embedded credentials");
        }
        if (apiKey == null || apiKey.isEmpty() || apiKey.chars().anyMatch(character -> character < 33 || character > 126)) {
            throw new IllegalArgumentException("AI gateway API key must be a single token");
        }
        this.apiKey = apiKey;
    }

    public URI chatCompletions(boolean agent) {
        return agent ? agentEndpoint : standardEndpoint;
    }

    public URI models() {
        return modelsEndpoint;
    }

    public HttpClient httpClient() {
        return CLIENT;
    }

    public ProviderHttpCredentials.Lease lease(URI endpoint, Duration timeout) {
        if (!standardEndpoint.equals(endpoint) && !agentEndpoint.equals(endpoint) && !modelsEndpoint.equals(endpoint)) {
            throw new ProviderHttpCredentials.Denied();
        }
        return new EnvironmentLease(endpoint, timeout, apiKey);
    }

    private static final class EnvironmentLease implements ProviderHttpCredentials.Lease {
        private final URI endpoint;
        private final Duration timeout;
        private final String authorization;
        private final HttpCredentialEchoGuard echo;

        EnvironmentLease(URI endpoint, Duration timeout, String apiKey) {
            this.endpoint = endpoint;
            this.timeout = timeout;
            this.authorization = "Bearer " + apiKey;
            this.echo = new HttpCredentialEchoGuard(apiKey);
        }

        @Override
        public Duration remaining() { return timeout; }

        @Override
        public String dispatch(URI target, BooleanSupplier cancelled) {
            if (cancelled.getAsBoolean() || !endpoint.equals(target)) throw new ProviderHttpCredentials.Denied();
            return authorization;
        }

        @Override
        public void requireNoEcho(String response) { echo.requireNoEcho(response); }

        @Override
        public void delta(String fragment, Consumer<String> listener) { echo.delta(fragment, listener); }

        @Override
        public void finishDeltas(Consumer<String> listener) { echo.finish(listener); }

        @Override
        public void returned() { }
    }
}
