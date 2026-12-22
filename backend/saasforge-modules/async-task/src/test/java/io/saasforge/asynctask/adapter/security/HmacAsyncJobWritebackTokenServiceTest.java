package io.saasforge.asynctask.adapter.security;

import static io.saasforge.asynctask.core.AsyncJobWritebackOperation.PROGRESS;
import static io.saasforge.asynctask.core.AsyncJobWritebackOperation.RESULT;
import static io.saasforge.asynctask.core.AsyncJobWritebackOperation.STEP_RESULT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackContextHolder;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class HmacAsyncJobWritebackTokenServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-15T10:00:00Z");
    private static final Long SOURCE_APP_ID = 42L;
    private static final String ACTIVE_KEY_ID = "wb-v2";
    private static final String ACTIVE_KEY = key("0123456789abcdef0123456789abcdef");
    private static final String OLD_KEY = key("abcdef0123456789abcdef0123456789");
    private static final Duration MAX_LIFETIME = Duration.ofHours(2);
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);
    private static final int MAX_TOKEN_CHARACTERS = 4_096;
    private static final int MAX_HEADER_CHARACTERS = 512;
    private static final int MAX_PAYLOAD_CHARACTERS = 3_584;
    private static final int MAX_SIGNATURE_CHARACTERS = 64;

    private final ObjectMapper objectMapper = tools.jackson.databind.json.JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final HmacAsyncJobWritebackTokenService service = service(
            ACTIVE_KEY_ID,
            Map.of("wb-v1", OLD_KEY, ACTIVE_KEY_ID, ACTIVE_KEY)
    );

    @AfterEach
    void clearContext() {
        AsyncJobWritebackContextHolder.clearContext();
    }

    @Test
    void issuedTokenRoundTripsAllCapabilityBindings() {
        AsyncJobWritebackContext context = context(
                1L,
                9001L,
                2,
                "inv-2",
                Set.of(PROGRESS, STEP_RESULT, RESULT),
                NOW,
                NOW.plus(Duration.ofMinutes(20)),
                ACTIVE_KEY_ID
        );

        String token = service.issue(context);
        AsyncJobWritebackContext verified = service.verify(token, clock.instant());

        assertThat(verified).isEqualTo(context);
    }

    @Test
    void issuedTokenUsesHs256ProtectedTypeAndActiveKeyId() throws JacksonException {
        String token = service.issue(defaultContext());

        JsonNode header = decodeJson(token.split("\\.")[0]);

        assertThat(header.get("alg").textValue()).isEqualTo("HS256");
        assertThat(header.get("typ").textValue()).isEqualTo("async-job-writeback");
        assertThat(header.get("kid").textValue()).isEqualTo(ACTIVE_KEY_ID);
    }

    @Test
    void longIdentifiersAreSerializedAsStringsWithoutPrecisionLoss() throws JacksonException {
        long tenantId = 9_007_199_254_740_993L;
        long jobId = Long.MAX_VALUE;

        String token = service.issue(context(
                tenantId,
                jobId,
                1,
                "inv-large-ids",
                Set.of(RESULT),
                NOW,
                NOW.plusSeconds(60),
                ACTIVE_KEY_ID
        ));
        JsonNode payload = decodeJson(token.split("\\.")[1]);

        assertThat(payload.get("tenantId").isTextual()).isTrue();
        assertThat(payload.get("tenantId").textValue()).isEqualTo(Long.toString(tenantId));
        assertThat(payload.get("sourceAppId").textValue()).isEqualTo(SOURCE_APP_ID.toString());
        assertThat(payload.get("jobId").isTextual()).isTrue();
        assertThat(payload.get("jobId").textValue()).isEqualTo(Long.toString(jobId));
        assertThat(service.verify(token, NOW).tenantId()).isEqualTo(tenantId);
        assertThat(service.verify(token, NOW).jobId()).isEqualTo(jobId);
    }

    @Test
    void expiredTokenIsRejectedBeyondConfiguredClockSkew() {
        String token = signedToken(
                header("HS256", "async-job-writeback", ACTIVE_KEY_ID),
                claims(NOW.minusSeconds(120), NOW.minusSeconds(31), List.of("RESULT")),
                ACTIVE_KEY
        );

        assertRejected(token);
    }

    @Test
    void tokenIssuedTooFarInTheFutureIsRejected() {
        String token = signedToken(
                header("HS256", "async-job-writeback", ACTIVE_KEY_ID),
                claims(NOW.plusSeconds(31), NOW.plusSeconds(90), List.of("RESULT")),
                ACTIVE_KEY
        );

        assertRejected(token);
    }

    @Test
    void issueRejectsTimesThatCollapseToTheSameEpochSecond() {
        AsyncJobWritebackContext subsecondContext = context(
                1L,
                9001L,
                1,
                "inv-subsecond",
                Set.of(RESULT),
                NOW.plusNanos(100_000_000),
                NOW.plusNanos(900_000_000),
                ACTIVE_KEY_ID
        );

        assertThatThrownBy(() -> service.issue(subsecondContext))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exactExpiryIsRejectedWhenClockSkewIsZero() {
        HmacAsyncJobWritebackTokenService zeroSkewService = service(
                ACTIVE_KEY_ID,
                Map.of(ACTIVE_KEY_ID, ACTIVE_KEY),
                MAX_LIFETIME,
                Duration.ZERO
        );
        String token = signedToken(
                header("HS256", "async-job-writeback", ACTIVE_KEY_ID),
                claims(NOW.minusSeconds(60), NOW, List.of("RESULT")),
                ACTIVE_KEY
        );

        assertThatThrownBy(() -> zeroSkewService.verify(token, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exactExpiryPlusConfiguredClockSkewIsRejected() {
        String token = signedToken(
                header("HS256", "async-job-writeback", ACTIVE_KEY_ID),
                claims(NOW.minusSeconds(120), NOW.minus(CLOCK_SKEW), List.of("RESULT")),
                ACTIVE_KEY
        );

        assertRejected(token);
    }

    @Test
    void instantImmediatelyBeforeExpiryPlusClockSkewIsAccepted() {
        Instant expiresAt = NOW.minus(CLOCK_SKEW);
        String token = signedToken(
                header("HS256", "async-job-writeback", ACTIVE_KEY_ID),
                claims(NOW.minusSeconds(120), expiresAt, List.of("RESULT")),
                ACTIVE_KEY
        );

        assertThat(service.verify(token, NOW.minusNanos(1)).expiresAt()).isEqualTo(expiresAt);
    }

    @Test
    void issueUsesTheSameExactExpiryBoundaryAsVerification() {
        AsyncJobWritebackContext context = context(
                1L,
                9001L,
                1,
                "inv-expiry-boundary",
                Set.of(RESULT),
                NOW.minusSeconds(120),
                NOW.minus(CLOCK_SKEW),
                ACTIVE_KEY_ID
        );

        assertThatThrownBy(() -> service.issue(context))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tokenAtConfiguredMaximumLifetimeIsAccepted() {
        String token = signedToken(
                header("HS256", "async-job-writeback", ACTIVE_KEY_ID),
                claims(NOW, NOW.plus(MAX_LIFETIME), List.of("RESULT")),
                ACTIVE_KEY
        );

        assertThat(service.verify(token, NOW).expiresAt()).isEqualTo(NOW.plus(MAX_LIFETIME));
    }

    @Test
    void serviceConfigurationRejectsSubsecondLifetimeAndClockSkew() {
        assertThatThrownBy(() -> service(
                ACTIVE_KEY_ID,
                Map.of(ACTIVE_KEY_ID, ACTIVE_KEY),
                Duration.ofMillis(500),
                Duration.ZERO
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service(
                ACTIVE_KEY_ID,
                Map.of(ACTIVE_KEY_ID, ACTIVE_KEY),
                Duration.ofSeconds(1),
                Duration.ofMillis(500)
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unknownKeyIdIsRejected() {
        String token = signedToken(
                header("HS256", "async-job-writeback", "wb-unknown"),
                claims(NOW, NOW.plusSeconds(60), List.of("RESULT")),
                key("fedcba9876543210fedcba9876543210")
        );

        assertRejected(token);
    }

    @Test
    void alteredPayloadIsRejected() throws JacksonException {
        String token = service.issue(defaultContext());
        String[] segments = token.split("\\.");
        JsonNode payload = decodeJson(segments[1]);
        ((tools.jackson.databind.node.ObjectNode) payload).put("jobId", "9002");
        String alteredPayload = encode(objectMapper.writeValueAsBytes(payload));

        assertRejected(segments[0] + "." + alteredPayload + "." + segments[2]);
    }

    @Test
    void missingSourceAppClaimIsRejectedFailClosed() {
        String legacyClaims = validClaimsJson().replace("\"sourceAppId\":\"42\",", "");

        assertRejected(signedToken(validHeaderJson(), legacyClaims, ACTIVE_KEY));
    }

    @Test
    void alteredSourceAppClaimIsRejectedBySignature() throws JacksonException {
        String token = service.issue(defaultContext());
        String[] segments = token.split("\\.");
        JsonNode payload = decodeJson(segments[1]);
        ((tools.jackson.databind.node.ObjectNode) payload).put("sourceAppId", "43");

        assertRejected(segments[0] + "." + encode(objectMapper.writeValueAsBytes(payload)) + "." + segments[2]);
    }

    @Test
    void alteredSignatureIsRejected() {
        String token = service.issue(defaultContext());
        String[] segments = token.split("\\.");
        String alteredSignature = flipFirstCharacter(segments[2]);

        assertRejected(segments[0] + "." + segments[1] + "." + alteredSignature);
    }

    @Test
    void signedHeaderWithDuplicateProtectedFieldIsRejected() {
        String duplicateHeader = "{\"alg\":\"HS256\",\"typ\":\"JWT\","
                + "\"typ\":\"async-job-writeback\",\"kid\":\"" + ACTIVE_KEY_ID + "\"}";
        String token = signedToken(duplicateHeader, validClaimsJson(), ACTIVE_KEY);

        assertRejected(token);
    }

    @Test
    void signedPayloadWithDuplicateCapabilityClaimIsRejected() {
        String duplicateClaims = "{\"tenantId\":\"999\",\"tenantId\":\"1\",\"sourceAppId\":\"42\","
                + "\"jobId\":\"9001\",\"attempt\":1,\"invocationCode\":\"inv-1\","
                + "\"allowedOperations\":[\"RESULT\"],\"iat\":" + NOW.getEpochSecond()
                + ",\"exp\":" + NOW.plusSeconds(60).getEpochSecond() + "}";
        String token = signedToken(validHeaderJson(), duplicateClaims, ACTIVE_KEY);

        assertRejected(token);
    }

    @Test
    void signedHeaderWithTrailingSecondRootIsRejected() {
        String token = signedToken(validHeaderJson() + " {}", validClaimsJson(), ACTIVE_KEY);

        assertRejected(token);
    }

    @Test
    void signedPayloadWithTrailingSecondRootIsRejected() {
        String token = signedToken(validHeaderJson(), validClaimsJson() + " []", ACTIVE_KEY);

        assertRejected(token);
    }

    @Test
    void strictTokenParsingDoesNotMutateTheProvidedObjectMapper() {
        assertThat(objectMapper.isEnabled(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)).isFalse();
        assertThat(objectMapper.isEnabled(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)).isFalse();

        service.issue(defaultContext());

        assertThat(objectMapper.isEnabled(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)).isFalse();
        assertThat(objectMapper.isEnabled(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)).isFalse();
    }

    @Test
    void tokenOverTheTotalCharacterLimitIsRejectedBeforeParsing() {
        String token = signedToken(paddedHeaderJson(303), paddedClaimsJson(2_520), ACTIVE_KEY);
        String[] segments = token.split("\\.");
        assertThat(segments[0]).hasSizeLessThanOrEqualTo(MAX_HEADER_CHARACTERS);
        assertThat(segments[1]).hasSizeLessThanOrEqualTo(MAX_PAYLOAD_CHARACTERS);
        assertThat(segments[2]).hasSizeLessThanOrEqualTo(MAX_SIGNATURE_CHARACTERS);
        assertThat(token).hasSizeGreaterThan(MAX_TOKEN_CHARACTERS);

        assertUnsupportedAndRejected(token);
    }

    @Test
    void headerSegmentOverItsCharacterLimitIsRejectedBeforeJsonParsing() {
        String token = signedToken(paddedHeaderJson(400), validClaimsJson(), ACTIVE_KEY);
        assertThat(token.split("\\.")[0]).hasSizeGreaterThan(MAX_HEADER_CHARACTERS);
        assertThat(token).hasSizeLessThan(MAX_TOKEN_CHARACTERS);

        assertUnsupportedAndRejected(token);
    }

    @Test
    void payloadSegmentOverItsCharacterLimitIsRejectedBeforeJsonParsing() {
        String token = signedToken(validHeaderJson(), paddedClaimsJson(2_600), ACTIVE_KEY);
        assertThat(token.split("\\.")[1]).hasSizeGreaterThan(MAX_PAYLOAD_CHARACTERS);
        assertThat(token).hasSizeLessThan(MAX_TOKEN_CHARACTERS);

        assertUnsupportedAndRejected(token);
    }

    @Test
    void signatureSegmentOverItsCharacterLimitIsRejectedBeforeBase64Decoding() {
        String token = service.issue(defaultContext());
        String[] segments = token.split("\\.");
        String oversizedSignature = "A".repeat(MAX_SIGNATURE_CHARACTERS + 1);
        String oversizedToken = segments[0] + "." + segments[1] + "." + oversizedSignature;

        assertUnsupportedAndRejected(oversizedToken);
    }

    @Test
    void signatureMustDecodeToExactly256Bits() {
        String token = service.issue(defaultContext());
        String[] segments = token.split("\\.");
        String shortSignature = encode(new byte[31]);
        String shortSignatureToken = segments[0] + "." + segments[1] + "." + shortSignature;

        assertUnsupportedAndRejected(shortSignatureToken);
    }

    @Test
    void malformedBase64UrlSignatureIsNotSupported() {
        String token = service.issue(defaultContext());
        String[] segments = token.split("\\.");
        String malformedToken = segments[0] + "." + segments[1] + ".***";

        assertUnsupportedAndRejected(malformedToken);
    }

    @Test
    void wrongProtectedTypeIsRejected() {
        String token = signedToken(
                header("HS256", "JWT", ACTIVE_KEY_ID),
                claims(NOW, NOW.plusSeconds(60), List.of("RESULT")),
                ACTIVE_KEY
        );

        assertRejected(token);
    }

    @Test
    void wrongAlgorithmIsRejectedEvenWithTheDedicatedType() {
        String token = signedToken(
                header("HS512", "async-job-writeback", ACTIVE_KEY_ID),
                claims(NOW, NOW.plusSeconds(60), List.of("RESULT")),
                ACTIVE_KEY
        );

        assertRejected(token);
    }

    @Test
    void emptyOrBlankOperationSetIsRejected() {
        String emptyToken = signedToken(
                header("HS256", "async-job-writeback", ACTIVE_KEY_ID),
                claims(NOW, NOW.plusSeconds(60), List.of()),
                ACTIVE_KEY
        );
        String blankToken = signedToken(
                header("HS256", "async-job-writeback", ACTIVE_KEY_ID),
                claims(NOW, NOW.plusSeconds(60), List.of(" ")),
                ACTIVE_KEY
        );

        assertRejected(emptyToken);
        assertRejected(blankToken);
    }

    @Test
    void tokenOverConfiguredMaximumLifetimeIsRejected() {
        String token = signedToken(
                header("HS256", "async-job-writeback", ACTIVE_KEY_ID),
                claims(NOW, NOW.plus(MAX_LIFETIME).plusSeconds(1), List.of("RESULT")),
                ACTIVE_KEY
        );

        assertRejected(token);
    }

    @Test
    void rotatedKeyringVerifiesOldTokensButIssuesWithTheActiveKey() throws JacksonException {
        HmacAsyncJobWritebackTokenService oldService = service("wb-v1", Map.of("wb-v1", OLD_KEY));
        String oldToken = oldService.issue(context(
                1L,
                9001L,
                1,
                "inv-old",
                Set.of(RESULT),
                NOW,
                NOW.plusSeconds(60),
                "wb-v1"
        ));

        assertThat(service.verify(oldToken, NOW).keyId()).isEqualTo("wb-v1");
        String newToken = service.issue(defaultContext());
        assertThat(decodeJson(newToken.split("\\.")[0]).get("kid").textValue())
                .isEqualTo(ACTIVE_KEY_ID);
    }

    @Test
    void invalidBase64UrlKeyFailsFastWithoutLeakingTheConfiguredValue() {
        String invalidKey = "not-a-base64url-key!";

        assertThatThrownBy(() -> service(ACTIVE_KEY_ID, Map.of(ACTIVE_KEY_ID, invalidKey)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining(invalidKey);
    }

    @Test
    void decodedKeyShorterThan256BitsFailsFast() {
        String shortKey = key("1234567890123456789012345678901");

        assertThatThrownBy(() -> service(ACTIVE_KEY_ID, Map.of(ACTIVE_KEY_ID, shortKey)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining(shortKey);
    }

    @Test
    void invalidInactiveRotationKeyAlsoFailsFast() {
        String invalidOldKey = "invalid-old-key!";

        assertThatThrownBy(() -> service(
                ACTIVE_KEY_ID,
                Map.of(ACTIVE_KEY_ID, ACTIVE_KEY, "wb-v1", invalidOldKey)
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining(invalidOldKey);
    }

    @Test
    void issueRejectsContextWhoseKeyIdIsNotTheActiveKey() {
        AsyncJobWritebackContext wrongKeyContext = context(
                1L,
                9001L,
                1,
                "inv-wrong-key",
                Set.of(RESULT),
                NOW,
                NOW.plusSeconds(60),
                "wb-v1"
        );

        assertThatThrownBy(() -> service.issue(wrongKeyContext))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void supportsOnlyTokensWithTheDedicatedProtectedType() {
        String ordinaryToken = signedToken(
                header("HS256", "JWT", ACTIVE_KEY_ID),
                claims(NOW, NOW.plusSeconds(60), List.of("RESULT")),
                ACTIVE_KEY
        );

        assertThat(service.supports(service.issue(defaultContext()))).isTrue();
        assertThat(service.supports(ordinaryToken)).isFalse();
        assertThat(service.supports("ordinary-opaque-bearer-token")).isFalse();
        assertThat(service.supports("")).isFalse();
        assertThat(service.supports(null)).isFalse();
    }

    @Test
    void contextHolderSupportsSetGetRequireAndClear() {
        AsyncJobWritebackContext context = defaultContext();

        assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();
        assertThatThrownBy(AsyncJobWritebackContextHolder::requireContext)
                .isInstanceOf(IllegalStateException.class);

        AsyncJobWritebackContextHolder.setContext(context);

        assertThat(AsyncJobWritebackContextHolder.getContext()).contains(context);
        assertThat(AsyncJobWritebackContextHolder.requireContext()).isEqualTo(context);

        AsyncJobWritebackContextHolder.clearContext();
        assertThat(AsyncJobWritebackContextHolder.getContext()).isEmpty();
    }

    private HmacAsyncJobWritebackTokenService service(String activeKeyId, Map<String, String> keys) {
        return service(activeKeyId, keys, MAX_LIFETIME, CLOCK_SKEW);
    }

    private HmacAsyncJobWritebackTokenService service(
            String activeKeyId,
            Map<String, String> keys,
            Duration maximumLifetime,
            Duration clockSkew
    ) {
        return new HmacAsyncJobWritebackTokenService(
                objectMapper,
                clock,
                activeKeyId,
                keys,
                maximumLifetime,
                clockSkew
        );
    }

    private AsyncJobWritebackContext defaultContext() {
        return context(
                1L,
                9001L,
                2,
                "inv-2",
                Set.of(PROGRESS, STEP_RESULT, RESULT),
                NOW,
                NOW.plus(Duration.ofMinutes(20)),
                ACTIVE_KEY_ID
        );
    }

    private AsyncJobWritebackContext context(
            Long tenantId,
            Long jobId,
            int attempt,
            String invocationCode,
            Set<AsyncJobWritebackOperation> allowedOperations,
            Instant issuedAt,
            Instant expiresAt,
            String keyId
    ) {
        return new AsyncJobWritebackContext(
                tenantId,
                SOURCE_APP_ID,
                jobId,
                attempt,
                invocationCode,
                allowedOperations,
                issuedAt,
                expiresAt,
                keyId
        );
    }

    private Map<String, Object> header(String algorithm, String type, String keyId) {
        return Map.of("alg", algorithm, "typ", type, "kid", keyId);
    }

    private Map<String, Object> claims(Instant issuedAt, Instant expiresAt, List<String> operations) {
        return Map.of(
                "tenantId", "1",
                "sourceAppId", "42",
                "jobId", "9001",
                "attempt", 1,
                "invocationCode", "inv-1",
                "allowedOperations", operations,
                "iat", issuedAt.getEpochSecond(),
                "exp", expiresAt.getEpochSecond()
        );
    }

    private String signedToken(Map<String, Object> header, Map<String, Object> claims, String key) {
        try {
            String encodedHeader = encode(objectMapper.writeValueAsBytes(header));
            String encodedPayload = encode(objectMapper.writeValueAsBytes(claims));
            return signedEncodedToken(encodedHeader, encodedPayload, key);
        } catch (JacksonException | GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private String signedToken(String headerJson, String claimsJson, String key) {
        try {
            return signedEncodedToken(
                    encode(headerJson.getBytes(StandardCharsets.UTF_8)),
                    encode(claimsJson.getBytes(StandardCharsets.UTF_8)),
                    key
            );
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private String signedEncodedToken(String encodedHeader, String encodedPayload, String key)
            throws GeneralSecurityException {
        String signingInput = encodedHeader + "." + encodedPayload;
        return signingInput + "." + encode(sign(signingInput, key));
    }

    private String validHeaderJson() {
        return "{\"alg\":\"HS256\",\"typ\":\"async-job-writeback\","
                + "\"kid\":\"" + ACTIVE_KEY_ID + "\"}";
    }

    private String validClaimsJson() {
        return "{\"tenantId\":\"1\",\"sourceAppId\":\"42\",\"jobId\":\"9001\",\"attempt\":1,"
                + "\"invocationCode\":\"inv-1\",\"allowedOperations\":[\"RESULT\"],"
                + "\"iat\":" + NOW.getEpochSecond()
                + ",\"exp\":" + NOW.plusSeconds(60).getEpochSecond() + "}";
    }

    private String paddedHeaderJson(int paddingLength) {
        return "{\"alg\":\"HS256\",\"typ\":\"async-job-writeback\","
                + "\"kid\":\"" + ACTIVE_KEY_ID + "\",\"padding\":\""
                + "x".repeat(paddingLength) + "\"}";
    }

    private String paddedClaimsJson(int paddingLength) {
        String claims = validClaimsJson();
        return claims.substring(0, claims.length() - 1)
                + ",\"padding\":\"" + "x".repeat(paddingLength) + "\"}";
    }

    private JsonNode decodeJson(String segment) {
        try {
            return objectMapper.readTree(Base64.getUrlDecoder().decode(segment));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private byte[] sign(String signingInput, String key) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getUrlDecoder().decode(key), "HmacSHA256"));
        return mac.doFinal(signingInput.getBytes(StandardCharsets.US_ASCII));
    }

    private static String key(String rawKey) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(rawKey.getBytes(StandardCharsets.US_ASCII));
    }

    private String encode(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private String flipFirstCharacter(String value) {
        char replacement = value.charAt(0) == 'A' ? 'B' : 'A';
        return replacement + value.substring(1);
    }

    private void assertRejected(String token) {
        assertThatThrownBy(() -> service.verify(token, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void assertUnsupportedAndRejected(String token) {
        assertThat(service.supports(token)).isFalse();
        assertRejected(token);
    }
}
