package io.saasforge.app.web.response;

import io.saasforge.security.TraceContext;

import java.util.Map;
import java.util.Objects;

public record WebResponse<T>(
        boolean success,
        String code,
        String message,
        T data,
        Map<String, Object> details,
        String traceId
) {

    public static final String SUCCESS_CODE = "SUCCESS";
    private static final String SUCCESS_MESSAGE = "success";

    public WebResponse {
        Objects.requireNonNull(code, "code must not be null");
        Objects.requireNonNull(message, "message must not be null");
        details = Map.copyOf(Objects.requireNonNull(details, "details must not be null"));
    }

    public static <T> WebResponse<T> success(T data) {
        return new WebResponse<>(true, SUCCESS_CODE, SUCCESS_MESSAGE, data, Map.of(), TraceContext.currentTraceId());
    }

    public static WebResponse<Void> failure(String code, String message) {
        return failure(code, message, Map.of());
    }

    public static WebResponse<Void> failure(String code, String message, Map<String, Object> details) {
        return new WebResponse<>(false, code, message, null, details, TraceContext.currentTraceId());
    }
}
