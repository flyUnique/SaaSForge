package io.saasforge.ai.adapter.provider.openaicompatible;

import io.saasforge.common.http.BoundedHttpResponseBodies;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.common.http.ProviderHttpCredentials.Lease;
import io.saasforge.common.http.ProviderHttpCredentials.Operation;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import tools.jackson.core.JacksonException;
import tools.jackson.core.exc.UnexpectedEndOfInputException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.ai.port.AiContentPart;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiMessageRole;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiNativeProviderBinding;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiProviderCapability;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public class OpenAiCompatibleModelProvider implements AiModelProvider {

    public static final String PROTOCOL_CODE = "openai-compatible";
    private static final int MAX_JSON_RESPONSE_BYTES = 2 * 1024 * 1024;
    private static final String STRUCTURED_OUTPUT_SCHEMA_NAME = "saasforge_structured_output";
    private static final Set<AiProviderCapability> CAPABILITIES = Set.of(
            AiProviderCapability.MULTI_MESSAGE,
            AiProviderCapability.STRUCTURED_OUTPUT,
            AiProviderCapability.TOKEN_STREAMING
    );

    private final String providerCode;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final URI chatCompletionsUri;
    private final ProviderHttpCredentials.Route route;
    private final ProviderHttpCredentials credentials;
    private final String localFunctionKey;
    private final OpenAiEnvironmentGateway environmentGateway;
    private final AiNativeProviderBinding nativeBinding;

    OpenAiCompatibleModelProvider(
            HttpClient httpClient,
            ObjectMapper objectMapper,
            URI baseUrl,
            String apiKey
    ) {
        this(PROTOCOL_CODE, httpClient, objectMapper, baseUrl, apiKey);
    }

    private OpenAiCompatibleModelProvider(
            String providerCode,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            URI baseUrl,
            String apiKey
    ) {
        this(providerCode, httpClient, objectMapper, chatCompletionsUri(baseUrl), null, null, apiKey, null);
    }

    /** Factory for isolated protocol fixtures. Production LOCAL dispatch uses the registered route constructor. */
    public static OpenAiCompatibleModelProvider forLocalFunction(String providerCode, HttpClient client,
            ObjectMapper json, URI baseUrl, String localKey) {
        return new OpenAiCompatibleModelProvider(providerCode, client, json, baseUrl, localKey);
    }

    public static OpenAiCompatibleModelProvider forEnvironmentGateway(String providerCode, ObjectMapper mapper,
            OpenAiEnvironmentGateway gateway) {
        return new OpenAiCompatibleModelProvider(providerCode, gateway.httpClient(), mapper, gateway.chatCompletions(false),
                null, null, null, gateway);
    }

    public OpenAiCompatibleModelProvider(HttpClient httpClient, ObjectMapper objectMapper,
            ProviderHttpCredentials.Route route, ProviderHttpCredentials credentials) {
        this(route.code(), httpClient, objectMapper, route.endpoint(), route, credentials, null, null);
        if (route.protocol() != ProviderHttpCredentials.Protocol.OPENAI_COMPATIBLE
                && route.protocol() != ProviderHttpCredentials.Protocol.MANAGED_FUNCTION_OPENAI
                || httpClient.followRedirects() != HttpClient.Redirect.NEVER) {
            throw new IllegalArgumentException("AI_PROVIDER_TRANSPORT_INVALID");
        }
    }

    private OpenAiCompatibleModelProvider(String providerCode, HttpClient httpClient, ObjectMapper objectMapper,
            URI endpoint, ProviderHttpCredentials.Route route, ProviderHttpCredentials credentials, String localFunctionKey,
            OpenAiEnvironmentGateway environmentGateway) {
        if (providerCode == null || providerCode.isBlank()) {
            throw new IllegalArgumentException("providerCode must not be blank");
        }
        this.providerCode = providerCode.trim();
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.chatCompletionsUri = endpoint;
        this.route = route;
        this.credentials = credentials;
        if (route == null && environmentGateway == null && (localFunctionKey == null || localFunctionKey.isBlank())) {
            throw new IllegalArgumentException("Local function API key must not be blank");
        }
        this.localFunctionKey = localFunctionKey;
        this.environmentGateway = environmentGateway;
        String connectionType = route != null ? route.id() + ":" + route.revision() + ":" + route.owner()
                : environmentGateway != null ? "environment-api-key" : "local-function";
        nativeBinding = new AiNativeProviderBinding(AiNativeProviderBinding.VERSION, this.providerCode,
                io.saasforge.common.crypto.Sha256Digests.framed(PROTOCOL_CODE, this.providerCode, chatCompletionsUri.toASCIIString(),
                        connectionType,
                        httpClient.version().name(), httpClient.followRedirects().name(), httpClient.connectTimeout().map(Object::toString).orElse(""),
                        Runtime.version().toString(), Integer.toString(MAX_JSON_RESPONSE_BYTES), STRUCTURED_OUTPUT_SCHEMA_NAME),
                java.util.Map.of("provider", OpenAiCompatibleModelProvider.class, "stream-parser", OpenAiStreamReader.class,
                        "http-response-bounds", BoundedHttpResponseBodies.class, "jackson-databind", ObjectMapper.class));
    }

    @Override
    public boolean requiresHttpCredentialProof() { return route != null; }

    @Override
    public String providerCode() {
        return providerCode;
    }

    @Override
    public java.util.Optional<AiNativeProviderBinding> nativeBinding() { return java.util.Optional.of(nativeBinding); }

    @Override
    public Set<AiProviderCapability> capabilities() {
        return CAPABILITIES;
    }

    @Override
    public AiModelResponse generate(AiModelRequest request) {
        Operation operation = route != null && route.protocol() == ProviderHttpCredentials.Protocol.MANAGED_FUNCTION_OPENAI
                ? Operation.MANAGED_FUNCTION_AI : Operation.AI_GENERATE;
        Objects.requireNonNull(request, "request must not be null");
        rejectUnsupportedNativeTooling(request);
        String payload = requestBody(request);
        try {
            return authorized(request, operation, lease -> generate(request, payload, lease));
        } catch (ProviderHttpCredentials.Echo echo) {
            throw new ProviderException("AI_PROVIDER_RESPONSE_UNSAFE", "AI provider response was refused", false, true);
        } catch (ProviderHttpCredentials.Denied denied) {
            throw new ProviderException("AI_PROVIDER_CREDENTIAL_DENIED", "AI provider authorization was refused", false, true);
        }
    }

    private AiModelResponse generate(AiModelRequest request, String payload, Lease lease) {
        var builder = HttpRequest.newBuilder(chatCompletionsUri)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(payload));
        var httpRequest = dispatch(builder, request.timeout(), lease, Thread.currentThread()::isInterrupted);
        try {
            HttpResponse<byte[]> response = httpClient.send(httpRequest, BoundedHttpResponseBodies.bytes(MAX_JSON_RESPONSE_BYTES));
            if (lease != null) lease.returned();
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ProviderException(
                        "AI_PROVIDER_HTTP_" + response.statusCode(),
                        "AI provider request failed",
                        response.statusCode() == 429 || response.statusCode() >= 500, true
                );
            }
            String body = new String(response.body(), java.nio.charset.StandardCharsets.UTF_8);
            if (lease != null) lease.requireNoEcho(body);
            return parseResponse(body, lease);
        } catch (HttpTimeoutException ex) {
            throw new ProviderException("AI_PROVIDER_TIMEOUT", "AI provider request timed out", lease == null);
        } catch (IOException ex) {
            if (BoundedHttpResponseBodies.exceedsBudget(ex)) {
                throw new ProviderException("AI_PROVIDER_RESPONSE_TOO_LARGE", "AI provider response exceeded its byte budget", false);
            }
            throw new ProviderException("AI_PROVIDER_NETWORK_ERROR", "AI provider request failed", lease == null);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ProviderException("AI_PROVIDER_INTERRUPTED", "AI provider request was interrupted", lease == null);
        }
    }

    @Override
    public AiModelResponse stream(AiModelRequest request, java.util.function.Consumer<String> contentDelta,
            java.util.function.BooleanSupplier cancelled) {
        return stream(request, new io.saasforge.ai.port.AiModelStreamListener() {
            public void content(String text) { contentDelta.accept(text); }
            public void usage(io.saasforge.ai.port.AiUsageEvidence usage) { }
        }, cancelled);
    }

    @Override
    public AiModelResponse stream(AiModelRequest request, io.saasforge.ai.port.AiModelStreamListener listener,
            java.util.function.BooleanSupplier cancelled) {
        Objects.requireNonNull(request);
        rejectUnsupportedNativeTooling(request);
        if (cancelled.getAsBoolean()) {
            throw new io.saasforge.ai.adapter.provider.AiStreamFailure("AI_STREAM_CANCELLED",
                    io.saasforge.ai.port.AiUsageEvidence.unknown());
        }
        try {
            return authorized(request, Operation.AI_STREAM, lease -> stream(request, listener, cancelled, lease));
        } catch (ProviderHttpCredentials.Denied denied) {
            throw new io.saasforge.ai.adapter.provider.AiStreamFailure("AI_PROVIDER_CREDENTIAL_DENIED",
                    io.saasforge.ai.port.AiUsageEvidence.unknown());
        }
    }

    private AiModelResponse stream(AiModelRequest request, io.saasforge.ai.port.AiModelStreamListener listener,
            BooleanSupplier cancelled, Lease lease) {
        var guarded = lease == null ? listener : new io.saasforge.ai.port.AiModelStreamListener() {
            @Override public void content(String text) { lease.delta(text, listener::content); }
            @Override public void usage(io.saasforge.ai.port.AiUsageEvidence usage) { listener.usage(usage); }
        };
        OpenAiStreamReader parser = new OpenAiStreamReader(objectMapper, guarded, value -> {
            if (lease != null) lease.requireNoEcho(value);
        });
        java.util.concurrent.atomic.AtomicReference<java.io.InputStream> body = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicReference<String> interruption = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.CompletableFuture<HttpResponse<java.io.InputStream>> response = null;
        Thread watcher = null;
        try {
            ObjectNode payload = (ObjectNode) objectMapper.readTree(requestBody(request));
            payload.put("stream", true).put("n", 1);
            payload.putObject("stream_options").put("include_usage", true);
            var builder = HttpRequest.newBuilder(chatCompletionsUri)
                    .header("Content-Type", "application/json").header("Accept", "text/event-stream")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)));
            if (cancelled.getAsBoolean()) { throw new io.saasforge.ai.adapter.provider.AiStreamFailure("AI_STREAM_CANCELLED", parser.usage()); }
            var httpRequest = dispatch(builder, request.timeout(), lease, cancelled);
            long deadline = System.nanoTime() + httpRequest.timeout().orElseThrow().toNanos();
            response = httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
            var pending = response;
            watcher = Thread.ofVirtual().name("ai-stream-cancellation").start(() -> {
                while (!closed.get()) {
                    try {
                        String code = cancelled.getAsBoolean() ? "AI_STREAM_CANCELLED"
                                : System.nanoTime() >= deadline ? "AI_PROVIDER_TIMEOUT" : null;
                        if (code != null) {
                            interruption.set(code); pending.cancel(true); closeStream(body.get()); return;
                        }
                        Thread.sleep(25);
                    } catch (InterruptedException interrupted) { return; }
                    catch (RuntimeException unavailable) {
                        interruption.set("AI_STREAM_CONTEXT_UNAVAILABLE"); pending.cancel(true); closeStream(body.get()); return;
                    }
                }
            });
            HttpResponse<java.io.InputStream> received = response.get();
            body.set(received.body());
            if (interruption.get() != null) { closeStream(received.body()); throw new io.saasforge.ai.adapter.provider.AiStreamFailure(interruption.get(), parser.usage()); }
            if (received.statusCode() < 200 || received.statusCode() >= 300) {
                if (lease != null) lease.returned();
                throw new io.saasforge.ai.adapter.provider.AiStreamFailure("AI_PROVIDER_HTTP_" + received.statusCode(), parser.usage());
            }
            if (!received.headers().firstValue("Content-Type").orElse("").toLowerCase(Locale.ROOT).startsWith("text/event-stream")) {
                throw new io.saasforge.ai.adapter.provider.AiStreamFailure("AI_STREAM_CONTENT_TYPE_INVALID", parser.usage());
            }
            var decoder = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
            try (var reader = new java.io.InputStreamReader(received.body(), decoder)) {
                try {
                    var result = parser.read(reader);
                    if (lease != null) {
                        inspectEcho(result.output(), lease);
                        lease.finishDeltas(listener::content);
                    }
                    return result;
                } finally {
                    if (lease != null && parser.hasTerminalReceipt()) lease.returned();
                }
            }
        } catch (io.saasforge.ai.adapter.provider.AiStreamFailure | ProviderHttpCredentials.Denied failure) { throw failure; }
        catch (ProviderHttpCredentials.Echo echo) {
            throw new io.saasforge.ai.adapter.provider.AiStreamFailure("AI_PROVIDER_RESPONSE_UNSAFE", parser.usage());
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new io.saasforge.ai.adapter.provider.AiStreamFailure("AI_STREAM_CANCELLED", parser.usage());
        } catch (IOException | java.util.concurrent.ExecutionException | RuntimeException failure) {
            throw new io.saasforge.ai.adapter.provider.AiStreamFailure(
                    interruption.get() == null ? "AI_STREAM_INTERRUPTED" : interruption.get(), parser.usage());
        } finally {
            closed.set(true);
            if (watcher != null) { watcher.interrupt(); }
            closeStream(body.get());
            if (response != null && !response.isDone()) { response.cancel(true); }
        }
    }

    private <T> T authorized(AiModelRequest request, Operation operation, Function<Lease, T> action) {
        if (environmentGateway != null) return action.apply(environmentGateway.lease(chatCompletionsUri, request.timeout()));
        if (route == null) return action.apply(null);
        var context = request.invocationContext();
        if (context == null || context.attempt() == null) throw new ProviderHttpCredentials.Denied();
        return credentials.use(new ProviderHttpCredentials.Request(route, context.attempt(), operation,
                request.modelProfileCode(), request.modelName(), request.timeout()), action);
    }

    private HttpRequest dispatch(HttpRequest.Builder builder, Duration timeout, Lease lease, BooleanSupplier cancelled) {
        String authorization = lease == null ? "Bearer " + localFunctionKey : lease.dispatch(chatCompletionsUri, cancelled);
        if (lease != null) {
            Duration remaining = lease.remaining();
            if (remaining.isNegative() || remaining.isZero()) throw new ProviderHttpCredentials.Denied();
            if (remaining.compareTo(timeout) < 0) timeout = remaining;
        }
        try {
            return builder.timeout(timeout).header("Authorization", authorization).build();
        } catch (IllegalArgumentException invalid) {
            throw new ProviderHttpCredentials.Denied();
        }
    }

    private static void inspectEcho(JsonNode node, Lease lease) {
        if (node == null) return;
        if (node.isTextual()) lease.requireNoEcho(node.asText());
        if (node.isObject()) node.propertyNames().forEach(lease::requireNoEcho);
        node.forEach(value -> inspectEcho(value, lease));
    }

    private static void closeStream(java.io.InputStream stream) {
        if (stream != null) { try { stream.close(); } catch (IOException ignored) { /* closure is best effort */ } }
    }

    private String requestBody(AiModelRequest request) {
        try {
            rejectUnsupportedNativeTooling(request);
            ObjectNode body = objectMapper.createObjectNode();
            body.put("model", request.modelName());
            ArrayNode messages = body.putArray("messages");
            request.messages().forEach(message -> appendMessage(messages, message));
            body.put("temperature", request.temperature());
            body.put("max_tokens", request.maxOutputTokens());
            appendResponseFormat(body, request.responseSchema());
            return objectMapper.writeValueAsString(body);
        } catch (JacksonException ex) {
            throw new ProviderException("AI_PROVIDER_REQUEST_SERIALIZATION_ERROR", "AI provider request could not be serialized", false, ex);
        }
    }

    private static void appendResponseFormat(ObjectNode body, JsonNode responseSchema) {
        if (responseSchema == null) {
            return;
        }
        ObjectNode responseFormat = body.putObject("response_format");
        responseFormat.put("type", "json_schema");
        ObjectNode jsonSchema = responseFormat.putObject("json_schema");
        jsonSchema.put("name", STRUCTURED_OUTPUT_SCHEMA_NAME);
        jsonSchema.set("schema", responseSchema);
    }

    private AiModelResponse parseResponse(String body, Lease lease) {
        try {
            JsonNode envelope = objectMapper.readTree(body);
            if (envelope == null || !envelope.isObject()) {
                throw protocolException();
            }
            if (lease != null) inspectEcho(envelope, lease);
            JsonNode choice = envelope.path("choices").path(0);
            rejectTruncatedFinishReason(choice.path("finish_reason"));
            JsonNode output = outputContent(choice.path("message"));
            if (output == null) {
                throw protocolException();
            }
            if (lease != null) inspectEcho(output, lease);
            String providerRequestId = envelope.path("id").isTextual() ? envelope.path("id").asText() : null;
            return new AiModelResponse(
                    providerRequestId,
                    output,
                    envelope.path("usage").path("prompt_tokens").asInt(0),
                    envelope.path("usage").path("completion_tokens").asInt(0)
            );
        } catch (ProviderException | ProviderHttpCredentials.Echo ex) {
            throw ex;
        } catch (RuntimeException ex) {
            if (isJsonEof(ex)) {
                throw outputTruncatedException();
            }
            throw protocolException();
        }
    }

    private static void appendMessage(ArrayNode messages, AiMessage message) {
        if (message.role() == AiMessageRole.TOOL) {
            throw unsupportedNativeTooling();
        }
        ObjectNode messageNode = messages.addObject();
        messageNode.put("role", roleValue(message.role()));
        if (message.textOnly()) {
            messageNode.put("content", message.textContent());
            return;
        }
        ArrayNode content = messageNode.putArray("content");
        message.contentParts().forEach(part -> appendContentPart(content, part));
    }

    private static void appendContentPart(ArrayNode content, AiContentPart part) {
        ObjectNode partNode = content.addObject();
        switch (part.type()) {
            case TEXT -> partNode.put("type", "text").put("text", part.text());
            case IMAGE_URL -> {
                partNode.put("type", "image_url");
                partNode.putObject("image_url").put("url", part.url().toString());
            }
            case FILE_URL -> {
                partNode.put("type", "file");
                ObjectNode file = partNode.putObject("file");
                file.put("file_url", part.url().toString());
                file.put("filename", part.filename());
                file.put("content_type", part.contentType());
            }
        }
    }

    private static String roleValue(AiMessageRole role) {
        return role.name().toLowerCase(Locale.ROOT);
    }

    private static void rejectUnsupportedNativeTooling(AiModelRequest request) {
        if (request.requiresNativeToolCalling()) {
            throw unsupportedNativeTooling();
        }
    }

    private static ProviderException unsupportedNativeTooling() {
        return new ProviderException(
                "AI_PROVIDER_CAPABILITY_UNSUPPORTED",
                "AI provider does not support native tool calling",
                false
        );
    }

    public static URI chatCompletionsUri(URI baseUrl) {
        URI endpoint = Objects.requireNonNull(baseUrl, "baseUrl must not be null");
        if (endpoint.getRawUserInfo() != null || endpoint.getRawQuery() != null || endpoint.getRawFragment() != null
                || !endpoint.equals(endpoint.normalize())) throw new IllegalArgumentException("AI_PROVIDER_ENDPOINT_INVALID");
        String normalized = endpoint.toString().endsWith("/") ? endpoint.toString() : endpoint + "/";
        return URI.create(normalized).resolve("chat/completions");
    }

    /** AgentScope 2.0.3 preserves a versioned base and appends /v1 to other bases. */
    public static URI agentScopeChatCompletionsUri(URI baseUrl) {
        chatCompletionsUri(baseUrl); // Apply the same safety checks before following the SDK's path rule.
        String path = baseUrl.getPath();
        if (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        String suffix = path.matches(".*/v[0-9]+$") ? "/chat/completions" : "/v1/chat/completions";
        try {
            return ProviderHttpCredentials.Route.canonicalEndpoint(new URI(baseUrl.getScheme(), baseUrl.getAuthority(), path + suffix, null, null));
        } catch (java.net.URISyntaxException invalid) {
            throw new IllegalArgumentException("AI_PROVIDER_ENDPOINT_INVALID");
        }
    }

    private static ProviderException protocolException() {
        return new ProviderException("AI_PROVIDER_PROTOCOL_ERROR", "AI provider response is invalid", false);
    }

    private static ProviderException outputTruncatedException() {
        return new ProviderException("AI_PROVIDER_OUTPUT_TRUNCATED", "AI provider response was truncated", true, true);
    }

    private static ProviderException outputInvalidException() {
        return new ProviderException("AI_PROVIDER_OUTPUT_INVALID", "AI provider output is invalid", true, true);
    }

    private JsonNode outputContent(JsonNode message) {
        JsonNode refusal = message.path("refusal");
        if (refusal.isTextual() && !refusal.asText().isBlank()) {
            throw providerRefusalException();
        }
        JsonNode content = message.path("content");
        if (content.isMissingNode() || content.isNull()) {
            throw contentMissingException();
        }
        if (content.isTextual()) {
            if (content.asText().isBlank()) {
                throw contentMissingException();
            }
            try {
                return objectMapper.readTree(jsonText(content.asText()));
            } catch (JacksonException ex) {
                if (isJsonEof(ex)) {
                    throw outputTruncatedException();
                }
                throw outputInvalidException();
            }
        }
        if (content.isObject() || content.isArray()) {
            return content;
        }
        throw protocolException();
    }

    private static ProviderException providerRefusalException() {
        return new ProviderException("AI_PROVIDER_REFUSAL", "AI provider refused to produce a response", false);
    }

    private static ProviderException contentMissingException() {
        return new ProviderException("AI_PROVIDER_CONTENT_MISSING", "AI provider response content is missing", true);
    }

    private static void rejectTruncatedFinishReason(JsonNode finishReason) {
        if (finishReason.isTextual() && "length".equals(finishReason.asText())) {
            throw outputTruncatedException();
        }
    }

    private static boolean isJsonEof(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof UnexpectedEndOfInputException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static String jsonText(String content) {
        String text = content.trim();
        if (!text.startsWith("```")) {
            return text;
        }
        int firstLineBreak = text.indexOf('\n');
        if (firstLineBreak < 0) {
            return text;
        }
        String body = text.substring(firstLineBreak + 1);
        int closingFence = body.lastIndexOf("```");
        if (closingFence >= 0) {
            body = body.substring(0, closingFence);
        }
        return body.trim();
    }
}
