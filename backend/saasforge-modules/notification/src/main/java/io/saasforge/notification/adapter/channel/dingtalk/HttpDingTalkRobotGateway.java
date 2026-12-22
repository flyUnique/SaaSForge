package io.saasforge.notification.adapter.channel.dingtalk;

import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.notification.port.dingtalk.DingTalkRobotResponse;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class HttpDingTalkRobotGateway implements DingTalkRobotGateway {
    @FunctionalInterface
    public interface ApprovedAddressResolver {
        List<InetAddress> resolve(String host, Duration timeout) throws Exception;
    }

    private static final ObjectMapper JSON = tools.jackson.databind.json.JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private final DingTalkRobotProperties properties;
    private final Clock clock;
    private final ApprovedAddressResolver addresses;
    private final BoundedPinnedHttpTransport transport;

    public HttpDingTalkRobotGateway(DingTalkRobotProperties properties, Clock clock) {
        this(properties, clock, DingTalkRobotTarget::publicAddresses, new BoundedPinnedHttpTransport());
    }

    public HttpDingTalkRobotGateway(DingTalkRobotProperties properties, Clock clock, ApprovedAddressResolver addresses,
            BoundedPinnedHttpTransport transport) {
        this.properties = Objects.requireNonNull(properties);
        this.clock = Objects.requireNonNull(clock);
        this.addresses = Objects.requireNonNull(addresses);
        this.transport = Objects.requireNonNull(transport);
    }

    @Override
    public DingTalkRobotResponse send(URI publicEndpoint, DingTalkRobotRequest request,
            String accessToken, byte[] signingKey, Instant deadline, Runnable beforeSend) {
        if (!DingTalkRobotTarget.publicEndpoint(publicEndpoint.toString()).equals(publicEndpoint)
                || accessToken == null || accessToken.isBlank() || accessToken.length() > 1024) {
            return DingTalkRobotResponse.rejected("DINGTALK_ROBOT_TARGET_INVALID");
        }
        BoundedPinnedHttpTransport.Request approved;
        try {
            Instant started = clock.instant();
            Instant requestDeadline = started.plus(properties.getRequestTimeout());
            if (deadline.isBefore(requestDeadline)) requestDeadline = deadline;
            if (!started.isBefore(requestDeadline)) return DingTalkRobotResponse.unavailable();
            var resolved = addresses.resolve(publicEndpoint.getHost(), Duration.between(started, requestDeadline));
            approved = new BoundedPinnedHttpTransport.Request(publicEndpoint, resolved, Map.of("Content-Type", "application/json"),
                    toJson(request).getBytes(StandardCharsets.UTF_8), Duration.between(clock.instant(), requestDeadline), 64 * 1024);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return DingTalkRobotResponse.unavailable();
        } catch (Exception unavailable) {
            return DingTalkRobotResponse.unavailable();
        }
        try {
            var receipt = transport.postWithAdmittedQuery(approved, beforeSend, () -> wireQuery(accessToken, signingKey));
            if (receipt.status() < 200 || receipt.status() >= 300) return DingTalkRobotResponse.unknown();
            var root = JSON.readTree(receipt.body());
            Integer code = providerCode(root == null ? null : root.get("errcode"));
            if (code == null) {
                return DingTalkRobotResponse.unknown();
            }
            return DingTalkRobotResponse.receipt(code);
        } catch (BoundedPinnedHttpTransport.Failure failure) {
            return switch (failure.getMessage()) {
                case "HTTP_CONNECTION_NOT_ESTABLISHED", "HTTP_REQUEST_NOT_SENT" -> DingTalkRobotResponse.unavailable();
                default -> DingTalkRobotResponse.unknown();
            };
        } catch (JacksonException | NumberFormatException invalidReceipt) {
            return DingTalkRobotResponse.unknown();
        }
    }

    private static Integer providerCode(tools.jackson.databind.JsonNode code) {
        if (code == null) return null;
        if (code.isIntegralNumber() && code.canConvertToInt()) return code.intValue();
        if (code.isTextual() && code.asString().matches("-?[0-9]{1,10}")) return Integer.valueOf(code.asString());
        return null;
    }

    private Map<String, String> wireQuery(String token, byte[] signingKey) {
        var result = new LinkedHashMap<String, String>();
        result.put("access_token", token);
        if (signingKey != null) {
            String timestamp = Long.toString(clock.millis());
            try {
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(signingKey, "HmacSHA256"));
                mac.update((timestamp + "\n").getBytes(StandardCharsets.UTF_8));
                result.put("timestamp", timestamp);
                result.put("sign", Base64.getEncoder().encodeToString(mac.doFinal(signingKey)));
            } catch (GeneralSecurityException failure) {
                throw new IllegalStateException("DINGTALK_SIGN_FAILED");
            }
        }
        return result;
    }

    static String toJson(DingTalkRobotRequest request) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("msgtype", request.msgtype());
            if (request.markdown() != null) {
                Map<String, Object> markdown = new LinkedHashMap<>();
                markdown.put("title", request.markdown().title());
                markdown.put("text", request.markdown().text());
                payload.put("markdown", markdown);
            }
            if (request.text() != null) {
                Map<String, Object> text = new LinkedHashMap<>();
                text.put("content", request.text().content());
                payload.put("text", text);
            }
            Map<String, Object> at = new LinkedHashMap<>();
            at.put("isAtAll", request.at().isAtAll());
            payload.put("at", at);
            return JSON.writeValueAsString(payload);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("failed to serialize DingTalk robot request", exception);
        }
    }

}
