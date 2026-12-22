package io.saasforge.ocr.adapter.provider;

import io.saasforge.common.http.BoundedHttpResponseBodies;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;

/** Bounded native protocol transport. Retry policy belongs to the OCR task lifecycle. */
public final class OcrHttpTransport {
    private OcrHttpTransport() { }

    public static HttpResponse<byte[]> post(HttpClient client, URI endpoint, byte[] body,
            Map<String, String> headers, Duration timeout, String code) {
        try {
            var builder = HttpRequest.newBuilder(endpoint).timeout(timeout).POST(HttpRequest.BodyPublishers.ofByteArray(body));
            // JDK HttpClient generates Host from the authority; Huawei includes the same value in its signature.
            headers.forEach((key, value) -> { if (!key.equalsIgnoreCase("host")) builder.header(key, value); });
            var response = client.send(builder.build(), BoundedHttpResponseBodies.bytes(16 * 1024 * 1024));
            if (response.statusCode() != 200) {
                throw new ProviderException(code + "_HTTP_" + response.statusCode(), "OCR provider request failed",
                        response.statusCode() == 429 || response.statusCode() >= 500, true);
            }
            return response;
        } catch (HttpTimeoutException failure) {
            throw new ProviderException(code + "_TIMEOUT", "OCR provider timed out", true);
        } catch (IOException failure) {
            if (BoundedHttpResponseBodies.exceedsBudget(failure)) {
                throw new ProviderException(code + "_RESPONSE_TOO_LARGE", "OCR provider response exceeded its byte budget", false);
            }
            throw new ProviderException(code + "_NETWORK_ERROR", "OCR provider request failed", true);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new ProviderException(code + "_INTERRUPTED", "OCR provider request interrupted", true);
        }
    }
}
