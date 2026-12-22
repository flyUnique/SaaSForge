package io.saasforge.ocr.adapter.provider.customhttp;

import io.saasforge.common.http.BoundedHttpResponseBodies;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.common.http.ProviderHttpCredentials.Lease;
import io.saasforge.ocr.port.OcrNativeProviderBinding;
import java.io.IOException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.adapter.provider.OcrLayoutNormalizer;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.ocr.domain.OcrNativeEvidence;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrTable;
import io.saasforge.ocr.domain.OcrTextBlock;
import io.saasforge.ocr.port.OcrProvider;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

public class CustomHttpOcrProvider implements OcrProvider {

    private static final int MAX_JSON_RESPONSE_BYTES = 16 * 1024 * 1024;

    private final HttpClient client;
    private final ObjectMapper objectMapper;
    private final URI endpoint;
    private final ProviderHttpCredentials.Route route;
    private final ProviderHttpCredentials credentials;
    private final OcrNativeProviderBinding binding;
    private final Duration timeout;

    public CustomHttpOcrProvider(HttpClient client, ObjectMapper objectMapper, URI endpoint, Duration timeout) {
        this(client, objectMapper, endpoint, null, null, timeout);
    }

    public CustomHttpOcrProvider(HttpClient client, ObjectMapper objectMapper,
            ProviderHttpCredentials.Route route, ProviderHttpCredentials credentials, Duration timeout) {
        this(client, objectMapper, route.endpoint(), route, credentials, timeout);
        if (route.protocol() != ProviderHttpCredentials.Protocol.CUSTOM_OCR || !providerCode().equals(route.code())
                || client.followRedirects() != HttpClient.Redirect.NEVER) {
            throw new IllegalArgumentException("OCR_PROVIDER_TRANSPORT_INVALID");
        }
    }

    private CustomHttpOcrProvider(HttpClient client, ObjectMapper objectMapper, URI endpoint,
            ProviderHttpCredentials.Route route, ProviderHttpCredentials credentials, Duration timeout) {
        this.client = client;
        this.objectMapper = objectMapper;
        this.endpoint = endpoint;
        this.route = route;
        this.credentials = credentials;
        this.timeout = timeout;
        this.binding = new OcrNativeProviderBinding(OcrNativeProviderBinding.VERSION, providerCode(),
                io.saasforge.common.crypto.Sha256Digests.framed(providerCode(), endpoint.toASCIIString(),
                        route == null ? "anonymous" : route.id() + ":" + route.revision() + ":" + route.owner(), timeout.toString()),
                Map.of("provider", CustomHttpOcrProvider.class, "layout", OcrLayoutNormalizer.class,
                        "http-response-bounds", BoundedHttpResponseBodies.class, "jackson-databind", ObjectMapper.class));
    }

    @Override public boolean requiresHttpCredentialProof() { return route != null; }

    @Override public java.util.Optional<OcrNativeProviderBinding> nativeBinding() {
        return java.util.Optional.of(binding);
    }

    @Override public String providerCode() { return "custom-http"; }

    @Override
    public OcrProviderResult recognize(OcrProviderRequest request) {
        if (route == null) return recognize(request, null);
        if (request.attempt() == null) throw denied();
        var profile = request.executionProfile();
        try {
            return credentials.use(new ProviderHttpCredentials.Request(route, request.attempt(),
                    ProviderHttpCredentials.Operation.OCR_RECOGNIZE, profile == null ? null : profile.digest(),
                    request.recognitionType().name(), timeout), lease -> recognize(request, lease));
        } catch (ProviderHttpCredentials.Denied denied) {
            throw denied();
        } catch (ProviderHttpCredentials.Echo echo) {
            throw new ProviderException("CUSTOM_HTTP_RESPONSE_UNSAFE", "custom OCR response was refused", false, true);
        }
    }

    private OcrProviderResult recognize(OcrProviderRequest request, Lease lease) {
        try {
            String body = objectMapper.writeValueAsString(Map.of(
                    "recognitionType", request.recognitionType().name(),
                    "file", Map.of("url", request.fileUrl().toString(), "contentType", request.contentType(), "filename", request.filename())
            ));
            HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
            Duration requestTimeout = timeout;
            if (lease != null) {
                String authorization = lease.dispatch(endpoint, Thread.currentThread()::isInterrupted);
                Duration remaining = lease.remaining();
                if (remaining.isNegative() || remaining.isZero()) throw denied();
                if (remaining.compareTo(requestTimeout) < 0) requestTimeout = remaining;
                try { builder.header("Authorization", authorization); }
                catch (IllegalArgumentException invalid) { throw denied(); }
            }
            HttpResponse<byte[]> response = client.send(builder.timeout(requestTimeout).build(), BoundedHttpResponseBodies.bytes(MAX_JSON_RESPONSE_BYTES));
            if (lease != null) lease.returned();
            if (response.statusCode() >= 400) throw new ProviderException("CUSTOM_HTTP_" + response.statusCode(), "custom OCR request failed", response.statusCode() == 429 || response.statusCode() >= 500, true);
            return decodeCompletedResponse(response.body(), request, lease);
        } catch (ProviderException | ProviderHttpCredentials.Denied | ProviderHttpCredentials.Echo ex) { throw ex;
        } catch (java.net.http.HttpTimeoutException ex) { throw new ProviderException("CUSTOM_HTTP_TIMEOUT", "custom OCR timed out", lease == null);
        } catch (IOException ex) {
            if (BoundedHttpResponseBodies.exceedsBudget(ex)) throw new ProviderException("CUSTOM_HTTP_RESPONSE_TOO_LARGE", "custom OCR response exceeded its byte budget", false);
            throw new ProviderException("CUSTOM_HTTP_NETWORK_ERROR", "custom OCR request failed", lease == null);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ProviderException("CUSTOM_HTTP_INTERRUPTED", "custom OCR was interrupted", lease == null);
        } catch (Exception ex) { throw new ProviderException("CUSTOM_HTTP_INVALID_RESPONSE", "custom OCR response is invalid", false); }
    }

    /** Called only after the bounded subscriber has received the entire response body. */
    private OcrProviderResult decodeCompletedResponse(byte[] body, OcrProviderRequest request, Lease lease) {
        try {
            if (lease != null) lease.requireNoEcho(new String(body, java.nio.charset.StandardCharsets.UTF_8));
            Map<String, Object> value = objectMapper.readValue(body, new TypeReference<>() { });
            if (lease != null) requireNoEcho(value, lease);
            if (value == null) throw new IllegalArgumentException("OCR response must be an object");
            var evidence = OcrNativeEvidence.capture(providerCode(), "1", "recognize",
                    objectMapper.valueToTree(value), request.fileUrl().toASCIIString());
            if (lease != null) {
                // Canonical evidence expands exponent forms. Check both its bytes and its decoded scalars.
                lease.requireNoEcho(evidence.payload());
                requireNoEcho(objectMapper.readValue(evidence.payload(), new TypeReference<Map<String, Object>>() { }), lease);
            }
            return new OcrProviderResult(
                    string(value.get("providerRequestId")), string(value.get("documentType")),
                    list(value.get("fields"), OcrField.class), list(value.get("textBlocks"), OcrTextBlock.class),
                    list(value.get("tables"), OcrTable.class), strings(value.get("warnings")),
                    value.get("layout") == null ? null : OcrLayoutNormalizer.normalize(
                            objectMapper.convertValue(value.get("layout"), OcrLayout.class), request.imageWidth(), request.imageHeight())
            ).withNativeEvidence(evidence);
        } catch (tools.jackson.core.JacksonException | IllegalArgumentException invalid) {
            throw new ProviderException("CUSTOM_HTTP_INVALID_RESPONSE", "custom OCR response is invalid", false, true);
        }
    }

    private static void requireNoEcho(Object value, Lease lease) {
        if (value instanceof String || value instanceof Number || value instanceof Boolean) {
            lease.requireNoEcho(String.valueOf(value));
        }
        if (value instanceof Map<?, ?> map) {
            map.forEach((key, child) -> { requireNoEcho(key, lease); requireNoEcho(child, lease); });
        }
        if (value instanceof List<?> list) list.forEach(child -> requireNoEcho(child, lease));
    }

    private static ProviderException denied() {
        return new ProviderException("CUSTOM_HTTP_CREDENTIAL_DENIED", "custom OCR authorization was refused", false, true);
    }

    private String string(Object value) { return value == null ? null : String.valueOf(value); }
    private List<String> strings(Object value) { return list(value, String.class); }
    private <T> List<T> list(Object value, Class<T> type) {
        if (value == null) return List.of();
        List<T> result = objectMapper.convertValue(value, objectMapper.getTypeFactory().constructCollectionType(List.class, type));
        if (result.stream().anyMatch(java.util.Objects::isNull)) throw new IllegalArgumentException("OCR response list contains null");
        return result;
    }
}
