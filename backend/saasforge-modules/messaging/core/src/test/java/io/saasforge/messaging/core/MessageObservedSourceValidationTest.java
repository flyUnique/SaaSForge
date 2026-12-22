package io.saasforge.messaging.core;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.port.MessageConsumeLogRepository;
import io.saasforge.messaging.port.MessageHandler;
import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MessageObservedSourceValidationTest {
    private final MessageConsumeLogRepository logs=mock(MessageConsumeLogRepository.class);
    private final MessagingTargetResolver targets=mock(MessagingTargetResolver.class);
    private final AtomicInteger effects=new AtomicInteger();
    private final MessageChannel channel=new MessageChannel("domain-event",MessageBrokerType.ROCKETMQ,MessagePublishMode.RELIABLE_OUTBOX,new MessageDestination(Map.of("topic","events","tag","ready")));
    private final MessageHandler handler=new MessageHandler() {
        @Override public String consumerCode() { return "worker"; }
        @Override public String channelCode() { return "domain-event"; }
        @Override public void handle(MessageEnvelope envelope) { effects.incrementAndGet(); }
    };
    private final MessageConsumerDispatcher dispatcher=new MessageConsumerDispatcher(logs,targets,() -> List.of(handler),Clock.systemUTC(),code -> true);
    @Test void aClaimedConnectionCannotOverrideTheActualReceivingHandle() {
        var frame=frame(11L);
        assertThatThrownBy(() -> dispatcher.dispatch(frame,source(999L,102L,11L,channel))).hasMessageContaining("actual Broker");
        verifyNoInteractions(logs,targets);assertThat(effects).hasValue(0);
    }
    @Test void anIndependentlyGroupedAppSkipsForeignAppFramesWithoutClaimOrBusinessSuccess() {
        dispatcher.dispatch(frame(22L),source(101L,102L,11L,channel));
        verifyNoInteractions(logs,targets);assertThat(effects).hasValue(0);
    }
    @Test void actualCredentialRevisionMayAdvanceWhileThePublishedTargetRemainsPinned() {
        var frame=frame(11L);var observed=source(101L,999L,11L,channel);
        when(targets.restore(any(),any(),any(),any())).thenReturn(new ResolvedMessageTarget(frame.target(),channel,MetadataOwner.app(11L),MessagingTestTargets.settings(MessageBrokerType.ROCKETMQ)));
        when(logs.tryStart(frame,observed)).thenReturn(MessageConsumeStartResult.started(0L));
        when(logs.markSucceeded(any(),any(),any(),any(),any(),any(),anyLong(),any())).thenReturn(true);
        dispatcher.dispatch(frame,observed);
        verify(logs).tryStart(frame,observed);assertThat(effects).hasValue(1);
    }
    @Test void anotherDestinationOnTheSameClusterCannotReuseThisSubscription() {
        var frame=frame(11L);
        var other=new MessageChannel("domain-event",MessageBrokerType.ROCKETMQ,MessagePublishMode.RELIABLE_OUTBOX,new MessageDestination(Map.of("topic","other","tag","ready")));
        when(targets.restore(any(),any(),any(),any())).thenReturn(new ResolvedMessageTarget(frame.target(),other,MetadataOwner.app(11L),MessagingTestTargets.settings(MessageBrokerType.ROCKETMQ)));
        assertThatThrownBy(() -> dispatcher.dispatch(frame,source(101L,102L,11L,channel))).hasMessageContaining("destination");
        verifyNoInteractions(logs);assertThat(effects).hasValue(0);
    }
    private MessageEnvelope frame(Long app) {
        return new MessageEnvelope(ExecutionScope.APP,"id","domain-event","key",MessageBrokerType.ROCKETMQ,1L,app,"trace",Map.of(),"{}",Instant.EPOCH,
                new MessageTargetReference(MetadataOwner.app(app),103L,101L,102L));
    }
    private MessageReceiveContext source(Long connection,Long revision,Long app,MessageChannel target) {
        return new MessageReceiveContext(connection,revision,501L,502L,MetadataOwner.app(app),"worker",target);
    }
}
