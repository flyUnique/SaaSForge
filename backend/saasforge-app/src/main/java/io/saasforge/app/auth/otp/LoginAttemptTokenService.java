package io.saasforge.app.auth.otp;

import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.verification.domain.VerificationChannel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;

public final class LoginAttemptTokenService {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptTokenService.class);

    private static final String AES_GCM = "AES/GCM/NoPadding";
    private static final String AES = "AES";
    private static final int SECRET_MINIMUM_BYTES = 32;
    private static final int VERSION = 2;
    private static final int NONCE_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final int FIXED_TEXT_BYTES = 64;
    private static final int PLAINTEXT_BYTES = 384;
    private static final int TOKEN_BYTES = NONCE_BYTES + PLAINTEXT_BYTES + (GCM_TAG_BITS / Byte.SIZE);
    private static final byte ADMIN_BIZ_TYPE = 1;
    private static final byte CUSTOMER_BIZ_TYPE = 2;
    private static final Base64.Encoder BASE64_URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder BASE64_URL_DECODER = Base64.getUrlDecoder();

    private final SecretKeySpec encryptionKey;
    private final Clock clock;
    private final SecureRandom secureRandom;

    public LoginAttemptTokenService(String secret, Clock clock) {
        this(secret, clock, new SecureRandom());
    }

    LoginAttemptTokenService(String secret, Clock clock, SecureRandom secureRandom) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < SECRET_MINIMUM_BYTES) {
            throw new IllegalArgumentException("secret must be at least 32 bytes");
        }
        this.encryptionKey = new SecretKeySpec(deriveEncryptionKey(secret), AES);
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom must not be null");
    }

    public LoginAttemptToken issue(LoginAttemptToken attempt) {
        Objects.requireNonNull(attempt, "attempt must not be null");
        if (attempt.expiresAt() == null || !attempt.expiresAt().isAfter(clock.instant())) {
            throw new IllegalArgumentException("attempt expiresAt must be in the future");
        }
        validateAttempt(attempt.challengeId(), attempt.channel(), attempt.recipientHash(), attempt.bizType(), attempt.bizId(),
                attempt.loginAllowed());
        validateClientBinding(attempt.appId(), attempt.appCode(), attempt.clientCode(), attempt.refreshClientType());
        byte[] nonce = new byte[NONCE_BYTES];
        secureRandom.nextBytes(nonce);
        byte[] ciphertext = encrypt(encodeAttempt(attempt), nonce);
        ByteBuffer token = ByteBuffer.allocate(NONCE_BYTES + ciphertext.length);
        token.put(nonce);
        token.put(ciphertext);
        LoginAttemptToken issued = new LoginAttemptToken(
                BASE64_URL_ENCODER.encodeToString(token.array()),
                attempt.challengeId(),
                attempt.channel(),
                attempt.recipientHash(),
                attempt.bizType(),
                attempt.bizId(),
                attempt.expiresAt(),
                attempt.loginAllowed(),
                attempt.appId(),
                attempt.appCode(),
                attempt.clientCode(),
                attempt.refreshClientType()
        );
        log.info("loginAttemptTokenIssued challengeId={} channel={} bizType={} loginAllowed={} expiresAt={}",
                issued.challengeId(), issued.channel(), issued.bizType(), issued.loginAllowed(), issued.expiresAt());
        return issued;
    }

    public LoginAttemptToken parse(String token) {
        if (token == null || token.isBlank()) {
            log.warn("loginAttemptTokenParseFailed reason=missing");
            throw invalidToken();
        }
        try {
            byte[] encoded = BASE64_URL_DECODER.decode(token);
            if (encoded.length != TOKEN_BYTES) {
                throw invalidToken();
            }
            byte[] nonce = Arrays.copyOfRange(encoded, 0, NONCE_BYTES);
            byte[] ciphertext = Arrays.copyOfRange(encoded, NONCE_BYTES, encoded.length);
            LoginAttemptToken attempt = decodeAttempt(decrypt(ciphertext, nonce), token);
            if (!attempt.expiresAt().isAfter(clock.instant())) {
                log.warn("loginAttemptTokenParseFailed reason=expired challengeId={} channel={} bizType={} loginAllowed={} expiresAt={}",
                        attempt.challengeId(), attempt.channel(), attempt.bizType(), attempt.loginAllowed(), attempt.expiresAt());
                throw new AuthTokenException("login attempt token expired");
            }
            log.info("loginAttemptTokenParsed challengeId={} channel={} bizType={} loginAllowed={} expiresAt={}",
                    attempt.challengeId(), attempt.channel(), attempt.bizType(), attempt.loginAllowed(), attempt.expiresAt());
            return attempt;
        } catch (AuthTokenException exception) {
            if (!"login attempt token expired".equals(exception.getMessage())) {
                log.warn("loginAttemptTokenParseFailed reason={}", exception.getMessage());
            }
            throw exception;
        } catch (Exception exception) {
            log.warn("loginAttemptTokenParseFailed reason=invalid errorType={}", exception.getClass().getName());
            throw invalidToken();
        }
    }

    private byte[] encodeAttempt(LoginAttemptToken attempt) {
        ByteBuffer payload = ByteBuffer.allocate(PLAINTEXT_BYTES);
        payload.put((byte) VERSION);
        payload.put(channelCode(attempt.channel()));
        payload.put(bizTypeCode(attempt.bizType()));
        payload.put((byte) (attempt.loginAllowed() ? 1 : 0));
        payload.putLong(attempt.challengeId() == null ? 0L : attempt.challengeId());
        payload.putLong(attempt.expiresAt().getEpochSecond());
        payload.putInt(attempt.expiresAt().getNano());
        payload.putLong(attempt.appId());
        payload.put(refreshClientTypeCode(attempt.refreshClientType()));
        writeFixedText(payload, attempt.appCode());
        writeFixedText(payload, attempt.clientCode());
        writeFixedText(payload, attempt.bizId());
        writeFixedText(payload, attempt.recipientHash());
        byte[] padding = new byte[payload.remaining()];
        secureRandom.nextBytes(padding);
        payload.put(padding);
        return payload.array();
    }

    private LoginAttemptToken decodeAttempt(byte[] payload, String token) {
        if (payload.length != PLAINTEXT_BYTES) {
            throw invalidToken();
        }
        ByteBuffer buffer = ByteBuffer.wrap(payload);
        if (Byte.toUnsignedInt(buffer.get()) != VERSION) {
            throw invalidToken();
        }
        VerificationChannel channel = decodeChannel(buffer.get());
        String bizType = decodeBizType(buffer.get());
        byte flags = buffer.get();
        if (flags != 0 && flags != 1) {
            throw invalidToken();
        }
        boolean loginAllowed = flags == 1;
        long encodedChallengeId = buffer.getLong();
        Instant expiresAt = Instant.ofEpochSecond(buffer.getLong(), Integer.toUnsignedLong(buffer.getInt()));
        long appId = buffer.getLong();
        RefreshClientType refreshClientType = decodeRefreshClientType(buffer.get());
        String appCode = readFixedText(buffer);
        String clientCode = readFixedText(buffer);
        String bizId = readFixedText(buffer);
        String recipientHash = readFixedText(buffer);
        Long challengeId = encodedChallengeId == 0 ? null : encodedChallengeId;
        validateAttempt(challengeId, channel, recipientHash, bizType, bizId, loginAllowed);
        validateClientBinding(appId, appCode, clientCode, refreshClientType);
        return new LoginAttemptToken(
                token, challengeId, channel, recipientHash, bizType, bizId, expiresAt, loginAllowed,
                appId, appCode, clientCode, refreshClientType
        );
    }

    private byte[] encrypt(byte[] payload, byte[] nonce) {
        try {
            Cipher cipher = Cipher.getInstance(AES_GCM);
            cipher.init(Cipher.ENCRYPT_MODE, encryptionKey, new GCMParameterSpec(GCM_TAG_BITS, nonce));
            return cipher.doFinal(payload);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to encrypt login attempt token", exception);
        }
    }

    private byte[] decrypt(byte[] ciphertext, byte[] nonce) throws Exception {
        Cipher cipher = Cipher.getInstance(AES_GCM);
        cipher.init(Cipher.DECRYPT_MODE, encryptionKey, new GCMParameterSpec(GCM_TAG_BITS, nonce));
        return cipher.doFinal(ciphertext);
    }

    private static void writeFixedText(ByteBuffer buffer, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > FIXED_TEXT_BYTES || value.indexOf('\u0000') >= 0) {
            throw new IllegalArgumentException("login attempt field is too long or invalid");
        }
        buffer.put(bytes);
        buffer.position(buffer.position() + FIXED_TEXT_BYTES - bytes.length);
    }

    private static String readFixedText(ByteBuffer buffer) {
        byte[] bytes = new byte[FIXED_TEXT_BYTES];
        buffer.get(bytes);
        int length = 0;
        while (length < bytes.length && bytes[length] != 0) {
            length++;
        }
        for (int index = length; index < bytes.length; index++) {
            if (bytes[index] != 0) {
                throw invalidToken();
            }
        }
        return new String(bytes, 0, length, StandardCharsets.UTF_8);
    }

    private static void validateAttempt(
            Long challengeId,
            VerificationChannel channel,
            String recipientHash,
            String bizType,
            String bizId,
            boolean loginAllowed
    ) {
        if (channel == null || recipientHash == null || recipientHash.isBlank() || bizType == null || bizType.isBlank()
                || bizId == null || bizId.isBlank()) {
            throw invalidToken();
        }
        if (loginAllowed && (challengeId == null || challengeId <= 0)) {
            throw invalidToken();
        }
        if (!loginAllowed && challengeId != null) {
            throw invalidToken();
        }
        bizTypeCode(bizType);
    }

    private static void validateClientBinding(
            Long appId,
            String appCode,
            String clientCode,
            RefreshClientType refreshClientType
    ) {
        if (appId == null || appId <= 0 || appCode == null || appCode.isBlank()
                || clientCode == null || clientCode.isBlank() || refreshClientType == null) {
            throw invalidToken();
        }
    }

    private static byte channelCode(VerificationChannel channel) {
        return switch (channel) {
            case EMAIL -> 1;
            case SMS -> 2;
        };
    }

    private static VerificationChannel decodeChannel(byte value) {
        return switch (value) {
            case 1 -> VerificationChannel.EMAIL;
            case 2 -> VerificationChannel.SMS;
            default -> throw invalidToken();
        };
    }

    private static byte bizTypeCode(String bizType) {
        return switch (bizType) {
            case "SYS_USER_LOGIN" -> ADMIN_BIZ_TYPE;
            case "CUSTOMER_LOGIN" -> CUSTOMER_BIZ_TYPE;
            default -> throw invalidToken();
        };
    }

    private static String decodeBizType(byte value) {
        return switch (value) {
            case ADMIN_BIZ_TYPE -> "SYS_USER_LOGIN";
            case CUSTOMER_BIZ_TYPE -> "CUSTOMER_LOGIN";
            default -> throw invalidToken();
        };
    }

    private static byte refreshClientTypeCode(RefreshClientType refreshClientType) {
        return switch (refreshClientType) {
            case ADMIN_WEB -> 1;
            case MINIAPP -> 2;
            case PORTAL_WEB -> 3;
            case BUSINESS_WEB -> 4;
        };
    }

    private static RefreshClientType decodeRefreshClientType(byte value) {
        return switch (value) {
            case 1 -> RefreshClientType.ADMIN_WEB;
            case 2 -> RefreshClientType.MINIAPP;
            case 3 -> RefreshClientType.PORTAL_WEB;
            case 4 -> RefreshClientType.BUSINESS_WEB;
            default -> throw invalidToken();
        };
    }

    private static byte[] deriveEncryptionKey(String secret) {
        try {
            return Sha256Digests.rawBytes(secret.getBytes(StandardCharsets.UTF_8));
        } catch (Exception exception) {
            throw new IllegalStateException("failed to derive login attempt encryption key", exception);
        }
    }

    private static AuthTokenException invalidToken() {
        return new AuthTokenException("invalid login attempt token");
    }
}
