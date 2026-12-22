package io.saasforge.ocr.adapter.provider;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.util.Map;

/** Uses the vendor's existing signer and the same final credential fence as the official SDKs. */
public final class OcrNativeSignedHttpTransport {
    static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;

    private OcrNativeSignedHttpTransport() { }

    public record Reply(int statusCode, byte[] body, String requestId) { }

    public static Reply post(OcrNativeSdkCall.Dispatch dispatch, OkHttpClient base, URI target, byte[] body,
            Map<String, String> headers, String code) {
        var request = new Request.Builder().url(target.toASCIIString()).post(RequestBody.create(body, null));
        headers.forEach(request::header);
        var client = dispatch.transport(base, target);
        try (var response = client.newCall(request.build()).execute()) {
            var responseBody = response.body();
            byte[] bytes = responseBody == null ? new byte[0] : responseBody.byteStream().readNBytes(MAX_RESPONSE_BYTES + 1);
            if (bytes.length > MAX_RESPONSE_BYTES) {
                throw new ProviderException(code + "_RESPONSE_TOO_LARGE", "OCR provider response exceeded its byte budget", false);
            }
            return new Reply(response.code(), bytes, response.header("X-Request-Id"));
        } catch (InterruptedIOException failure) {
            if (Thread.currentThread().isInterrupted()) {
                throw new ProviderException(code + "_INTERRUPTED", "OCR provider request interrupted", true);
            }
            throw new ProviderException(code + "_TIMEOUT", "OCR provider timed out", true);
        } catch (IOException failure) {
            throw new ProviderException(code + "_NETWORK_ERROR", "OCR provider request failed", true);
        }
    }
}
