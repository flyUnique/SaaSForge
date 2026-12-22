package io.saasforge.app.web.support;

public final class RequestBodyTooLargeException extends RuntimeException {

    private final int maxBytes;

    public RequestBodyTooLargeException(int maxBytes) {
        super("request body exceeds the allowed size");
        this.maxBytes = maxBytes;
    }

    public int maxBytes() {
        return maxBytes;
    }
}
