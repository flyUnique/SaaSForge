package io.saasforge.notification.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Instant;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

class NotificationSendJobHandlerContractTest {

    @ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = io.saasforge.notification.domain.MessageDeliveryStatus.class,
            names = {"PENDING", "SENDING"})
    void aLostDeliveryClaimCannotReportAnUnfinishedDeliveryAsSucceeded(
            io.saasforge.notification.domain.MessageDeliveryStatus status) {
        var service = mock(NotificationApplicationService.class);
        var delivery = mock(io.saasforge.notification.domain.MessageDelivery.class);
        when(delivery.status()).thenReturn(status);
        when(service.dispatchDeliveryForJob(any())).thenReturn(new NotificationApplicationService.DeliveryDispatchOutcome(delivery, false));
        AppContextResolver apps = appId -> new io.saasforge.security.AppContext(appId, "fixture", "Fixture", 0L);

        var result = new NotificationSendJobHandler(service, apps)
                .handle(job(Map.of("deliveryId", "2001"), "message_delivery", "2001"));

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isTrue();
    }

    @ParameterizedTest
    @MethodSource("invalidJobs")
    void refusesMalformedOrMismatchedDeliveryBeforeDispatch(AsyncJob job) {
        NotificationApplicationService service = mock(NotificationApplicationService.class);
        AppContextResolver apps = mock(AppContextResolver.class);

        var result = new NotificationSendJobHandler(service, apps).handle(job);

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isFalse();
        verifyNoInteractions(service, apps);
    }

    private static Stream<AsyncJob> invalidJobs() {
        return Stream.of(
                job(Map.of(), "message_delivery", "2001"),
                job(Map.of("deliveryId", 2001L), "message_delivery", "2001"),
                job(Map.of("deliveryId", 2001.9), "message_delivery", "2001"),
                job(Map.of("deliveryId", "02001"), "message_delivery", "2001"),
                job(Map.of("deliveryId", "0"), "message_delivery", "2001"),
                job(Map.of("deliveryId", "2001"), "message_delivery", "2002"),
                job(Map.of("deliveryId", "2001"), "arbitrary", "2001"));
    }

    private static AsyncJob job(Map<String, Object> payload, String bizType, String bizId) {
        return AsyncJob.create(1L, 2L, 9001L, NotificationSendJobHandler.JOB_TYPE, bizType, bizId, payload, 3, Instant.EPOCH);
    }
}
