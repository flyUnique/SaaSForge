package io.saasforge.app.im;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.im.adapter.json.JsonImContentCodec;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImMessage;
import io.saasforge.im.core.ImMessageRole;
import io.saasforge.im.core.ImParticipant;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImVisibility;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImContentCodec;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ImHistoryAvailabilityTest {
    @Test void authoritativeReferenceDenialIsSafeButTransientFailureAndMessageDenialStayFailures() {
        var scope=new ImScope(11L,22L); var actor=ImIdentityAdapterTest.context(11L,22L,33L,44L);
        var conversations=mock(ImConversationRepository.class); var messages=mock(ImMessageRepository.class);
        var attachments=mock(ImAttachmentPort.class,org.mockito.Mockito.CALLS_REAL_METHODS); var payloads=mock(ImContentCodec.class);
        var access=new ImAccess(conversations,null);
        var service=new ImMessageService(conversations,
                mock(io.saasforge.im.port.ImConfigurationRepository.class), messages,
                mock(io.saasforge.im.port.ImDispatchRepository.class), mock(io.saasforge.im.port.ImDeliveryRepository.class),
                mock(io.saasforge.im.port.ImIdentityPort.class), attachments, payloads, access,
                org.springframework.transaction.support.TransactionOperations.withoutTransaction(),
                () -> 99L, Clock.systemUTC(), mock(io.saasforge.im.port.ImWorkSchedulingPort.class));
        var content=new JsonImContentCodec(new tools.jackson.databind.json.JsonMapper()).encode(ImContent.text("private body"));
        var message=new ImMessage(55L,11L,22L,66L,1,ImMessageRole.USER,33L,33L,ImVisibility.RECIPIENT,false,null,null,null,content,Instant.now());
        when(messages.findMessage(scope,55L)).thenReturn(message);
        assertThatThrownBy(()->service.get(actor,55L)).isInstanceOf(ImException.class).hasMessage("IM_MEMBERSHIP_REQUIRED");
        verifyNoInteractions(payloads,attachments);
        when(conversations.participant(scope,66L,33L)).thenReturn(new ImParticipant(77L,11L,22L,66L,33L,false,true,0,33L,null,null,Instant.now(),null,null));
        when(payloads.decode(content)).thenReturn(ImContent.text("private body"));
        doThrow(new ImException("IM_FILE_ACCESS_DENIED")).when(attachments).authorize(any(),any(),any(),any());
        var unavailable=service.get(actor,55L);
        assertThat(unavailable.content()).isNull();
        assertThat(unavailable.contentStatus()).isEqualTo(ImMessageService.ContentStatus.UNAVAILABLE);
        assertThat(unavailable.sequenceNo()).isEqualTo(1);
        var outage=new DataAccessResourceFailureException("temporary outage");
        doThrow(outage).when(attachments).authorize(any(),any(),any(),any());
        assertThatThrownBy(()->service.get(actor,55L)).isSameAs(outage);
    }
}
