package io.saasforge.notification.application.http;

import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.http.NotificationHttpAttempt;
import io.saasforge.notification.domain.http.NotificationHttpPhase;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationHttpContractTest {
    private static final Instant NOW = Instant.parse("2026-11-07T01:02:03Z");

    @Test void envelopeHasStableFieldOrderNullTitleOriginalTimeAndStringId() {
        byte[] body = NotificationHttpEnvelope.encode(9007199254740993L, "notice", NOW, null, "hello\nworld", MessageContentFormat.PLAIN_TEXT);
        assertThat(new String(body, StandardCharsets.UTF_8)).isEqualTo("{\"schemaVersion\":\"1\",\"deliveryId\":\"9007199254740993\",\"templateCode\":\"notice\",\"occurredAt\":\"2026-11-07T01:02:03Z\",\"message\":{\"title\":null,\"content\":\"hello\\nworld\",\"format\":\"PLAIN_TEXT\"}}");
        assertThatThrownBy(() -> NotificationHttpEnvelope.encode(1L,"notice",NOW,null,"x".repeat(2*1024*1024), MessageContentFormat.PLAIN_TEXT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void dispatchFactMakesUncertainTerminationUnknownAndCannotBeReused() {
        var prepared = NotificationHttpAttempt.prepare(1L,2L,3L,4L,1,5L,1,"token",NOW.plusSeconds(30),NOW);
        assertThat(prepared.phase()).isEqualTo(NotificationHttpPhase.PREPARED);
        var dispatched = prepared.dispatched(NOW);
        assertThat(dispatched.terminated(NOW).phase()).isEqualTo(NotificationHttpPhase.UNKNOWN);
        assertThat(prepared.terminated(NOW).phase()).isEqualTo(NotificationHttpPhase.NOT_SENT);
        assertThatThrownBy(() -> dispatched.dispatched(NOW)).isInstanceOf(IllegalStateException.class);
    }

    @Test void returnedFactRecoversByPublicationWithoutReopeningDispatch() {
        var returned = NotificationHttpAttempt.prepare(1L,2L,3L,4L,1,5L,1,"token",NOW.plusSeconds(30),NOW)
                .dispatched(NOW).returned(503,NOW);
        assertThat(returned.terminated(NOW).phase()).isEqualTo(NotificationHttpPhase.RETURNED);
        assertThat(returned.published(NOW).phase()).isEqualTo(NotificationHttpPhase.PUBLISHED);
        assertThat(returned.statusCode()).isEqualTo(503);
        assertThatThrownBy(() -> returned.dispatched(NOW)).isInstanceOf(IllegalStateException.class);
    }

    @Test void rebindingTheSameGenerationCannotReplaceItsJobOrExtendDeadline() {
        var binding = new io.saasforge.notification.domain.http.NotificationHttpDelivery(1L,2L,3L,4L,5L,
                6L,0L,7L,0L,"/notify","https://example.com","/base","/base/notify","a".repeat(64),"b".repeat(64),
                "notification:5",false,1,null,NOW,NOW.plusSeconds(300),0L).bindJob(8L);
        assertThat(binding.bindJob(8L).generationDeadline()).isEqualTo(NOW.plusSeconds(300));
        assertThatThrownBy(() -> binding.bindJob(9L)).isInstanceOf(IllegalStateException.class);
    }

    @Test void expiredAttemptCannotCrossDispatchFence() {
        var expired = NotificationHttpAttempt.prepare(1L,2L,3L,4L,1,5L,1,"token",NOW,NOW);
        assertThatThrownBy(() -> expired.dispatched(NOW)).isInstanceOf(IllegalStateException.class);
    }
}
