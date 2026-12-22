package io.saasforge.app.im.provider.east;

import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import io.saasforge.app.im.provider.ImProviderEnrollment.Challenge;
import io.saasforge.app.im.provider.ImProviderEnrollment.Phase;
import io.saasforge.app.im.provider.ImProviderEnrollment.Status;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

import static io.saasforge.app.im.provider.east.EastImProtocol.JSON;
import static io.saasforge.app.im.provider.east.EastImProtocol.value;
import static io.saasforge.app.im.provider.east.WecomImProviderAdapter.APP_SECRET;

final class WecomDeviceEnrollment {
    private static final String ORIGIN = "https://work.weixin.qq.com";
    private static final String PREFIX = "/ai/qc/";
    private static final String UNAVAILABLE = "IM_WECOM_ENROLLMENT_UNAVAILABLE";
    private static final Duration TTL = Duration.ofMinutes(5);
    private final Clock clock;

    WecomDeviceEnrollment(Clock clock) {
        this.clock = clock;
    }

    Challenge start(Transport transport) {
        JsonNode data = call(transport, "generate?source=wecom-cli&plat=3", Duration.ofSeconds(8));
        String scanCode = value(data, "scode");
        String publicLink = value(data, "auth_url");
        if (!validMaterial(scanCode) || !validQr(publicLink)) {
            throw new IllegalStateException(UNAVAILABLE);
        }
        String state = JSON.writeValueAsString(Map.of("scan_code", scanCode));
        return new Challenge(publicLink, state, clock.instant().plus(TTL));
    }

    Status poll(String state, String pin, Transport transport) {
        if (pin != null && !pin.isEmpty()) {
            throw new IllegalArgumentException(UNAVAILABLE);
        }
        JsonNode stored;
        try {
            stored = JSON.readTree(state);
        } catch (JacksonException invalid) {
            throw new IllegalArgumentException(UNAVAILABLE);
        }
        if (stored.has("bot_id")) {
            return verify(value(stored, "bot_id"), value(stored, APP_SECRET), transport);
        }
        String scanCode = value(stored, "scan_code");
        if (!validMaterial(scanCode)) {
            throw new IllegalArgumentException(UNAVAILABLE);
        }
        JsonNode data = call(transport, "query_result?scode=" + EastImProtocol.query(scanCode), Duration.ofSeconds(10));
        return switch (value(data, "status")) {
            case "success" -> verify(value(data.path("bot_info"), "botid"),
                    value(data.path("bot_info"), "secret"), transport);
            case "expired", "expire", "denied", "canceled" -> progress(Phase.EXPIRED, state);
            case "" -> throw new IllegalStateException(UNAVAILABLE);
            default -> progress(Phase.WAIT_SCAN, state);
        };
    }

    private static Status verify(String bot, String secret, Transport transport) {
        if (!EastImProtocol.id(bot) || !validMaterial(secret)) {
            throw new IllegalStateException(UNAVAILABLE);
        }
        try {
            WecomBotSocket.verify(transport, bot, secret);
            return new Status(Phase.COMPLETE, "", bot, Map.of(), Map.of(APP_SECRET, secret));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(UNAVAILABLE);
        } catch (IOException | JacksonException unavailable) {
            String retry = JSON.writeValueAsString(Map.of("bot_id", bot, APP_SECRET, secret));
            return progress(Phase.WAIT_SCAN, retry);
        }
    }

    private static Status progress(Phase phase, String state) {
        return new Status(phase, state, null, Map.of(), Map.of());
    }

    private static boolean validMaterial(String value) {
        return value.length() <= 2048 && EastImProtocol.token(value);
    }

    private static boolean validQr(String raw) {
        if (raw.length() > 8192 || raw.isBlank()) {
            return false;
        }
        try {
            URI url = URI.create(raw);
            return "https".equals(url.getScheme()) && "work.weixin.qq.com".equals(url.getHost())
                    && url.getPort() == -1 && url.getUserInfo() == null && url.getRawFragment() == null
                    && url.normalize().equals(url) && url.getRawPath().equals(url.getPath())
                    && url.getRawPath().startsWith(PREFIX) && url.getRawPath().length() > PREFIX.length();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static JsonNode call(Transport transport, String path, Duration timeout) {
        try {
            var response = transport.exchange("GET", URI.create(ORIGIN + PREFIX + path), Map.of(), new byte[0], timeout);
            JsonNode data = JSON.readTree(response.body()).path("data");
            if (response.status() == 200 && data.isObject()) {
                return data;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(UNAVAILABLE);
        } catch (IOException | JacksonException unavailable) {
            throw new IllegalStateException(UNAVAILABLE);
        }
        throw new IllegalStateException(UNAVAILABLE);
    }
}
