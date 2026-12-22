package io.saasforge.sandbox.sessionruntime;

import java.net.URI;
import java.util.Arrays;
import java.util.Objects;

public final class SandboxFunctionRuntimeExchange {

    private final int statusCode;
    private final byte[] body;
    private final URI responseEndpoint;

    public SandboxFunctionRuntimeExchange(int statusCode, byte[] body, URI responseEndpoint) {
        if (statusCode < 100 || statusCode > 599) {
            throw new IllegalArgumentException("statusCode must be a valid HTTP status");
        }
        this.statusCode = statusCode;
        this.body = Objects.requireNonNull(body, "body must not be null").clone();
        this.responseEndpoint = Objects.requireNonNull(responseEndpoint, "responseEndpoint must not be null");
    }

    public int statusCode() {
        return statusCode;
    }

    public byte[] body() {
        return body.clone();
    }

    public URI responseEndpoint() {
        return responseEndpoint;
    }

    @Override
    public boolean equals(Object candidate) {
        if (this == candidate) {
            return true;
        }
        if (!(candidate instanceof SandboxFunctionRuntimeExchange that)) {
            return false;
        }
        return statusCode == that.statusCode
                && Arrays.equals(body, that.body)
                && responseEndpoint.equals(that.responseEndpoint);
    }

    @Override
    public int hashCode() {
        return 31 * Objects.hash(statusCode, responseEndpoint) + Arrays.hashCode(body);
    }
}
