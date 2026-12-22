package io.saasforge.app.reporting.web;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import tools.jackson.databind.JsonNode;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.formula.ReportScalar;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

public interface ReportingStrictRequest {

    int MAXIMUM_IDEMPOTENCY_KEY_BYTES = 128;

    @JsonAnySetter
    default void rejectUnknownField(String fieldName, Object value) {
        throw invalidRequest();
    }

    static ReportDefinitionPayload definition(JsonNode value, ReportCanonicalJson canonicalJson) {
        if (value == null || !value.isObject()) {
            throw invalidRequest();
        }
        if (value.path("schemaVersion").asInt(-1) != 1) {
            throw new ReportingRuntimeException(
                    ReportingErrorCode.SCHEMA_VERSION_UNSUPPORTED,
                    ReportingErrorCode.SCHEMA_VERSION_UNSUPPORTED.externalCode()
            );
        }
        try {
            return canonicalJson.readDefinition(value);
        } catch (ReportingRuntimeException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw invalidRequest(exception);
        }
    }

    static Map<String, ReportScalar> parameters(
            Map<String, JsonNode> values,
            ReportCanonicalJson canonicalJson
    ) {
        if (values == null || values.isEmpty()) {
            return Map.of();
        }
        LinkedHashMap<String, ReportScalar> parsed = new LinkedHashMap<>();
        try {
            values.forEach((key, value) -> {
                if (key == null || key.isBlank() || value == null || !value.isObject()) {
                    throw invalidRequest();
                }
                parsed.put(key, canonicalJson.read(value, ReportScalar.class));
            });
            return Map.copyOf(parsed);
        } catch (ReportingRuntimeException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw invalidRequest(exception);
        }
    }

    static long expectedVersion(Long value) {
        if (value == null || value < 0) {
            throw invalidRequest();
        }
        return value;
    }

    static Long requiredId(Long value) {
        if (value == null || value <= 0) {
            throw invalidRequest();
        }
        return value;
    }

    static String idempotencyKey(String value) {
        if (value == null || value.isBlank()
                || value.getBytes(StandardCharsets.UTF_8).length > MAXIMUM_IDEMPOTENCY_KEY_BYTES) {
            throw invalidRequest();
        }
        return value;
    }

    static ReportingRuntimeException invalidRequest() {
        return new ReportingRuntimeException(
                ReportingErrorCode.INVALID_REQUEST,
                ReportingErrorCode.INVALID_REQUEST.externalCode()
        );
    }

    static ReportingRuntimeException invalidRequest(Throwable cause) {
        return new ReportingRuntimeException(
                ReportingErrorCode.INVALID_REQUEST,
                ReportingErrorCode.INVALID_REQUEST.externalCode(),
                cause
        );
    }
}
