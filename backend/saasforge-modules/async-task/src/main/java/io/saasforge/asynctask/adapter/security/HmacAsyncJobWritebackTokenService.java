package io.saasforge.asynctask.adapter.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenClassification;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenClassifier;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class HmacAsyncJobWritebackTokenService implements AsyncJobWritebackTokenService {

    private static final Logger log = LoggerFactory.getLogger(HmacAsyncJobWritebackTokenService.class);

    private static final String ALGORITHM = "HS256";
    private static final String MAC_ALGORITHM = "HmacSHA256";
    private static final String TOKEN_TYPE = CompactAsyncJobWritebackTokenClassifier.TOKEN_TYPE;
    private static final int HS256_SIGNATURE_BYTES = 32;
    private static final int MAX_PAYLOAD_SEGMENT_CHARACTERS = 3_584;
    private static final int MAX_SIGNATURE_SEGMENT_CHARACTERS = 64;
    private static final Base64.Encoder BASE64_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder BASE64_DECODER = Base64.getUrlDecoder();

    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final String activeKeyId;
    private final Map<String, byte[]> keys;
    private final Duration maximumLifetime;
    private final Duration clockSkew;
    private final AsyncJobWritebackTokenClassifier tokenClassifier;

    public HmacAsyncJobWritebackTokenService(
            ObjectMapper objectMapper,
            Clock clock,
            String activeKeyId,
            Map<String, String> keys,
            Duration maximumLifetime,
            Duration clockSkew
    ) {
        this(objectMapper, clock, activeKeyId, keys, maximumLifetime, clockSkew,
                new CompactAsyncJobWritebackTokenClassifier(objectMapper));
    }

    public HmacAsyncJobWritebackTokenService(
            ObjectMapper objectMapper,
            Clock clock,
            String activeKeyId,
            Map<String, String> keys,
            Duration maximumLifetime,
            Duration clockSkew,
            AsyncJobWritebackTokenClassifier tokenClassifier
    ) {
        this.objectMapper = strictCopy(objectMapper);
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.activeKeyId = requireText(activeKeyId, "activeKeyId");
        this.keys = validatedKeys(keys);
        if (!this.keys.containsKey(this.activeKeyId)) {
            throw new IllegalArgumentException("activeKeyId must have a matching key");
        }
        this.maximumLifetime = requirePositiveWholeSeconds(maximumLifetime, "maximumLifetime");
        this.clockSkew = requireNonNegativeWholeSeconds(clockSkew, "clockSkew");
        this.tokenClassifier = Objects.requireNonNull(tokenClassifier, "tokenClassifier must not be null");
    }

    @Override
    public String issue(AsyncJobWritebackContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (!activeKeyId.equals(context.keyId())) {
            throw new IllegalArgumentException("context keyId must equal the active key ID");
        }
        Instant issuedAt = toEpochSecond(context.issuedAt());
        Instant expiresAt = toEpochSecond(context.expiresAt());
        validateTimes(issuedAt, expiresAt, clock.instant());
        try {
            ObjectNode header = objectMapper.createObjectNode();
            header.put("alg", ALGORITHM);
            header.put("typ", TOKEN_TYPE);
            header.put("kid", activeKeyId);

            ObjectNode claims = objectMapper.createObjectNode();
            claims.put("tenantId", context.tenantId().toString());
            claims.put("sourceAppId", context.sourceAppId().toString());
            claims.put("jobId", context.jobId().toString());
            claims.put("attempt", context.attempt());
            claims.put("invocationCode", context.invocationCode());
            ArrayNode operations = claims.putArray("allowedOperations");
            context.allowedOperations().stream()
                    .sorted(Comparator.comparing(Enum::name))
                    .map(Enum::name)
                    .forEach(operations::add);
            claims.put("iat", issuedAt.getEpochSecond());
            claims.put("exp", expiresAt.getEpochSecond());

            String encodedHeader = encode(objectMapper.writeValueAsBytes(header));
            String encodedClaims = encode(objectMapper.writeValueAsBytes(claims));
            String signingInput = encodedHeader + "." + encodedClaims;
            String token = signingInput + "." + encode(sign(signingInput, keys.get(activeKeyId)));
            log.info("asyncJobWritebackTokenIssued tenantId={} sourceAppId={} jobId={} attempt={} operationCount={} expiresAt={}",
                    context.tenantId(), context.sourceAppId(), context.jobId(), context.attempt(),
                    context.allowedOperations().size(), expiresAt);
            return token;
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("HmacSHA256 is not available", exception);
        } catch (RuntimeException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException("could not serialize async job writeback token", exception);
        }
    }

    @Override
    public boolean supports(String token) {
        return supports(token, tokenClassifier.classify(token));
    }

    @Override
    public boolean supports(String token, AsyncJobWritebackTokenClassification classification) {
        if (classification != AsyncJobWritebackTokenClassification.DEDICATED) {
            return false;
        }
        try {
            segments(token);
            return true;
        } catch (RuntimeException exception) {
            return false;
        }
    }

    @Override
    public AsyncJobWritebackContext verify(String token, Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        try {
            TokenSegments segments = segments(token);
            JsonNode header = decodeJson(segments.header());
            requireHeader(header);
            String keyId = requireText(text(header, "kid"), "kid");
            byte[] key = keys.get(keyId);
            if (key == null) {
                throw invalidToken();
            }

            String signingInput = segments.header() + "." + segments.payload();
            byte[] expectedSignature = sign(signingInput, key);
            if (!MessageDigest.isEqual(expectedSignature, segments.signature())) {
                throw invalidToken();
            }

            JsonNode claims = decodeJson(segments.payload());
            Long tenantId = parseStringLong(claims, "tenantId");
            Long sourceAppId = parseStringLong(claims, "sourceAppId");
            Long jobId = parseStringLong(claims, "jobId");
            int attempt = parseInt(claims, "attempt");
            String invocationCode = requireText(text(claims, "invocationCode"), "invocationCode");
            Set<AsyncJobWritebackOperation> allowedOperations = parseOperations(claims);
            Instant issuedAt = parseInstant(claims, "iat");
            Instant expiresAt = parseInstant(claims, "exp");
            validateTimes(issuedAt, expiresAt, now);

            AsyncJobWritebackContext verified = new AsyncJobWritebackContext(
                    tenantId,
                    sourceAppId,
                    jobId,
                    attempt,
                    invocationCode,
                    allowedOperations,
                    issuedAt,
                    expiresAt,
                    keyId
            );
            log.info("asyncJobWritebackTokenVerified tenantId={} sourceAppId={} jobId={} attempt={} operationCount={} expiresAt={}",
                    verified.tenantId(), verified.sourceAppId(), verified.jobId(), verified.attempt(),
                    verified.allowedOperations().size(), verified.expiresAt());
            return verified;
        } catch (IllegalArgumentException exception) {
            log.warn("asyncJobWritebackTokenVerifyFailed reason=invalid");
            throw invalidToken();
        } catch (GeneralSecurityException exception) {
            log.error("asyncJobWritebackTokenVerifyFailed reason=crypto_unavailable errorType={}",
                    exception.getClass().getName());
            throw new IllegalStateException("HmacSHA256 is not available", exception);
        } catch (RuntimeException exception) {
            log.warn("asyncJobWritebackTokenVerifyFailed reason=invalid errorType={}", exception.getClass().getName());
            throw invalidToken();
        } catch (Exception exception) {
            log.warn("asyncJobWritebackTokenVerifyFailed reason=invalid errorType={}", exception.getClass().getName());
            throw invalidToken();
        }
    }

    private void requireHeader(JsonNode header) {
        if (!header.isObject()
                || !ALGORITHM.equals(text(header, "alg"))
                || !TOKEN_TYPE.equals(text(header, "typ"))) {
            throw invalidToken();
        }
    }

    private Set<AsyncJobWritebackOperation> parseOperations(JsonNode claims) {
        JsonNode value = claims.get("allowedOperations");
        if (value == null || !value.isArray() || value.isEmpty()) {
            throw invalidToken();
        }
        EnumSet<AsyncJobWritebackOperation> operations = EnumSet.noneOf(AsyncJobWritebackOperation.class);
        for (JsonNode operation : value) {
            if (!operation.isTextual() || operation.textValue().isBlank()) {
                throw invalidToken();
            }
            operations.add(AsyncJobWritebackOperation.valueOf(operation.textValue()));
        }
        return Set.copyOf(operations);
    }

    private Long parseStringLong(JsonNode claims, String fieldName) {
        JsonNode value = claims.get(fieldName);
        if (value == null || !value.isTextual()) {
            throw invalidToken();
        }
        return Long.valueOf(value.textValue());
    }

    private int parseInt(JsonNode claims, String fieldName) {
        JsonNode value = claims.get(fieldName);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) {
            throw invalidToken();
        }
        return value.intValue();
    }

    private Instant parseInstant(JsonNode claims, String fieldName) {
        JsonNode value = claims.get(fieldName);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
            throw invalidToken();
        }
        return Instant.ofEpochSecond(value.longValue());
    }

    private void validateTimes(Instant issuedAt, Instant expiresAt, Instant now) {
        Objects.requireNonNull(issuedAt, "issuedAt must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        if (!expiresAt.isAfter(issuedAt)
                || Duration.between(issuedAt, expiresAt).compareTo(maximumLifetime) > 0
                || issuedAt.isAfter(now.plus(clockSkew))
                || !now.isBefore(expiresAt.plus(clockSkew))) {
            throw invalidToken();
        }
    }

    private Instant toEpochSecond(Instant value) {
        Objects.requireNonNull(value, "instant must not be null");
        return Instant.ofEpochSecond(value.getEpochSecond());
    }

    private TokenSegments segments(String token) {
        if (token == null || token.isEmpty()
                || token.length() > CompactAsyncJobWritebackTokenClassifier.MAX_TOKEN_CHARACTERS) {
            throw invalidToken();
        }
        int firstSeparator = token.indexOf('.');
        int secondSeparator = firstSeparator < 0 ? -1 : token.indexOf('.', firstSeparator + 1);
        if (firstSeparator <= 0
                || secondSeparator <= firstSeparator + 1
                || secondSeparator == token.length() - 1
                || token.indexOf('.', secondSeparator + 1) >= 0) {
            throw invalidToken();
        }
        String header = token.substring(0, firstSeparator);
        String payload = token.substring(firstSeparator + 1, secondSeparator);
        String signature = token.substring(secondSeparator + 1);
        if (header.length() > CompactAsyncJobWritebackTokenClassifier.MAX_HEADER_SEGMENT_CHARACTERS
                || payload.length() > MAX_PAYLOAD_SEGMENT_CHARACTERS
                || signature.length() > MAX_SIGNATURE_SEGMENT_CHARACTERS) {
            throw invalidToken();
        }
        byte[] decodedSignature;
        try {
            decodedSignature = BASE64_DECODER.decode(signature);
        } catch (IllegalArgumentException exception) {
            throw invalidToken();
        }
        if (decodedSignature.length != HS256_SIGNATURE_BYTES) {
            throw invalidToken();
        }
        return new TokenSegments(header, payload, decodedSignature);
    }

    private JsonNode decodeJson(String segment) {
        try {
            return objectMapper.readTree(BASE64_DECODER.decode(segment));
        } catch (Exception exception) {
            throw invalidToken();
        }
    }

    private ObjectMapper strictCopy(ObjectMapper source) {
        return Objects.requireNonNull(source, "objectMapper must not be null").rebuild()
                .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    }

    private String text(JsonNode node, String fieldName) {
        JsonNode value = node.get(fieldName);
        return value != null && value.isTextual() ? value.textValue() : null;
    }

    private byte[] sign(String signingInput, byte[] key) throws GeneralSecurityException {
        Mac mac = Mac.getInstance(MAC_ALGORITHM);
        mac.init(new SecretKeySpec(key, MAC_ALGORITHM));
        return mac.doFinal(signingInput.getBytes(StandardCharsets.US_ASCII));
    }

    private String encode(byte[] value) {
        return BASE64_ENCODER.encodeToString(value);
    }

    private Map<String, byte[]> validatedKeys(Map<String, String> source) {
        Objects.requireNonNull(source, "keys must not be null");
        Map<String, byte[]> validated = new LinkedHashMap<>();
        source.forEach((keyId, encodedKey) -> validated.put(
                requireText(keyId, "keyId"),
                decodeKey(encodedKey)
        ));
        return Map.copyOf(validated);
    }

    private byte[] decodeKey(String encodedKey) {
        requireText(encodedKey, "key");
        try {
            byte[] decodedKey = BASE64_DECODER.decode(encodedKey);
            if (decodedKey.length < 32) {
                throw new IllegalArgumentException("writeback token keys must contain at least 256 bits");
            }
            return decodedKey;
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "writeback token keys must be valid Base64URL with at least 256 bits"
            );
        }
    }

    private Duration requirePositiveWholeSeconds(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative() || value.getNano() != 0) {
            throw new IllegalArgumentException(name + " must be at least one whole second");
        }
        return value;
    }

    private Duration requireNonNegativeWholeSeconds(Duration value, String name) {
        if (value == null || value.isNegative() || value.getNano() != 0) {
            throw new IllegalArgumentException(name + " must be a non-negative whole-second duration");
        }
        return value;
    }

    private String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private IllegalArgumentException invalidToken() {
        return new IllegalArgumentException("invalid async job writeback token");
    }

    private record TokenSegments(String header, String payload, byte[] signature) {
    }
}
