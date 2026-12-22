package io.saasforge.im.autoconfigure;

import io.saasforge.im.application.ImAccess;
import io.saasforge.im.application.ImDispatchService;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.port.ImAgentPort;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImDeliveryRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImContentCodec;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class ImRequiredRuntimePortsTest {
    @Test
    void messageAcceptanceCannotSilentlyDiscardDurableWork() {
        assertThatThrownBy(() -> new ImMessageService(
                mock(ImConversationRepository.class), mock(ImConfigurationRepository.class),
                mock(ImMessageRepository.class), mock(ImDispatchRepository.class), mock(ImDeliveryRepository.class),
                mock(ImIdentityPort.class), mock(ImAttachmentPort.class), mock(ImContentCodec.class), mock(ImAccess.class),
                TransactionOperations.withoutTransaction(), () -> 1L, Clock.systemUTC(), null))
                .isInstanceOf(NullPointerException.class).hasMessage("work");
    }

    @Test
    void dispatchCompletionCannotSilentlyDiscardDeliveryWork() {
        assertThatThrownBy(() -> new ImDispatchService(
                mock(ImConversationRepository.class), mock(ImConfigurationRepository.class),
                mock(ImMessageRepository.class), mock(ImDispatchRepository.class), mock(ImDeliveryRepository.class),
                mock(ImIdentityPort.class), mock(ImAttachmentPort.class), mock(ImContentCodec.class), mock(ImAgentPort.class), mock(ImAccess.class),
                TransactionOperations.withoutTransaction(), () -> 1L, Clock.systemUTC(), null))
                .isInstanceOf(NullPointerException.class).hasMessage("work");
    }
}
