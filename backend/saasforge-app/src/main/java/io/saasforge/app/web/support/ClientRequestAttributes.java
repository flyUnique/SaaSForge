package io.saasforge.app.web.support;

import jakarta.servlet.http.HttpServletRequest;

public final class ClientRequestAttributes {

    private static final String FORWARDED_FOR_HEADER = "X-Forwarded-For";
    private static final String DEVICE_ID_HEADER = "X-Device-Id";

    private ClientRequestAttributes() {
    }

    public static String sourceIp(HttpServletRequest request) {
        String forwardedFor = trimToNull(request.getHeader(FORWARDED_FOR_HEADER));
        if (forwardedFor != null) {
            String firstForwardedAddress = trimToNull(forwardedFor.split(",", 2)[0]);
            if (firstForwardedAddress != null) {
                return firstForwardedAddress;
            }
        }
        return trimToNull(request.getRemoteAddr());
    }

    public static String deviceId(HttpServletRequest request, String requestDeviceId) {
        String bodyDeviceId = trimToNull(requestDeviceId);
        if (bodyDeviceId != null) {
            return bodyDeviceId;
        }
        return trimToNull(request.getHeader(DEVICE_ID_HEADER));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
