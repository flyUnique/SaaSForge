package io.saasforge.ocr.adapter.provider.aliyun;

import com.aliyun.core.http.HttpClient;
import com.aliyun.core.http.HttpHeaders;
import com.aliyun.core.http.HttpRequest;
import com.aliyun.core.http.HttpResponse;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;

/** Bridges the SDK's signed request to the same bounded transport as Tencent, without changing its wire fields. */
final class AliyunOcrSdkTransport implements HttpClient {
    private static final int MAX_BODY_BYTES = 16 * 1024 * 1024;
    private final OkHttpClient transport;
    private Call call;
    private boolean closed;

    AliyunOcrSdkTransport(OkHttpClient transport) { this.transport = transport; }

    @Override
    public synchronized CompletableFuture<HttpResponse> send(HttpRequest request) {
        if (closed || call != null || request.getStreamBody() != null || !"POST".equals(request.getHttpMethod().name())) {
            return CompletableFuture.failedFuture(new IOException("OCR_NATIVE_REQUEST_INVALID"));
        }
        var body = request.getBody();
        byte[] bytes = body == null ? new byte[0] : new byte[body.remaining()];
        if (body != null) body.duplicate().get(bytes);
        var outbound = new Request.Builder().url(request.getUrl()).post(RequestBody.create(bytes, null));
        request.getHeaders().forEach(header -> header.getValuesList().forEach(value -> outbound.addHeader(header.getName(), value)));
        var result = new CompletableFuture<HttpResponse>();
        call = transport.newCall(outbound.build());
        call.enqueue(new Callback() {
            @Override public void onFailure(Call ignored, IOException failure) { result.completeExceptionally(failure); }
            @Override public void onResponse(Call ignored, Response response) {
                try (response) {
                    var responseBody = response.body();
                    byte[] payload = responseBody == null ? new byte[0] : responseBody.byteStream().readNBytes(MAX_BODY_BYTES + 1);
                    if (payload.length > MAX_BODY_BYTES) throw new IOException("OCR_NATIVE_RESPONSE_TOO_LARGE");
                    result.complete(new Body(request, response.code(), new HttpHeaders().setAll(response.headers().toMultimap()), payload));
                } catch (IOException failure) {
                    result.completeExceptionally(failure);
                }
            }
        });
        return result;
    }

    @Override public synchronized void close() {
        closed = true;
        if (call != null) call.cancel();
    }

    private static final class Body extends HttpResponse {
        private final int status;
        private final HttpHeaders headers;
        private final byte[] bytes;

        private Body(HttpRequest request, int status, HttpHeaders headers, byte[] bytes) {
            super(request);
            this.status = status;
            this.headers = headers;
            this.bytes = bytes;
        }

        @Override public int getStatusCode() { return status; }
        @Override public String getHeaderValue(String name) { return headers.getValue(name); }
        @Override public HttpHeaders getHeaders() { return headers; }
        @Override public ByteBuffer getBody() { return ByteBuffer.wrap(bytes).asReadOnlyBuffer(); }
        @Override public byte[] getBodyAsByteArray() { return bytes.clone(); }
        @Override public String getBodyAsString() { return getBodyAsString(StandardCharsets.UTF_8); }
        @Override public String getBodyAsString(Charset charset) { return new String(bytes, charset); }
    }
}
