package io.saasforge.app.im.provider.device;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import io.saasforge.app.im.provider.ImProviderAdapter.Config;
import io.saasforge.app.im.provider.ImProviderAdapter.Mode;
import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import io.saasforge.app.im.provider.ImProviderEnrollment.Challenge;
import io.saasforge.app.im.provider.ImProviderEnrollment.Phase;
import io.saasforge.app.im.provider.ImProviderEnrollment.Status;
import tools.jackson.databind.JsonNode;

import static io.saasforge.app.im.provider.device.DeviceImProtocol.JSON;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.JSON_HEADERS;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.opaque;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.parse;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.string;

final class QqDeviceEnrollment {
    private static final String REGISTRATION = "https://q.qq.com/lite/";
    private static final String QR_ORIGIN = "https://q.qq.com/qqbot/openclaw/connect.html?task_id=";
    private static final String UNAVAILABLE = "IM_QQ_ENROLLMENT_UNAVAILABLE";
    private static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int MAX_SECRET_BYTES = 4096;
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern TASK_ID = Pattern.compile("[A-Za-z0-9_-]{1,1024}");
    private final Clock clock;

    QqDeviceEnrollment(Clock clock) {
        this.clock = clock;
    }

    Challenge start(Transport transport) {
        byte[] secret = new byte[KEY_BYTES];
        RANDOM.nextBytes(secret);
        String encoded = Base64.getEncoder().encodeToString(secret);
        Arrays.fill(secret, (byte) 0);
        String task = string(request(transport, "create_bind_task", Map.of("key", encoded)), "task_id");
        if (!TASK_ID.matcher(task).matches()) {
            throw new IllegalStateException(UNAVAILABLE);
        }
        return new Challenge(QR_ORIGIN + task + "&source=&_wv=2",
                JSON.writeValueAsString(Map.of("task", task, "key", encoded)), clock.instant().plusSeconds(300));
    }

    Status poll(String state, Transport transport) {
        var nativeState = parse(state);
        if (nativeState.has("account")) {
            return verify(string(nativeState, "account"), string(nativeState, "secret"), transport);
        }
        String task = string(nativeState, "task");
        String key = string(nativeState, "key");
        if (!TASK_ID.matcher(task).matches() || !opaque(key, 64)) {
            throw new IllegalArgumentException(UNAVAILABLE);
        }
        JsonNode result = request(transport, "poll_bind_result", Map.of("task_id", task));
        JsonNode status = result.path("status");
        return switch (status.isIntegralNumber() && status.canConvertToInt() ? status.asInt() : -1) {
            case 0, 1 -> pending(state);
            case 2 -> verify(account(result.path("bot_appid")), decrypt(key, string(result, "bot_encrypt_secret")), transport);
            case 3 -> new Status(Phase.EXPIRED, null, null, Map.of(), Map.of());
            default -> throw new IllegalStateException(UNAVAILABLE);
        };
    }

    private static Status verify(String account, String secret, Transport transport) {
        if (!QqImProviderAdapter.accountId(account) || !opaque(secret, MAX_SECRET_BYTES)) {
            throw new IllegalStateException(UNAVAILABLE);
        }
        var candidate = new Config(account, Mode.STREAM, Map.of(), Map.of("app_secret", secret));
        if (!confirmed(candidate, transport)) {
            return pending(JSON.writeValueAsString(Map.of("account", account, "secret", secret)));
        }
        return new Status(Phase.COMPLETE, null, account, Map.of(), candidate.secrets());
    }

    private static boolean confirmed(Config candidate, Transport transport) {
        var task = new FutureTask<Boolean>(() -> QqImGateway.verify(candidate, transport));
        Thread.startVirtualThread(task);
        try {
            return task.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException pending) {
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("IM_QQ_ENROLLMENT_INTERRUPTED");
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof Error error) {
                throw error;
            }
            return false;
        } finally {
            task.cancel(true);
        }
    }

    private static String account(JsonNode id) {
        return id.isTextual() || id.isIntegralNumber() ? id.asString() : "";
    }

    private static String decrypt(String encodedKey, String encodedSecret) {
        if (encodedSecret.isEmpty() || encodedSecret.length() > 6000) {
            throw new IllegalStateException(UNAVAILABLE);
        }
        byte[] key = null;
        byte[] plaintext = null;
        try {
            key = Base64.getDecoder().decode(encodedKey);
            byte[] payload = Base64.getDecoder().decode(encodedSecret);
            int minimum = NONCE_BYTES + TAG_BITS / Byte.SIZE;
            if (key.length != KEY_BYTES || payload.length <= minimum || payload.length > minimum + MAX_SECRET_BYTES) {
                throw new IllegalStateException(UNAVAILABLE);
            }
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, payload, 0, NONCE_BYTES));
            plaintext = cipher.doFinal(payload, NONCE_BYTES, payload.length - NONCE_BYTES);
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(plaintext)).toString();
        } catch (GeneralSecurityException | CharacterCodingException | IllegalArgumentException invalid) {
            throw new IllegalStateException(UNAVAILABLE);
        } finally {
            if (key != null) {
                Arrays.fill(key, (byte) 0);
            }
            if (plaintext != null) {
                Arrays.fill(plaintext, (byte) 0);
            }
        }
    }

    private static Status pending(String state) {
        return new Status(Phase.WAIT_SCAN, state, null, Map.of(), Map.of());
    }

    private static JsonNode request(Transport transport, String endpoint, Map<String, String> request) {
        try {
            var result = transport.exchange("POST", URI.create(REGISTRATION + endpoint), JSON_HEADERS,
                    JSON.writeValueAsBytes(request), TIMEOUT);
            var response = parse(result.body());
            JsonNode code = response.path("retcode");
            JsonNode payload = response.path("data");
            if (result.status() == 200 && code.isIntegralNumber() && code.canConvertToInt() && code.asInt() == 0 && payload.isObject()) {
                return payload;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("IM_QQ_ENROLLMENT_INTERRUPTED");
        } catch (IOException unavailable) {
            throw new IllegalStateException(UNAVAILABLE);
        }
        throw new IllegalStateException(UNAVAILABLE);
    }
}
