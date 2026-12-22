package io.saasforge.app.web.support;

import java.util.regex.Pattern;

public final class RequestLogPaths {
    private static final Pattern SHARE_TOKEN = Pattern.compile(
            "(/api/v1/(?:public/share-links|report-shares)/)[^/]+");

    private RequestLogPaths() {
    }

    public static String withoutShareTokens(String requestUri) {
        return requestUri == null ? "" : SHARE_TOKEN.matcher(requestUri).replaceAll("$1{token}");
    }
}
