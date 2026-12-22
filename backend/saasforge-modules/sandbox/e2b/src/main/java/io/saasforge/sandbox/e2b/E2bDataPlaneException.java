package io.saasforge.sandbox.e2b;

public final class E2bDataPlaneException extends RuntimeException {

    private final int statusCode;
    private final String safeCode;
    private final boolean acceptanceUnknown;

    public E2bDataPlaneException(String safeMessage, int statusCode, String safeCode, boolean acceptanceUnknown) {
        super(safeMessage);
        this.statusCode = statusCode;
        this.safeCode = safeCode == null || safeCode.isBlank() ? "unknown" : safeCode;
        this.acceptanceUnknown = acceptanceUnknown;
    }

    public E2bDataPlaneException(String safeMessage, Throwable cause, boolean acceptanceUnknown) {
        super(safeMessage, cause);
        this.statusCode = 0;
        this.safeCode = "transport_error";
        this.acceptanceUnknown = acceptanceUnknown;
    }

    public int statusCode() {
        return statusCode;
    }

    public String safeCode() {
        return safeCode;
    }

    public boolean acceptanceUnknown() {
        return acceptanceUnknown;
    }
}
