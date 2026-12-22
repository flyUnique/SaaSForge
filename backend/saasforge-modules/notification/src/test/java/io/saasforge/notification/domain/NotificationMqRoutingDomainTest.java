package io.saasforge.notification.domain;

import io.saasforge.common.json.JsonContractSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationMqRoutingDomainTest {
    private static final ObjectMapper JSON = JsonContractSupport.strictMapper();
    private static final Instant NOW = Instant.parse("2026-11-07T04:00:00Z");

    @Test
    void ruleRoutingSurvivesDraftStatusAndPublicationWithoutCrossAppReuse() {
        var original = rule(11L);
        ObjectNode input = JSON.valueToTree(original);
        input.put("mqBindingCode", "notice-kafka-a-jobs");
        assertThatCode(() -> JSON.treeToValue(input, MessageEventRule.class)).doesNotThrowAnyException();
        var selected = JSON.treeToValue(input, MessageEventRule.class);
        assertThat(JSON.valueToTree(selected.asDraft()).path("mqBindingCode").asText()).isEqualTo("notice-kafka-a-jobs");
        var enabled = selected.disable(7L, NOW.plusSeconds(1)).enable(7L, NOW.plusSeconds(2));
        assertThat(JSON.valueToTree(enabled).path("mqBindingCode").asText()).isEqualTo("notice-kafka-a-jobs");
        input.put("mqBindingCode", "notice-rocket-a-jobs");
        var draft = JSON.treeToValue(input, MessageEventRule.class).asDraft();
        assertThat(JSON.valueToTree(selected.publishContent(draft, 7L, NOW.plusSeconds(3))).path("mqBindingCode").asText())
                .isEqualTo("notice-rocket-a-jobs");
        assertThatThrownBy(() -> selected.publishContent(rule(22L), 7L, NOW)).isInstanceOf(IllegalArgumentException.class);
        input.putNull("mqBindingCode");
        assertThat(JSON.valueToTree(selected.publishContent(JSON.treeToValue(input, MessageEventRule.class), 7L, NOW)).path("mqBindingCode").isNull()).isTrue();
    }

    @Test
    void requestRoutingSourceRemainsImmutableThroughCompletionAndRetention() {
        var request = MessageRequest.create(91L, 1L, 11L, MessageRequestSource.EVENT, "event-1", "fixture.ready", 42L,
                MessageType.TRANSACTIONAL, "fixture", "1", "event-1-rule-42", "{}", null, "trace-1", "SYSTEM", null,
                "event:event-1", NOW);
        ObjectNode input = JSON.valueToTree(request);
        input.put("ruleRevisionId", 401L);
        input.put("mqBindingCode", "notice-rocket-a-jobs");
        assertThatCode(() -> JSON.treeToValue(input, MessageRequest.class)).doesNotThrowAnyException();
        var selected = JSON.treeToValue(input, MessageRequest.class);
        for (var result : java.util.List.of(selected.complete(NOW.plusSeconds(1)), selected.partialFailed(NOW.plusSeconds(2)),
                selected.withRetentionUntil(NOW.plusSeconds(3600)), selected.withVariableSnapshot("{\"name\":\"fixture\"}"))) {
            var json = JSON.valueToTree(result);
            assertThat(json.path("ruleRevisionId").asText()).isEqualTo("401");
            assertThat(json.path("mqBindingCode").asText()).isEqualTo("notice-rocket-a-jobs");
            assertThat(result.createdById()).isNull();
            assertThat(result.executionReference()).isEqualTo("event:event-1");
        }
        input.putNull("ruleRevisionId");
        assertThatThrownBy(() -> JSON.treeToValue(input, MessageRequest.class)).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    private static MessageEventRule rule(Long appId) {
        return MessageEventRule.enabled(42L, appId, 1L, "fixture-rule", "Fixture rule", MessageTriggerKey.event("fixture.ready", 1),
                10, "{}", "[]", "[]", "[]", "{}", "{}", "fixture", null, 7L, NOW);
    }
}
