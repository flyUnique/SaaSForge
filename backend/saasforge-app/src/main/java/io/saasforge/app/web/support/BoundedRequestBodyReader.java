package io.saasforge.app.web.support;

import jakarta.servlet.http.HttpServletRequest;

import java.io.IOException;
import java.util.Objects;

public final class BoundedRequestBodyReader {

    private BoundedRequestBodyReader() {
    }

    public static byte[] read(HttpServletRequest request, int maxBytes) throws IOException {
        Objects.requireNonNull(request, "request must not be null");
        if (maxBytes < 1 || maxBytes == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("maxBytes must be between 1 and Integer.MAX_VALUE - 1");
        }
        if (request.getContentLengthLong() > maxBytes) {
            throw new RequestBodyTooLargeException(maxBytes);
        }
        byte[] body = request.getInputStream().readNBytes(maxBytes + 1);
        if (body.length > maxBytes) {
            throw new RequestBodyTooLargeException(maxBytes);
        }
        return body;
    }
}
