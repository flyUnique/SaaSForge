package io.saasforge.app.im.provider.device;

import io.saasforge.app.im.provider.ImProviderAdapter.Config;
import io.saasforge.app.im.provider.ImProviderAdapter.Mode;
import io.saasforge.app.im.provider.ImProviderAdapter.SendResult;
import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static io.saasforge.app.im.provider.device.DeviceImProtocol.JSON;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.JSON_HEADERS;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.opaque;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.parse;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.post;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.string;

public final class DingTalkCardProtocol {
    private static final String API = "https://api.dingtalk.com";
    private static final URI CREATE = URI.create(API + "/v1.0/card/instances/createAndDeliver");
    private static final URI STREAM = URI.create(API + "/v1.0/card/streaming");
    private static final String UNCONFIRMED = "IM_DINGTALK_CARD_RESPONSE_UNCONFIRMED";
    public static final String TEMPLATE_FIELD = "card_template_id";
    public static final int TEXT_BYTES = 4096;

    public enum Operation { CREATE, UPDATE, FINAL }

    public record Write(UUID trackId, UUID attemptId, Operation operation, String text, boolean failed) {
        @Override public String toString() { return "DingTalkCardWrite[operation=" + operation + "]"; }
    }

    private DingTalkCardProtocol() { }

    public static boolean validTemplate(String template) { return visibleAscii(template, 128); }

    public static SendResult send(Config config, JsonNode address, Write write, Transport transport) {
        String recipient = string(address, "recipient");
        String kind = string(address, "kind");
        String space = switch (kind) {
            case "PRIVATE" -> "IM_ROBOT";
            case "GROUP" -> "IM_GROUP";
            default -> "";
        };
        String template = config.setting(TEMPLATE_FIELD);
        if (config.mode() != Mode.STREAM || !identity(config.accountId()) || !identity(recipient)
                || !identity(config.setting("robot_code")) || !identity(config.setting("corp_id"))
                || !opaque(config.secret("app_secret"), 4096) || !validTemplate(template) || space.isEmpty()
                || write.trackId() == null || write.attemptId() == null || write.operation() == null
                || !DeviceImProtocol.message(write.text(), TEXT_BYTES)
                || !StandardCharsets.UTF_8.newEncoder().canEncode(write.text())) {
            return SendResult.rejected("IM_DINGTALK_CARD_REQUEST_INVALID");
        }

        String token;
        try {
            Transport.Response response = post(transport, API + "/v1.0/oauth2/accessToken", JSON_HEADERS,
                    Map.of("appKey", config.accountId(), "appSecret", config.secret("app_secret")));
            JsonNode payload = parse(response.body());
            token = string(payload, "accessToken");
            if (response.status() != 200 || !visibleAscii(token, 4096) || !payload.path("expireIn").isIntegralNumber()
                    || !payload.path("expireIn").canConvertToLong() || payload.path("expireIn").asLong() <= 0) {
                return SendResult.retryable("IM_DINGTALK_ACCESS_TOKEN_UNAVAILABLE");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.retryable("IM_DINGTALK_CARD_SEND_NOT_STARTED");
        } catch (IOException unavailable) {
            return SendResult.retryable("IM_DINGTALK_ACCESS_TOKEN_UNAVAILABLE");
        }

        boolean create = write.operation() == Operation.CREATE;
        boolean finalize = write.operation() == Operation.FINAL;
        Object payload = create ? create(config, write, recipient, space) : Map.of(
                "outTrackId", write.trackId().toString(), "guid", write.attemptId().toString(), "key", "content",
                "content", write.text(), "isFull", true, "isFinalize", finalize, "isError", finalize && write.failed());
        var headers = Map.of("Content-Type", DeviceImProtocol.JSON_TYPE, "Accept", DeviceImProtocol.JSON_TYPE,
                "x-acs-dingtalk-access-token", token);
        try {
            Transport.Response response = transport.send(create ? "POST" : "PUT", create ? CREATE : STREAM,
                    headers, JSON.writeValueAsBytes(payload));
            return classify(response, write, recipient, space);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.unknown(UNCONFIRMED);
        } catch (IOException unavailable) {
            return SendResult.unknown(UNCONFIRMED);
        }
    }

    private static JsonNode create(Config config, Write write, String recipient, String space) {
        var body = JSON.createObjectNode().put("cardTemplateId", config.setting(TEMPLATE_FIELD))
                .put("outTrackId", write.trackId().toString()).put("callbackType", "STREAM")
                .put("userIdType", 1).put("openSpaceId", "dtv1.card//" + space + "." + recipient);
        body.putObject("cardData").putObject("cardParamMap").put("content", write.text()).put("flowStatus", "1");
        String robot = config.setting("robot_code");
        if ("IM_GROUP".equals(space)) {
            body.putObject("imGroupOpenSpaceModel").put("supportForward", false);
            body.putObject("imGroupOpenDeliverModel").put("robotCode", robot);
        } else {
            body.putObject("imRobotOpenSpaceModel").put("supportForward", false);
            body.putObject("imRobotOpenDeliverModel").put("robotCode", robot).put("spaceType", space);
        }
        return body;
    }

    private static SendResult classify(Transport.Response response, Write write, String recipient, String space) {
        JsonNode body = parse(response.body());
        if ((response.status() == 401 || response.status() == 403) && visibleAscii(string(body, "code"), 128)) {
            return SendResult.rejected("IM_DINGTALK_CARD_PERMISSION_REJECTED");
        }
        if (response.status() != 200 || !positive(body.path("success"))) {
            return SendResult.unknown(UNCONFIRMED);
        }
        JsonNode result = body.path("result");
        if (write.operation() != Operation.CREATE) {
            return positive(result) ? SendResult.accepted(null) : SendResult.unknown(UNCONFIRMED);
        }
        JsonNode deliveries = result.path("deliverResults");
        if (!write.trackId().toString().equals(string(result, "outTrackId"))
                || !deliveries.isArray() || deliveries.size() != 1) {
            return SendResult.unknown(UNCONFIRMED);
        }
        JsonNode target = deliveries.path(0);
        JsonNode success = target.path("success");
        JsonNode carrier = target.path("carrierId");
        if (!recipient.equals(string(target, "spaceId")) || !space.equals(string(target, "spaceType"))
                || !success.isBoolean()) {
            return SendResult.unknown(UNCONFIRMED);
        }
        if (success.asBoolean() && visibleAscii(string(target, "carrierId"), 512)) {
            return SendResult.accepted(carrier.asString());
        }
        if (!success.asBoolean() && (carrier.isMissingNode() || carrier.isTextual() && carrier.asString().isEmpty())) {
            return SendResult.rejected("IM_DINGTALK_CARD_TARGET_NOT_DELIVERED");
        }
        return SendResult.unknown(UNCONFIRMED);
    }

    private static boolean positive(JsonNode value) { return value.isBoolean() && value.asBoolean(); }

    private static boolean visibleAscii(String value, int limit) {
        return value != null && !value.isEmpty() && value.length() <= limit
                && value.chars().allMatch(code -> code >= '!' && code <= '~');
    }

    private static boolean identity(String value) {
        return value != null && !value.isEmpty() && value.getBytes(StandardCharsets.UTF_8).length <= 512
                && StandardCharsets.UTF_8.newEncoder().canEncode(value)
                && value.codePoints().noneMatch(code -> Character.isISOControl(code)
                        || Character.isWhitespace(code) || Character.isSpaceChar(code));
    }
}
