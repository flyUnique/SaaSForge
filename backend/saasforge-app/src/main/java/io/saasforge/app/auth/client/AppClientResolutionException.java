package io.saasforge.app.auth.client;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class AppClientResolutionException extends ApplicationException {

    private AppClientResolutionException(String errorCode, String message) {
        super(ErrorType.UNAUTHORIZED, errorCode, message);
    }

    public static AppClientResolutionException required() {
        return new AppClientResolutionException("AUTH_CLIENT_REQUIRED", "Auth client is required");
    }

    public static AppClientResolutionException notFound() {
        return new AppClientResolutionException("AUTH_CLIENT_NOT_FOUND", "Auth client was not found");
    }

    public static AppClientResolutionException disabled() {
        return new AppClientResolutionException("AUTH_CLIENT_DISABLED", "Auth client is disabled");
    }

    public static AppClientResolutionException originDenied() {
        return new AppClientResolutionException("AUTH_CLIENT_ORIGIN_DENIED", "Auth client origin is denied");
    }

    public static AppClientResolutionException typeMismatch() {
        return new AppClientResolutionException("AUTH_CLIENT_TYPE_MISMATCH", "Auth client type does not match this endpoint");
    }
}
