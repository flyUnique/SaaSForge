package io.saasforge.app.im.provider.device;

import io.saasforge.app.im.provider.ImProviderAdapter.Config;
import io.saasforge.app.im.provider.ImProviderAdapter.Mode;
import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import io.saasforge.im.port.ImDeliveryPort.Outcome;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DingTalkCardProtocolTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final UUID TRACK = UUID.fromString("40000000-0000-4000-8000-000000000001");
    private static final UUID ATTEMPT = UUID.fromString("40000000-0000-4000-8000-000000000002");
    private static final Config CONFIG = new Config("app", Mode.STREAM,
            Map.of("robot_code", "robot", "corp_id", "corp", "card_template_id", "card.schema"),
            Map.of("app_secret", "fixture-secret"));

    @Test
    void createsCardInTheOriginalPrivateSpaceAndRequiresItsCarrier() {
        var transport = new Receiver(200, receipt("staff-1", "IM_ROBOT", true, "card-carrier"));
        var result = DingTalkCardProtocol.send(CONFIG, address("PRIVATE", "staff-1"),
                new DingTalkCardProtocol.Write(TRACK, ATTEMPT, DingTalkCardProtocol.Operation.CREATE, "处理中…", false),
                transport);
        assertThat(result.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(result.receipt()).isEqualTo("card-carrier");
        assertThat(transport.requests).containsExactly("/v1.0/oauth2/accessToken", "/v1.0/card/instances/createAndDeliver");
        assertThat(transport.writes).isEqualTo(1);
        assertThat(JSON.readTree(transport.cardBody)).isEqualTo(JSON.readTree("""
                {"cardTemplateId":"card.schema","outTrackId":"40000000-0000-4000-8000-000000000001",
                 "callbackType":"STREAM","cardData":{"cardParamMap":{"content":"处理中…","flowStatus":"1"}},
                 "userIdType":1,"openSpaceId":"dtv1.card//IM_ROBOT.staff-1",
                 "imRobotOpenSpaceModel":{"supportForward":false},
                 "imRobotOpenDeliverModel":{"robotCode":"robot","spaceType":"IM_ROBOT"}}
                """));
    }

    @Test
    void createsGroupCardUsingTheGroupDeliveryModel() {
        var transport = new Receiver(200, receipt("group-1", "IM_GROUP", true, "card-carrier"));
        assertThat(DingTalkCardProtocol.send(CONFIG, address("GROUP", "group-1"),
                new DingTalkCardProtocol.Write(TRACK, ATTEMPT, DingTalkCardProtocol.Operation.CREATE, "处理中…", false),
                transport).outcome()).isEqualTo(Outcome.ACCEPTED);
        var body = JSON.readTree(transport.cardBody);
        assertThat(body.path("openSpaceId").asString()).isEqualTo("dtv1.card//IM_GROUP.group-1");
        assertThat(body.path("imGroupOpenSpaceModel").path("supportForward").asBoolean(true)).isFalse();
        assertThat(body.path("imGroupOpenDeliverModel").path("robotCode").asString()).isEqualTo("robot");
        assertThat(body.has("imRobotOpenDeliverModel")).isFalse();
    }

    @Test
    void finalizesOriginalCardWithExactFullContentAndAttemptGuid() {
        var transport = new Receiver(200, "{\"success\":true,\"result\":true}");
        var result = DingTalkCardProtocol.send(CONFIG, address("PRIVATE", "staff-1"),
                new DingTalkCardProtocol.Write(TRACK, ATTEMPT, DingTalkCardProtocol.Operation.FINAL, "本轮已取消。", true),
                transport);
        assertThat(result.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(transport.method).isEqualTo("PUT");
        assertThat(transport.requests.getLast()).isEqualTo("/v1.0/card/streaming");
        assertThat(JSON.readTree(transport.cardBody)).isEqualTo(JSON.readTree("""
                {"outTrackId":"40000000-0000-4000-8000-000000000001","guid":"40000000-0000-4000-8000-000000000002",
                 "key":"content","content":"本轮已取消。","isFull":true,"isFinalize":true,"isError":true}
                """));
    }

    @Test
    void distinguishesDefiniteRejectionFromMalformedOrMismatchedResponses() {
        var create = new DingTalkCardProtocol.Write(TRACK, ATTEMPT, DingTalkCardProtocol.Operation.CREATE, "处理中…", false);
        var address = address("PRIVATE", "staff-1");
        for (String body : List.of(receipt("other", "IM_ROBOT", true, "carrier"),
                receipt("staff-1", "IM_GROUP", true, "carrier"),
                receipt("staff-1", "IM_ROBOT", true, ""), "{\"success\":true,\"success\":true}")) {
            assertThat(DingTalkCardProtocol.send(CONFIG, address, create, new Receiver(200, body)).outcome())
                    .isEqualTo(Outcome.UNKNOWN);
        }
        assertThat(DingTalkCardProtocol.send(CONFIG, address, create,
                new Receiver(200, receipt("staff-1", "IM_ROBOT", false, ""))).outcome()).isEqualTo(Outcome.REJECTED);
        assertThat(DingTalkCardProtocol.send(CONFIG, address, create,
                new Receiver(403, "{\"code\":\"Forbidden\"}")).outcome()).isEqualTo(Outcome.REJECTED);
        assertThat(DingTalkCardProtocol.send(CONFIG, address, create,
                new Receiver(403, "{}")).outcome()).isEqualTo(Outcome.UNKNOWN);
    }

    @Test
    void distinguishesTokenFailureBeforeTheWriteFromResponseLoss() {
        var create = new DingTalkCardProtocol.Write(TRACK, ATTEMPT, DingTalkCardProtocol.Operation.CREATE, "处理中…", false);
        var address = address("PRIVATE", "staff-1");
        Receiver tokenFailure = new Receiver(200, "{}") {
            @Override
            public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body) throws IOException {
                throw new IOException();
            }
        };
        Receiver responseFailure = new Receiver(200, "{}") {
            @Override
            public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body) throws IOException {
                if (uri.getPath().equals("/v1.0/card/instances/createAndDeliver")) { throw new IOException(); }
                return super.exchange(method, uri, headers, body);
            }
        };
        assertThat(DingTalkCardProtocol.send(CONFIG, address, create, tokenFailure).outcome()).isEqualTo(Outcome.RETRYABLE);
        assertThat(tokenFailure.writes).isZero();
        assertThat(DingTalkCardProtocol.send(CONFIG, address, create, responseFailure).outcome()).isEqualTo(Outcome.UNKNOWN);
        assertThat(responseFailure.writes).isEqualTo(1);
    }

    private static tools.jackson.databind.JsonNode address(String kind, String recipient) {
        return JSON.createObjectNode().put("kind", kind).put("recipient", recipient);
    }

    private static String receipt(String recipient, String type, boolean success, String carrier) {
        return """
                {"success":true,"result":{"outTrackId":"%s","deliverResults":[
                    {"success":%s,"spaceId":"%s","spaceType":"%s","carrierId":"%s"}]}}
                """.formatted(TRACK, success, recipient, type, carrier);
    }

    private static class Receiver implements Transport {
        private final int status;
        private final String receipt;
        private final List<String> requests = new ArrayList<>();
        private int writes;
        private String method;
        private byte[] cardBody;

        private Receiver(int status, String receipt) {
            this.status = status;
            this.receipt = receipt;
        }

        @Override
        public void beforeDelivery() { writes++; }

        @Override
        public Response exchange(String verb, URI uri, Map<String, String> headers, byte[] body) throws IOException {
            assertThat(uri.getHost()).isEqualTo("api.dingtalk.com");
            requests.add(uri.getPath());
            if (uri.getPath().equals("/v1.0/oauth2/accessToken")) {
                return new Response(200, "{\"accessToken\":\"fixture-token\",\"expireIn\":7200}"
                        .getBytes(StandardCharsets.UTF_8));
            }
            assertThat(headers.get("x-acs-dingtalk-access-token")).isEqualTo("fixture-token");
            method = verb;
            cardBody = body.clone();
            return new Response(status, receipt.getBytes(StandardCharsets.UTF_8));
        }
    }
}
