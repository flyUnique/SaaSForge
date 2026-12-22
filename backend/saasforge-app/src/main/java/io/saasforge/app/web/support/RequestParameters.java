package io.saasforge.app.web.support;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;

/** Current query contracts reject unknown fields and ambiguous repeated values. */
public final class RequestParameters {
    private RequestParameters() { }
    public static void requireAllowed(HttpServletRequest request, Set<String> allowed) {
        request.getParameterMap().forEach((name, values) -> {
            if (!allowed.contains(name) || values.length != 1) {
                throw new IllegalArgumentException("REQUEST_QUERY_FIELDS_INVALID");
            }
        });
    }
}
