package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.MessageRequestSource;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.retention.core.RetentionClass;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationRetentionServiceTest {

    private static final Instant CREATED_AT = Instant.parse("2026-08-01T10:00:00Z");
    private static final Instant TERMINAL_AT = Instant.parse("2026-08-02T10:00:00Z");

    @Test
    void explicitlyRegulatesATerminalTransactionalRequestWithoutChangingItsOriginalFacts() {
        NotificationRepository repository = mock(NotificationRepository.class);
        MessageRequest original = transactionalRequest().complete(TERMINAL_AT);
        when(repository.findRequestByIdForRetention(7L, 92L)).thenReturn(Optional.of(original));
        Instant deadline = TERMINAL_AT.plusSeconds(1825L * 24 * 60 * 60);

        new NotificationRetentionService(repository).setRetentionUntil(7L, 92L, deadline);

        ArgumentCaptor<MessageRequest> saved = ArgumentCaptor.forClass(MessageRequest.class);
        verify(repository).saveRequest(saved.capture());
        MessageRequest result = saved.getValue();
        assertThat(original.retentionClass()).isEqualTo(RetentionClass.OPERATIONAL);
        assertThat(result.retentionClass()).isEqualTo(RetentionClass.REGULATED);
        assertThat(result.retentionUntil()).isEqualTo(deadline);
        assertThat(result.updatedAt()).isEqualTo(TERMINAL_AT);
        assertThat(result.createdAt()).isEqualTo(CREATED_AT);
        assertThat(result.createdByType()).isEqualTo(original.createdByType());
        assertThat(result.createdById()).isEqualTo(original.createdById());
        assertThat(result.executionReference()).isEqualTo(original.executionReference());
        assertThat(result.status()).isEqualTo(original.status());
        assertThat(result.sourceAppId()).isEqualTo(original.sourceAppId());
        assertThat(result.tenantId()).isEqualTo(original.tenantId());
        assertThat(result.versionNo()).isEqualTo(original.versionNo() + 1);
    }

    @Test
    void rejectsExplicitRegulationOfAnActiveTransactionalRequest() {
        NotificationRepository repository = mock(NotificationRepository.class);
        when(repository.findRequestByIdForRetention(7L, 92L)).thenReturn(Optional.of(transactionalRequest()));
        assertThatThrownBy(() -> new NotificationRetentionService(repository).setRetentionUntil(
                7L, 92L, TERMINAL_AT.plusSeconds(1825L * 24 * 60 * 60)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("terminal");
    }

    @Test
    void rejectsTransactionalRegulationBeforeTheExistingMinimumDeadline() {
        NotificationRepository repository = mock(NotificationRepository.class);
        when(repository.findRequestByIdForRetention(7L, 92L)).thenReturn(Optional.of(transactionalRequest().complete(TERMINAL_AT)));
        assertThatThrownBy(() -> new NotificationRetentionService(repository).setRetentionUntil(
                7L, 92L, TERMINAL_AT.plusSeconds(1825L * 24 * 60 * 60 - 1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("five years");
    }

    @ParameterizedTest
    @EnumSource(value = MessageType.class, names = {"OPERATIONS", "VERIFICATION"})
    void ordinaryNotificationsCannotBecomeRegulatedThroughDeadlineMaintenance(MessageType type) {
        NotificationRepository repository = mock(NotificationRepository.class);
        MessageRequest original = MessageRequest.create(93L, 7L, 1L, MessageRequestSource.SYSTEM,
                null, null, null, type, "notice", "NOTICE-1", "ordinary-test", "{}", null,
                null, "SYSTEM", null, "retention:test:93", CREATED_AT).complete(TERMINAL_AT);
        when(repository.findRequestByIdForRetention(7L, 93L)).thenReturn(Optional.of(original));
        assertThatThrownBy(() -> new NotificationRetentionService(repository).setRetentionUntil(
                7L, 93L, TERMINAL_AT.plusSeconds(1825L * 24 * 60 * 60)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("regulated");
    }

    @Test
    void setsARegulatedDeadlineAtLeastFiveYearsAfterTerminalTime() {
        NotificationRepository repository = mock(NotificationRepository.class);
        assertThat(regulatedRequest().retentionUntil()).isNull();
        when(repository.findRequestByIdForRetention(7L, 91L)).thenReturn(Optional.of(regulatedRequest()));
        NotificationRetentionService service = new NotificationRetentionService(repository);
        Instant deadline = TERMINAL_AT.plusSeconds(1825L * 24 * 60 * 60);

        service.setRetentionUntil(7L, 91L, deadline);

        ArgumentCaptor<MessageRequest> saved = ArgumentCaptor.forClass(MessageRequest.class);
        verify(repository).saveRequest(saved.capture());
        assertThat(saved.getValue().retentionUntil()).isEqualTo(deadline);
    }

    @Test
    void rejectsARegulatedDeadlineBeforeTheFiveYearMinimum() {
        NotificationRepository repository = mock(NotificationRepository.class);
        when(repository.findRequestByIdForRetention(7L, 91L)).thenReturn(Optional.of(regulatedRequest()));
        NotificationRetentionService service = new NotificationRetentionService(repository);

        assertThatThrownBy(() -> service.setRetentionUntil(
                7L,
                91L,
                TERMINAL_AT.plusSeconds(1825L * 24 * 60 * 60 - 1)
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("five years");
    }

    private static MessageRequest transactionalRequest() {
        return MessageRequest.create(92L, 7L, 2L, MessageRequestSource.MANUAL, null, null, null,
                MessageType.TRANSACTIONAL, "transaction", "TX-1", "transaction-retention-test", "{}", null,
                null, "SYS_USER", 1001L, null, CREATED_AT);
    }

    private static MessageRequest regulatedRequest() {
        return MessageRequest.create(91L, 7L, 1L, MessageRequestSource.SYSTEM, null, null, null, MessageType.COMPLIANCE, "compliance_case", "CASE-1", "retention-test", "{}", null, null, "SYSTEM", null, "retention:test:91", CREATED_AT).complete(TERMINAL_AT);
    }
}
