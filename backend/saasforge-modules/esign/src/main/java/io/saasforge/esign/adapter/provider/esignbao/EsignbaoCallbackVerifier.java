package io.saasforge.esign.adapter.provider.esignbao;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.domain.EsignCallbackEventType;
import io.saasforge.esign.domain.EsignSignerStatus;
import io.saasforge.esign.port.EsignProviderCallback;
import io.saasforge.esign.port.EsignProviderCallbackRequest;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class EsignbaoCallbackVerifier {

    public static final String HEADER_TIMESTAMP = "X-Tsign-Open-TIMESTAMP";
    public static final String HEADER_SIGNATURE_ALGORITHM = "X-Tsign-Open-SIGNATURE-ALGORITHM";
    public static final String HEADER_APP_ID = "X-Tsign-Open-App-Id";
    public static final String HEADER_SIGNATURE = "X-Tsign-Open-SIGNATURE";

    private static final Duration MAX_TIMESTAMP_SKEW = Duration.ofMinutes(5);

    private final byte[] secret;
    private final String expectedAppId;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    public EsignbaoCallbackVerifier(String callbackSecret, Clock clock) {
        this(callbackSecret, null, clock);
    }

    public EsignbaoCallbackVerifier(String callbackSecret, String expectedAppId, Clock clock) {
        this(utf8Key(callbackSecret), expectedAppId, clock);
    }

    private EsignbaoCallbackVerifier(byte[] key, String expectedAppId, Clock clock) {
        secret = Objects.requireNonNull(key, "key must not be null");
        this.expectedAppId = expectedAppId;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        objectMapper = new tools.jackson.databind.json.JsonMapper();
    }

    public static EsignProviderCallback verifyOnce(byte[] key, String providerAppId, Clock clock,
            EsignProviderCallbackRequest request) {
        return new EsignbaoCallbackVerifier(key, providerAppId, clock).verify(request);
    }

    private static byte[] utf8Key(String callbackSecret) {
        if (callbackSecret == null || callbackSecret.isBlank()) {
            throw new IllegalArgumentException("callbackSecret must not be blank");
        }
        return callbackSecret.getBytes(StandardCharsets.UTF_8);
    }

    public String sign(String timestamp, String requestQuery, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update((timestamp + requestQuery).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (Exception exception) {
            throw new IllegalStateException("unable to verify e签宝 callback", exception);
        }
    }

    public EsignProviderCallback verify(EsignProviderCallbackRequest request) {
        String timestamp = header(request.headers(), HEADER_TIMESTAMP);
        String algorithm = header(request.headers(), HEADER_SIGNATURE_ALGORITHM);
        String appId = header(request.headers(), HEADER_APP_ID);
        String signature = header(request.headers(), HEADER_SIGNATURE);
        Instant occurredAt = parseTimestamp(timestamp);
        String requestQuery = request.queryParameters().entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.naturalOrder()))
                .flatMap(entry -> entry.getValue().stream())
                .collect(java.util.stream.Collectors.joining());
        if (!"hmac-sha256".equalsIgnoreCase(algorithm)
                || (expectedAppId != null && !expectedAppId.equals(appId))
                || Duration.between(occurredAt, clock.instant()).abs().compareTo(MAX_TIMESTAMP_SKEW) > 0
                || !MessageDigest.isEqual(signature.getBytes(StandardCharsets.UTF_8),
                sign(timestamp, requestQuery, request.rawBody()).getBytes(StandardCharsets.UTF_8))) {
            throw EsignException.callbackInvalid();
        }
        try {
            Map<String, Object> payload = objectMapper.readValue(request.rawBody(), new TypeReference<>() { });
            String action = firstText(payload, "action", "eventType");
            String providerFlowId = firstText(payload, "signFlowId", "flowId");
            String payloadDigest = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(request.rawBody()));
            String providerEventId = optionalText(payload, "notifyId", "eventId");
            if (providerEventId == null) {
                String eventTimestamp = optionalText(payload, "timestamp", "operateTime", "signOrder");
                providerEventId = "esignbao:" + action + ":" + providerFlowId + ":"
                        + (eventTimestamp == null ? timestamp : eventTimestamp) + ":"
                        + payloadDigest.substring(0, Math.min(12, payloadDigest.length()));
            }
            EsignCallbackEventType eventType = eventType(action, payload);
            String providerSignerId = optionalText(
                    payload, "signerId", "signerAccountId", "operatorId", "operatorAccountId");
            if (providerSignerId == null) {
                providerSignerId = optionalNestedText(payload, "operator", "psnId", "orgId");
            }
            String signerKey = optionalText(payload, "signerKey", "signerCustomBizNum");
            if (signerKey == null) {
                signerKey = EsignbaoCustomBizNum.signerKey(optionalText(payload, "customBizNum"));
            }
            return new EsignProviderCallback(
                    providerEventId,
                    eventType,
                    providerFlowId,
                    providerSignerId,
                    signerKey,
                    signerStatus(action, eventType, providerSignerId, signerKey),
                    payload,
                    payloadDigest,
                    occurredAt
            );
        } catch (EsignException exception) {
            throw exception;
        } catch (Exception exception) {
            throw EsignException.callbackInvalid();
        }
    }

    private Instant parseTimestamp(String value) {
        try {
            return Instant.ofEpochMilli(Long.parseLong(value));
        } catch (RuntimeException exception) {
            throw EsignException.callbackInvalid();
        }
    }

    private EsignCallbackEventType eventType(String providerEventType, Map<String, Object> payload) {
        if ("SIGN_FLOW_COMPLETE".equalsIgnoreCase(providerEventType)) {
            return signFlowCompletionEventType(payload);
        }
        if ("SIGN_MISSON_COMPLETE".equalsIgnoreCase(providerEventType)) {
            return signMissionCompletionEventType(payload);
        }
        return switch (providerEventType.toUpperCase(Locale.ROOT)) {
            case "SIGN_FLOW_FINISHED", "FLOW_COMPLETED" -> EsignCallbackEventType.FLOW_COMPLETED;
            case "SIGN_FLOW_REJECTED", "FLOW_REJECTED" -> EsignCallbackEventType.FLOW_REJECTED;
            case "SIGN_FLOW_EXPIRED", "FLOW_EXPIRED" -> EsignCallbackEventType.FLOW_EXPIRED;
            case "SIGN_FILE_RESCINDED", "SIGN_FLOW_CANCELLED", "FLOW_CANCELLED" -> EsignCallbackEventType.FLOW_CANCELLED;
            default -> EsignCallbackEventType.IGNORED;
        };
    }

    private EsignCallbackEventType signMissionCompletionEventType(Map<String, Object> payload) {
        Integer signResult = integerValue(payload.get("signResult"));
        if (signResult == null) {
            return EsignCallbackEventType.IGNORED;
        }
        return switch (signResult) {
            case 2 -> EsignCallbackEventType.FLOW_COMPLETED;
            case 4 -> EsignCallbackEventType.FLOW_REJECTED;
            default -> EsignCallbackEventType.IGNORED;
        };
    }

    private EsignCallbackEventType signFlowCompletionEventType(Map<String, Object> payload) {
        Integer status = integerValue(payload.get("signFlowStatus"));
        return status == null ? EsignCallbackEventType.IGNORED : signFlowCompletionEventType(status);
    }

    private EsignCallbackEventType signFlowCompletionEventType(int status) {
        return switch (status) {
            case 2 -> EsignCallbackEventType.FLOW_COMPLETED;
            case 3 -> EsignCallbackEventType.FLOW_CANCELLED;
            case 5 -> EsignCallbackEventType.FLOW_EXPIRED;
            case 7 -> EsignCallbackEventType.FLOW_REJECTED;
            default -> EsignCallbackEventType.IGNORED;
        };
    }

    private static EsignSignerStatus signerStatus(
            String providerEventType,
            EsignCallbackEventType eventType,
            String providerSignerId,
            String signerKey
    ) {
        if (providerSignerId == null && signerKey == null
                && !"SIGN_MISSON_COMPLETE".equalsIgnoreCase(providerEventType)) {
            return null;
        }
        return switch (eventType) {
            case FLOW_COMPLETED -> EsignSignerStatus.SIGNED;
            case FLOW_REJECTED -> EsignSignerStatus.REJECTED;
            default -> null;
        };
    }

    private static Integer integerValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text) {
            try {
                return Integer.parseInt(text);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String header(Map<String, String> headers, String name) {
        return headers.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue)
                .filter(value -> value != null && !value.isBlank())
                .findFirst()
                .orElseThrow(EsignException::callbackInvalid);
    }

    private static String requiredText(Map<String, Object> payload, String field) {
        return firstText(payload, field);
    }

    private static String firstText(Map<String, Object> payload, String... fields) {
        for (String field : fields) {
            Object value = payload.get(field);
            if (value instanceof String text && !text.isBlank()) {
                return text;
            }
        }
        throw EsignException.callbackInvalid();
    }

    private static String optionalText(Map<String, Object> payload, String... fields) {
        for (String field : fields) {
            Object value = payload.get(field);
            if (value != null) {
                String text = String.valueOf(value);
                if (!text.isBlank()) {
                    return text;
                }
            }
        }
        return null;
    }

    private static String optionalNestedText(
            Map<String, Object> payload,
            String objectField,
            String... nestedFields
    ) {
        Object value = payload.get(objectField);
        if (!(value instanceof Map<?, ?> nested)) {
            return null;
        }
        for (String field : nestedFields) {
            Object nestedValue = nested.get(field);
            if (nestedValue != null) {
                String text = String.valueOf(nestedValue);
                if (!text.isBlank()) {
                    return text;
                }
            }
        }
        return null;
    }
}
