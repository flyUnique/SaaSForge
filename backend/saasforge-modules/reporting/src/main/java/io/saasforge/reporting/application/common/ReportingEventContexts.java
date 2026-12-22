package io.saasforge.reporting.application.common;

import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TraceContext;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class ReportingEventContexts {

    private ReportingEventContexts() {
    }

    public static EventContext from(SecurityContext context) {
        Objects.requireNonNull(context, "context");
        LinkedHashMap<String, String> values = new LinkedHashMap<>(new StandardEventContext(
                context.tenantId(), context.appContext(), effectiveTraceId(context.traceId())
        ).toEventContext().values());
        put(values, "principalType", context.actor().actorType().name());
        put(values, "principalId", context.actor().actorId());
        put(values, "principalName", context.actor().displayName());
        return new EventContext(values);
    }

    public static EventContext fallback(
            Long sourceAppId,
            Long tenantId,
            String sourceAppCode,
            PrincipalType principalType,
            Long principalId,
            String principalName,
            String traceId
    ) {
        if (!nonBlank(sourceAppCode)) {
            throw new IllegalArgumentException("sourceAppCode must not be blank");
        }
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        values.put(StandardEventContext.EXECUTION_SCOPE, "APP");
        put(values, StandardEventContext.TENANT_ID, tenantId);
        put(values, StandardEventContext.SOURCE_APP_ID, sourceAppId);
        put(values, StandardEventContext.SOURCE_APP_CODE, sourceAppCode);
        put(values, StandardEventContext.TRACE_ID, effectiveTraceId(traceId));
        put(values, "principalType", Objects.requireNonNull(principalType, "principalType").name());
        put(values, "principalId", principalId);
        put(values, "principalName", principalName);
        return new EventContext(values);
    }

    public static String effectiveTraceId(String traceId) {
        if (nonBlank(traceId)) {
            return traceId;
        }
        return TraceContext.getTraceId().orElse(null);
    }

    private static void put(Map<String, String> values, String key, Long value) {
        if (value != null) {
            values.put(key, value.toString());
        }
    }

    private static void put(Map<String, String> values, String key, String value) {
        if (nonBlank(value)) {
            values.put(key, value);
        }
    }

    private static boolean nonBlank(String value) {
        return value != null && !value.isBlank();
    }
}
