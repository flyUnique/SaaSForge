package io.saasforge.messaging.rocketmq;

import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.core.MessagePublishMode;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.common.message.Message;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class RocketMqBrokerMessageSenderTest {

    private final DefaultMQProducer producer = mock(DefaultMQProducer.class);
    private final RocketMqBrokerMessageSender sender = new RocketMqBrokerMessageSender(producer, 2500L);

    @BeforeEach
    void setUp() throws Exception {
        when(producer.send(any(Message.class), eq(2500L)))
                .thenReturn(new SendResult(SendStatus.SEND_OK, "broker-msg-1", "offset-msg-1", null, 0L));
    }

    @Test
    void sendsPlatformMessageWithScopeAndNoApp() throws Exception {
        MessageEnvelope envelope = new MessageEnvelope(io.saasforge.security.ExecutionScope.PLATFORM,
                "msg-1", "domain-event", "key", MessageBrokerType.ROCKETMQ, 1L, null, "trace-1", Map.of(), "{}", Instant.EPOCH, target(null));
        sender.send(envelope, channelWithRocketDestination("topic", "tag"));
        ArgumentCaptor<Message> captor = ArgumentCaptor.forClass(Message.class);
        verify(producer).send(captor.capture(), eq(2500L));
        assertThat(captor.getValue().getTopic()).isEqualTo("topic");
        assertThat(captor.getValue().getTags()).isEqualTo("tag");
        assertThat(captor.getValue().getKeys()).isEqualTo("key");
        assertThat(captor.getValue().getUserProperty("executionScope")).isEqualTo("PLATFORM");
        assertThat(captor.getValue().getUserProperty("tenantId")).isEqualTo("1");
        assertThat(captor.getValue().getUserProperty("sourceAppId")).isNull();
    }

    @Test
    void sendsEnvelopeToTopicWithTagKeysPropertiesAndDelay() throws Exception {
        sender.send(envelope(), new MessageChannel("domain-event", MessageBrokerType.ROCKETMQ,
                MessagePublishMode.DIRECT, new MessageDestination(Map.of(
                "topic", "saasforge-domain-event", "tag", "domain-event", "delay-level", "3"))));

        ArgumentCaptor<Message> captor = ArgumentCaptor.forClass(Message.class);
        verify(producer).send(captor.capture(), eq(2500L));
        Message message = captor.getValue();
        assertThat(message.getBody()).isEqualTo("{\"ok\":true}".getBytes(StandardCharsets.UTF_8));
        assertThat(message.getTopic()).isEqualTo("saasforge-domain-event");
        assertThat(message.getTags()).isEqualTo("domain-event");
        assertThat(message.getKeys()).isEqualTo("event-1:listener");
        assertThat(message.getDelayTimeLevel()).isEqualTo(3);
        assertThat(message.getUserProperty("messageId")).isEqualTo("msg-1");
        assertThat(message.getUserProperty("messageKey")).isEqualTo("event-1:listener");
        assertThat(message.getUserProperty("channelCode")).isEqualTo("domain-event");
        assertThat(message.getUserProperty("tenantId")).isEqualTo("101");
        assertThat(message.getUserProperty("sourceAppId")).isEqualTo("1");
        assertThat(message.getUserProperty("traceId")).isEqualTo("trace-1");
        assertThat(message.getUserProperty("createdAt")).isEqualTo("2026-07-23T10:15:30Z");
        assertThat(message.getUserProperty("eventType")).isEqualTo("order-paid");
    }

    @Test
    void rejectsCustomTransportHeadersBeforeBrokerSend() {
        assertThatThrownBy(() -> new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                "msg-1", "domain-event", "key", MessageBrokerType.ROCKETMQ,
                101L, 1L, "trace-1", Map.of("sourceAppId", "forged"), "{}", Instant.EPOCH, target(1L)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reserved message header");
    }

    @Test
    void identifiesRocketMqAsItsBrokerType() {
        assertThat(sender.brokerType()).isEqualTo(MessageBrokerType.ROCKETMQ);
    }

    @Test
    void throwsWhenRocketMqDoesNotReturnSendOk() throws Exception {
        when(producer.send(any(Message.class), eq(2500L)))
                .thenReturn(new SendResult(SendStatus.FLUSH_DISK_TIMEOUT, "broker-msg-1", "offset-msg-1", null, 0L));

        assertThatThrownBy(() -> sender.send(envelope(), channelWithRocketDestination("saasforge-domain-event", "domain-event")))
                .isInstanceOf(MessageException.class)
                .hasMessageContaining("FLUSH_DISK_TIMEOUT");
    }

    @Test
    void wrapsNativeTransportFailure() throws Exception {
        MQClientException failure = new MQClientException("broker unavailable", null);
        when(producer.send(any(Message.class), eq(2500L))).thenThrow(failure);

        assertThatThrownBy(() -> sender.send(envelope(), channelWithRocketDestination("topic", "tag")))
                .isInstanceOf(MessageException.class)
                .hasCause(failure);
    }

    @Test
    void rejectsInvalidDelayBeforeBrokerSend() {
        MessageChannel channel = new MessageChannel("domain-event", MessageBrokerType.ROCKETMQ,
                MessagePublishMode.DIRECT, new MessageDestination(Map.of(
                "topic", "topic", "tag", "tag", "delay-level", "-1")));

        assertThatThrownBy(() -> sender.send(envelope(), channel))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("delay-level");
        verifyNoMoreInteractions(producer);
    }

    private static io.saasforge.messaging.core.MessageTargetReference target(Long app) {
        return new io.saasforge.messaging.core.MessageTargetReference(app == null ? io.saasforge.metadata.MetadataOwner.global() : io.saasforge.metadata.MetadataOwner.app(app), 301L, 101L, 102L);
    }

    private static MessageEnvelope envelope() {
        return new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                "msg-1", "domain-event", "event-1:listener", MessageBrokerType.ROCKETMQ,
                101L, 1L, "trace-1", Map.of("eventType", "order-paid"),
                "{\"ok\":true}", Instant.parse("2026-07-23T10:15:30Z"), target(1L));
    }

    private static MessageChannel channelWithRocketDestination(String topic, String tag) {
        return new MessageChannel("domain-event", MessageBrokerType.ROCKETMQ, MessagePublishMode.DIRECT,
                new MessageDestination(Map.of("topic", topic, "tag", tag)));
    }
}
