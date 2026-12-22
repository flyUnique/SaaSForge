package io.saasforge.sandbox.e2b;

public final class E2bControlPlaneException extends RuntimeException {

    private final int statusCode;
    private final boolean acceptanceUnknown;

    public E2bControlPlaneException(int statusCode, boolean acceptanceUnknown) {
        super("E2B control request failed");
        this.statusCode = statusCode;
        this.acceptanceUnknown = acceptanceUnknown;
    }

    public int statusCode() {
        return statusCode;
    }

    public boolean acceptanceUnknown() {
        return acceptanceUnknown;
    }
}
