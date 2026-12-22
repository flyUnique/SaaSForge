package io.saasforge.app.im.provider.device;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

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

final class DingTalkDeviceEnrollment {
    private static final String REGISTRATION = "https://oapi.dingtalk.com/app/registration/";
    private static final String EXTERNAL_ERROR = "IM_DINGTALK_ENROLLMENT_UNAVAILABLE";
    private static final String PROOF_PHASE = "proof";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern PROOF = Pattern.compile("/connect [a-f0-9]{32}");
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private final Clock clock;

    DingTalkDeviceEnrollment(Clock clock) {
        this.clock = clock;
    }

    static boolean proofCommand(String text) {
        return PROOF.matcher(text).matches();
    }

    Challenge start(Transport transport) {
        String nonce = string(request(transport, "init", Map.of("source", "DING_DWS_CLAW")), "nonce");
        if (!opaque(nonce, 4096)) {
            throw new IllegalStateException(EXTERNAL_ERROR);
        }
        JsonNode result = request(transport, "begin", Map.of("nonce", nonce));
        String code = string(result, "device_code");
        String link = string(result, "verification_uri_complete");
        int ttl = positiveInt(result.path("expires_in"), 7200);
        int interval = positiveInt(result.path("interval"), 900);
        if (!opaque(code, 4096) || !DeviceImProtocol.officialQrLink(link, "open-dev.dingtalk.com", "/openapp/registration/")
                || ttl == 0 || interval == 0) {
            throw new IllegalStateException(EXTERNAL_ERROR);
        }
        return new Challenge(link, waitingState(code, interval, 0), clock.instant().plusSeconds(Math.min(ttl, 900)));
    }

    Status poll(String state, Transport transport) {
        JsonNode nativeState = parse(state);
        if (PROOF_PHASE.equals(string(nativeState, "phase"))) {
            return verifyDevice(state, nativeState, transport);
        }
        String code = string(nativeState, "device");
        int interval = positiveInt(nativeState.path("interval"), 900);
        if (!opaque(code, 4096) || interval == 0) {
            throw new IllegalArgumentException(EXTERNAL_ERROR);
        }
        if (nativeState.path("poll_after").asLong() > clock.instant().getEpochSecond()) {
            return new Status(Phase.WAIT_SCAN, state, null, Map.of(), Map.of());
        }
        var result = request(transport, "poll", Map.of("device_code", code));
        return switch (string(result, "status")) {
            case "WAITING" -> new Status(Phase.WAIT_SCAN,
                    waitingState(code, interval, clock.instant().plusSeconds(interval).getEpochSecond()), null, Map.of(), Map.of());
            case "FAIL", "EXPIRED" -> new Status(Phase.EXPIRED, null, null, Map.of(), Map.of());
            case "SUCCESS" -> awaitingProof(result);
            default -> throw new IllegalStateException(EXTERNAL_ERROR);
        };
    }

    private static Status awaitingProof(JsonNode result) {
        String client = string(result, "client_id");
        String secret = string(result, "client_secret");
        if (!opaque(client, 256) || !opaque(secret, 4096)) {
            throw new IllegalStateException(EXTERNAL_ERROR);
        }
        byte[] value = new byte[16];
        RANDOM.nextBytes(value);
        String proof = "/connect " + HexFormat.of().formatHex(value);
        String state = JSON.writeValueAsString(Map.of("phase", PROOF_PHASE, "client", client, "secret", secret, "proof", proof));
        return new Status(Phase.WAIT_MESSAGE, state, null, Map.of(), Map.of(), proof);
    }

    private static Status verifyDevice(String state, JsonNode nativeState, Transport transport) {
        String client = string(nativeState, "client");
        String secret = string(nativeState, "secret");
        String proof = string(nativeState, "proof");
        if (!opaque(client, 256) || !opaque(secret, 4096) || !proofCommand(proof)) {
            throw new IllegalArgumentException(EXTERNAL_ERROR);
        }
        Map<String, String> settings = observeProof(client, secret, proof, transport);
        return settings == null ? new Status(Phase.WAIT_MESSAGE, state, null, Map.of(), Map.of(), proof)
                : new Status(Phase.COMPLETE, null, client, settings, Map.of("app_secret", secret));
    }

    private static Map<String, String> observeProof(String client, String secret, String proof, Transport transport) {
        var verified = new AtomicReference<Map<String, String>>();
        var task = new FutureTask<Void>(() -> {
            DingTalkImProviderAdapter.observe(transport, client, secret, () -> verified.get() == null, data -> {
                Map<String, String> settings = matchProof(client, secret, proof, data);
                if (settings == null) {
                    return 200;
                }
                verified.compareAndSet(null, settings);
                // SaaSForge saves the enrollment only after the device poll returns. Until then the command can be redelivered.
                return 500;
            });
            return null;
        });
        Thread.startVirtualThread(task);
        try {
            task.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException ignored) {
            // A poll without a proof leaves the encrypted candidate intact for the next poll.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("IM_DINGTALK_ENROLLMENT_INTERRUPTED");
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(EXTERNAL_ERROR);
        } finally {
            task.cancel(true);
        }
        return verified.get();
    }

    private static Map<String, String> matchProof(String client, String secret, String proof, JsonNode data) {
        String corp = string(data, "chatbotCorpId");
        String robot = string(data, "robotCode");
        if (!"1".equals(string(data, "conversationType")) || !"text".equals(string(data, "msgtype"))
                || !opaque(corp, 256) || !opaque(robot, 256)) {
            return null;
        }
        var settings = Map.of("corp_id", corp, "robot_code", robot);
        var candidate = new Config(client, Mode.STREAM, settings, Map.of("app_secret", secret));
        var message = DingTalkImProviderAdapter.inbound(candidate, data);
        return message != null && MessageDigest.isEqual(proof.getBytes(StandardCharsets.UTF_8),
                message.text().getBytes(StandardCharsets.UTF_8)) ? settings : null;
    }

    private static String waitingState(String device, int interval, long pollAfter) {
        return JSON.writeValueAsString(Map.of("device", device, "interval", interval, "poll_after", pollAfter));
    }

    private static int positiveInt(JsonNode value, int max) {
        return value.isIntegralNumber() && value.canConvertToInt() && value.asInt() > 0 && value.asInt() <= max ? value.asInt() : 0;
    }

    private static JsonNode request(Transport transport, String action, Map<String, String> payload) {
        try {
            var result = transport.exchange("POST", URI.create(REGISTRATION + action), JSON_HEADERS,
                    JSON.writeValueAsBytes(payload), TIMEOUT);
            var body = parse(result.body());
            JsonNode code = body.path("errcode");
            if (result.status() == 200 && code.isIntegralNumber() && code.canConvertToInt() && code.asInt() == 0) {
                return body;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("IM_DINGTALK_ENROLLMENT_INTERRUPTED");
        } catch (IOException unavailable) {
            throw new IllegalStateException(EXTERNAL_ERROR);
        }
        throw new IllegalStateException(EXTERNAL_ERROR);
    }
}
