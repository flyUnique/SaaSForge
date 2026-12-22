package io.saasforge.notification.adapter.retention;

import io.saasforge.notification.adapter.persistence.mybatis.InboxMessageMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageDeliveryMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionClass;
import io.saasforge.retention.core.RetentionCleanupContext;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NotificationDeleteRetentionContributorTest {

    private static final Instant NOW = Instant.parse("2026-08-09T10:00:00Z");
    private static final Instant CUTOFF = NOW.minusSeconds(180L * 24 * 60 * 60);

    @Test
    void deletesARequestFamilyChildFirst() {
        MessageRequestMapper requestMapper = mock(MessageRequestMapper.class);
        MessageDeliveryMapper deliveryMapper = mock(MessageDeliveryMapper.class);
        InboxMessageMapper inboxMapper = mock(InboxMessageMapper.class);
        when(requestMapper.lockDueRequests(7L, 1L, RetentionClass.OPERATIONAL.name(), CUTOFF, false, List.of(91L))).thenReturn(List.of(91L));
        when(requestMapper.deleteTerminalByIds(7L, 1L, CUTOFF, List.of(91L))).thenReturn(1);
        NotificationDeleteRetentionContributor contributor = NotificationDeleteRetentionContributor.operational(
                requestMapper,
                deliveryMapper,
                inboxMapper
        );

        assertThat(contributor.apply(context(CUTOFF), RetentionAction.DELETE, List.of(91L)).deletedCount())
                .isEqualTo(1);

        InOrder inOrder = inOrder(inboxMapper, deliveryMapper, requestMapper);
        inOrder.verify(inboxMapper).deleteByRequestIds(7L, 1L, List.of(91L));
        inOrder.verify(deliveryMapper).deleteTerminalByRequestIds(7L, 1L, CUTOFF, List.of(91L));
        inOrder.verify(requestMapper).deleteTerminalByIds(7L, 1L, CUTOFF, List.of(91L));
    }

    @Test
    void skipsTheRequestFamilyWhenExecutionTimeRecheckFails() {
        MessageRequestMapper requestMapper = mock(MessageRequestMapper.class);
        MessageDeliveryMapper deliveryMapper = mock(MessageDeliveryMapper.class);
        InboxMessageMapper inboxMapper = mock(InboxMessageMapper.class);
        when(requestMapper.lockDueRequests(7L, 1L, RetentionClass.OPERATIONAL.name(), CUTOFF, false, List.of(91L))).thenReturn(List.of());
        NotificationDeleteRetentionContributor contributor = NotificationDeleteRetentionContributor.operational(
                requestMapper,
                deliveryMapper,
                inboxMapper
        );

        assertThat(contributor.apply(context(CUTOFF), RetentionAction.DELETE, List.of(91L)).deletedCount())
                .isZero();

        verifyNoInteractions(deliveryMapper, inboxMapper);
    }

    @Test
    void regulatedRequestWithoutDeadlineIsNotSelected() {
        MessageRequestMapper requestMapper = mock(MessageRequestMapper.class);
        MessageDeliveryMapper deliveryMapper = mock(MessageDeliveryMapper.class);
        InboxMessageMapper inboxMapper = mock(InboxMessageMapper.class);
        when(requestMapper.findDueRegulated(7L, 1L, NOW, null, null, 500)).thenReturn(List.of());
        NotificationDeleteRetentionContributor contributor = NotificationDeleteRetentionContributor.regulated(
                requestMapper,
                deliveryMapper,
                inboxMapper
        );

        assertThat(contributor.findCandidates(context(NOW), null, 500).candidates()).isEmpty();

        verify(requestMapper).findDueRegulated(7L, 1L, NOW, null, null, 500);
    }

    private static RetentionCleanupContext context(Instant cutoff) {
        return new RetentionCleanupContext(7L, 1L, 99L, NOW, cutoff, false, io.saasforge.retention.core.RetentionResourceScope.APP);
    }
}
