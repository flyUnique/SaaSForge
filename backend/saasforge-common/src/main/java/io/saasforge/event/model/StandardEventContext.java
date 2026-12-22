package io.saasforge.event.model;

import io.saasforge.common.json.LongValueContract;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record StandardEventContext(
        Long tenantId,
        AppContext sourceAppContext,
        String traceId
) {
    public static final String EXECUTION_SCOPE = "executionScope";
    public static final String TENANT_ID = "tenantId";
    public static final String SOURCE_APP_ID = "sourceAppId";
    public static final String SOURCE_APP_CODE = "sourceAppCode";
    public static final String SOURCE_APP_NAME = "sourceAppName";
    public static final String SOURCE_APP_VERSION = "sourceAppVersion";
    public static final String TRACE_ID = "traceId";

    public StandardEventContext {
        tenantId = requirePositive(tenantId, TENANT_ID);
        sourceAppContext = Objects.requireNonNull(sourceAppContext, "sourceAppContext must not be null");
        traceId = blankToNull(traceId);
    }

    public static StandardEventContext from(Map<String, String> values, AppContextResolver resolver) {
        Objects.requireNonNull(values, "values must not be null");
        Objects.requireNonNull(resolver, "resolver must not be null");
        if (!"APP".equals(values.get(EXECUTION_SCOPE))) {
            throw new IllegalArgumentException("executionScope must be APP");
        }
        Long tenantId = requiredLong(values, TENANT_ID);
        Long sourceAppId = requiredLong(values, SOURCE_APP_ID);
        AppContext appContext = resolver.requireAppContext(sourceAppId);
        if (!sourceAppId.equals(appContext.appId())) {
            throw new IllegalArgumentException(SOURCE_APP_ID + " resolved app mismatch");
        }
        validateOptionalText(values, SOURCE_APP_CODE, appContext.appCode());
        validateOptionalLong(values, SOURCE_APP_VERSION, appContext.appVersion());
        return new StandardEventContext(tenantId, appContext, values.get(TRACE_ID));
    }

    public static StandardEventContext from(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        return new StandardEventContext(context.tenantId(), context.appContext(), context.traceId());
    }

    public Long sourceAppId() {
        return sourceAppContext.appId();
    }

    public String sourceAppCode() {
        return sourceAppContext.appCode();
    }

    public String sourceAppName() {
        return sourceAppContext.appName();
    }

    public long sourceAppVersion() {
        return sourceAppContext.appVersion();
    }

    public EventContext toEventContext() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put(EXECUTION_SCOPE, "APP");
        values.put(TENANT_ID, tenantId.toString());
        values.put(SOURCE_APP_ID, sourceAppId().toString());
        values.put(SOURCE_APP_CODE, sourceAppCode());
        values.put(SOURCE_APP_NAME, sourceAppName());
        values.put(SOURCE_APP_VERSION, Long.toString(sourceAppVersion()));
        if (traceId != null) {
            values.put(TRACE_ID, traceId);
        }
        return new EventContext(values);
    }

    private static Long requiredLong(Map<String, String> values, String key) {
        String value = values.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(key + " must not be blank");
        }
        return LongValueContract.positiveString(value, key);
    }

    private static Long requirePositive(Long value, String key) {
        Objects.requireNonNull(value, key + " must not be null");
        if (value <= 0) {
            throw new IllegalArgumentException(key + " must be positive");
        }
        return value;
    }

    private static void validateOptionalText(Map<String, String> values, String key, String expected) {
        String actual = values.get(key);
        if (actual == null) {
            return;
        }
        if (!actual.equals(expected)) {
            throw new IllegalArgumentException(key + " does not match resolved app context");
        }
    }

    private static void validateOptionalLong(Map<String, String> values, String key, long expected) {
        String actual = values.get(key);
        if (actual == null) {
            return;
        }
        if (actual.isBlank()) {
            throw new IllegalArgumentException(key + " must not be blank");
        }
        if (LongValueContract.nonNegativeString(actual, key) != expected) {
            throw new IllegalArgumentException(key + " does not match resolved app context");
        }
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value;
    }
}
