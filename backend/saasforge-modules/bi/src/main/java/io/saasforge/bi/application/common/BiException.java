package io.saasforge.bi.application.common;

public final class BiException extends BiRuntimeException {

    private BiException(BiErrorCode code, String message) {
        super(code.name(), message);
    }

    public static BiException unavailable() {
        return new BiException(BiErrorCode.BI_SERVICE_UNAVAILABLE, "BI service is unavailable");
    }

    public static BiException invalidRequest(String message) {
        return new BiException(BiErrorCode.BI_INVALID_REQUEST, message);
    }

    public static BiException forbidden(BiErrorCode code) {
        if (code != BiErrorCode.BI_CONTROL_PLANE_DENIED
                && code != BiErrorCode.BI_PERMISSION_DENIED) {
            throw new IllegalArgumentException("BI forbidden code is invalid");
        }
        return new BiException(code, "BI control plane access denied");
    }
}
