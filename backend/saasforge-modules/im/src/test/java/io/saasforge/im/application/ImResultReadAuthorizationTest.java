package io.saasforge.im.application;

import io.saasforge.im.core.ImAgentState;
import io.saasforge.im.core.ImBindingStatus;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImConversation;
import io.saasforge.im.core.ImDelivery;
import io.saasforge.im.core.ImDeliveryState;
import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImDispatchState;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.core.ImMessage;
import io.saasforge.im.core.ImMessageRole;
import io.saasforge.im.core.ImMode;
import io.saasforge.im.core.ImParticipant;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImThreadBinding;
import io.saasforge.im.core.ImVisibility;
import io.saasforge.im.port.ImAgentPort;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.im.port.ImAuthorizationPort;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImContentCodec;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImDeliveryPort;
import io.saasforge.im.port.ImDeliveryRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImWorkSchedulingPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ImResultReadAuthorizationTest {
    private static final Instant NOW = Instant.parse("2026-10-22T08:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final ImScope SCOPE = new ImScope(11L, 22L);
    private static final Long PRINCIPAL = 33L;
    private static final Long SESSION = 44L;
    private static final Long CONVERSATION = 55L;
    private static final Long CHANNEL = 66L;
    private static final Long DISPATCH = 77L;
    private static final Long INPUT = 88L;
    private static final Long ANSWER = 99L;
    private static final Long THREAD = 111L;
    private static final Long RUN = 222L;
    private static final Long BINDING = 333L;
    private static final Long DELIVERY = 444L;
    private static final ImContent OUTPUT = ImContent.text("Completed answer");

    @Test
    void terminalTextWithRevokedReadPermissionIsHeldWithoutDiscardingTheSucceededRun() {
        var fixture = new Fixture(ImChannelType.NATIVE);
        when(fixture.authorization.currentForRead(fixture.context))
                .thenThrow(new ImException("IM_PERMISSION_DENIED"));
        when(fixture.agent.status(SCOPE, RUN)).thenReturn(
                new ImAgentPort.Run(THREAD, RUN, ImAgentState.SUCCEEDED, "result-222", OUTPUT));

        fixture.dispatchService().tick(SCOPE, DISPATCH);

        assertThat(fixture.dispatch.get().state()).isEqualTo(ImDispatchState.COMPLETE);
        assertThat(fixture.dispatch.get().runId()).isEqualTo(RUN);
        assertThat(fixture.dispatch.get().failureCode()).isNull();
        var answer = fixture.message.get();
        assertThat(answer.role()).isEqualTo(ImMessageRole.BOT);
        assertThat(answer.visibility()).isEqualTo(ImVisibility.RECIPIENT);
        assertThat(answer.recipientId()).isEqualTo(PRINCIPAL);
        assertThat(answer.draft()).isTrue();
        assertThat(answer.runId()).isEqualTo(RUN);
        assertThat(answer.resultKey()).isEqualTo("result-222");
        assertThat(answer.content()).isEqualTo("answer-json");
        assertThat(fixture.delivery.get().state()).isEqualTo(ImDeliveryState.HELD);
        assertThat(fixture.delivery.get().failureCode()).isEqualTo("IM_RESPONSE_HELD");
        verify(fixture.authorization).currentForRead(fixture.context);
        verify(fixture.agent, never()).submit(any());
        verify(fixture.agent, never()).cancel(any(), any(), any());
        verify(fixture.work).delivery(SCOPE, fixture.delivery.get().id());
    }

    @Test
    void pendingTextWithRevokedReadPermissionIsRejectedBeforeTransport() {
        var fixture = new Fixture(ImChannelType.SIGNED_HTTP);
        when(fixture.authorization.currentForRead(fixture.context))
                .thenThrow(new ImException("IM_PERMISSION_DENIED"));

        fixture.deliveryService().tick(SCOPE, DELIVERY);

        assertThat(fixture.delivery.get().state()).isEqualTo(ImDeliveryState.REJECTED);
        assertThat(fixture.delivery.get().failureCode()).isEqualTo("IM_DELIVERY_AUTHORIZATION_DENIED");
        assertThat(fixture.delivery.get().unresolvedAcceptance()).isFalse();
        assertThat(fixture.delivery.get().terminalAt()).isEqualTo(NOW);
        verify(fixture.authorization).currentForRead(fixture.context);
        verifyNoInteractions(fixture.transport);
    }

    @Test
    void terminalTextWithTemporarilyUnavailableReadAuthorityRemainsRetryable() {
        var fixture = new Fixture(ImChannelType.NATIVE);
        when(fixture.authorization.currentForRead(fixture.context))
                .thenThrow(new IllegalStateException("authority temporarily unavailable"));
        when(fixture.agent.status(SCOPE, RUN)).thenReturn(
                new ImAgentPort.Run(THREAD, RUN, ImAgentState.SUCCEEDED, "result-222", OUTPUT));

        fixture.dispatchService().tick(SCOPE, DISPATCH);

        assertThat(fixture.dispatch.get().state()).isEqualTo(ImDispatchState.ACTIVE);
        assertThat(fixture.dispatch.get().runId()).isEqualTo(RUN);
        assertThat(fixture.dispatch.get().failureCode()).isEqualTo("IM_AGENT_IO_UNKNOWN");
        assertThat(fixture.dispatch.get().nextAttemptAt()).isAfter(NOW);
        assertThat(fixture.dispatch.get().claimToken()).isNull();
        verify(fixture.messages, never()).insertMessage(any());
        verify(fixture.deliveries, never()).insertDelivery(any());
        verify(fixture.agent, never()).cancel(any(), any(), any());
        verifyNoInteractions(fixture.transport, fixture.work);
    }

    @Test
    void pendingTextWithTemporarilyUnavailableReadAuthorityRetriesWithoutTransport() {
        var fixture = new Fixture(ImChannelType.SIGNED_HTTP);
        when(fixture.authorization.currentForRead(fixture.context))
                .thenThrow(new IllegalStateException("authority temporarily unavailable"));

        fixture.deliveryService().tick(SCOPE, DELIVERY);

        assertThat(fixture.delivery.get().state()).isEqualTo(ImDeliveryState.RETRYABLE);
        assertThat(fixture.delivery.get().failureCode()).isEqualTo("IM_DELIVERY_PREFLIGHT_UNAVAILABLE");
        assertThat(fixture.delivery.get().nextAttemptAt()).isAfter(NOW);
        assertThat(fixture.delivery.get().unresolvedAcceptance()).isFalse();
        assertThat(fixture.delivery.get().terminalAt()).isNull();
        verify(fixture.authorization).currentForRead(fixture.context);
        verifyNoInteractions(fixture.transport);
    }

    @Test
    void terminalTextWithTemporarilyUnavailableIdentityRemainsRetryableWithoutPublishing() {
        var fixture = new Fixture(ImChannelType.NATIVE);
        when(fixture.identities.validate(any()))
                .thenThrow(new IllegalStateException("identity temporarily unavailable"));
        when(fixture.agent.status(SCOPE, RUN)).thenReturn(
                new ImAgentPort.Run(THREAD, RUN, ImAgentState.SUCCEEDED, "result-222", OUTPUT));

        fixture.dispatchService().tick(SCOPE, DISPATCH);

        assertThat(fixture.dispatch.get().state()).isEqualTo(ImDispatchState.ACTIVE);
        assertThat(fixture.dispatch.get().runId()).isEqualTo(RUN);
        assertThat(fixture.dispatch.get().failureCode()).isEqualTo("IM_AGENT_IO_UNKNOWN");
        assertThat(fixture.dispatch.get().nextAttemptAt()).isAfter(NOW);
        assertThat(fixture.dispatch.get().claimToken()).isNull();
        verify(fixture.messages, never()).insertMessage(any());
        verify(fixture.deliveries, never()).insertDelivery(any());
        verify(fixture.agent, never()).cancel(any(), any(), any());
        verifyNoInteractions(fixture.transport, fixture.work);
    }

    @Test
    void pendingTextWithTemporarilyUnavailableIdentityRetriesWithoutTransport() {
        var fixture = new Fixture(ImChannelType.SIGNED_HTTP);
        when(fixture.identities.validate(any()))
                .thenThrow(new IllegalStateException("identity temporarily unavailable"));

        fixture.deliveryService().tick(SCOPE, DELIVERY);

        assertThat(fixture.delivery.get().state()).isEqualTo(ImDeliveryState.RETRYABLE);
        assertThat(fixture.delivery.get().failureCode()).isEqualTo("IM_DELIVERY_PREFLIGHT_UNAVAILABLE");
        assertThat(fixture.delivery.get().nextAttemptAt()).isAfter(NOW);
        assertThat(fixture.delivery.get().unresolvedAcceptance()).isFalse();
        assertThat(fixture.delivery.get().terminalAt()).isNull();
        verifyNoInteractions(fixture.transport);
    }

    @Test
    void terminalTextRevokedWhileAcquiringTheFinalConversationLockIsHeld() {
        var fixture = new Fixture(ImChannelType.NATIVE);
        fixture.revokeReadAtFinalLock();
        when(fixture.agent.status(SCOPE, RUN)).thenReturn(
                new ImAgentPort.Run(THREAD, RUN, ImAgentState.SUCCEEDED, "result-222", OUTPUT));

        fixture.dispatchService().tick(SCOPE, DISPATCH);

        assertThat(fixture.dispatch.get().state()).isEqualTo(ImDispatchState.COMPLETE);
        assertThat(fixture.dispatch.get().runId()).isEqualTo(RUN);
        assertThat(fixture.message.get().draft()).isTrue();
        assertThat(fixture.message.get().visibility()).isEqualTo(ImVisibility.RECIPIENT);
        assertThat(fixture.message.get().recipientId()).isEqualTo(PRINCIPAL);
        assertThat(fixture.delivery.get().state()).isEqualTo(ImDeliveryState.HELD);
        assertThat(fixture.delivery.get().failureCode()).isEqualTo("IM_RESPONSE_HELD");
        verify(fixture.agent, never()).cancel(any(), any(), any());
    }

    @Test
    void pendingTextRevokedWhileAcquiringTheFinalConversationLockIsRejectedBeforeTransport() {
        var fixture = new Fixture(ImChannelType.SIGNED_HTTP);
        fixture.revokeReadAtFinalLock();
        when(fixture.transport.deliver(any())).thenReturn(
                new ImDeliveryPort.Result(ImDeliveryPort.Outcome.ACCEPTED, "receipt-444", null));

        fixture.deliveryService().tick(SCOPE, DELIVERY);

        assertThat(fixture.delivery.get().state()).isEqualTo(ImDeliveryState.REJECTED);
        assertThat(fixture.delivery.get().failureCode()).isEqualTo("IM_DELIVERY_AUTHORIZATION_DENIED");
        assertThat(fixture.delivery.get().unresolvedAcceptance()).isFalse();
        verifyNoInteractions(fixture.transport);
    }

    @Test
    void authorizedTextDeliveryUsesCurrentReadAuthorityAndReachesTransport() {
        var fixture = new Fixture(ImChannelType.SIGNED_HTTP);
        SecurityContext refreshed = context(11L, 22L, PRINCIPAL, SESSION, Set.of("im:conversation:read"));
        when(fixture.authorization.currentForRead(fixture.context)).thenReturn(refreshed);
        when(fixture.authorization.currentForRead(refreshed)).thenReturn(refreshed);
        when(fixture.transport.deliver(any())).thenReturn(
                new ImDeliveryPort.Result(ImDeliveryPort.Outcome.ACCEPTED, "receipt-444", null));

        fixture.deliveryService().tick(SCOPE, DELIVERY);

        assertThat(fixture.delivery.get().state()).isEqualTo(ImDeliveryState.ACCEPTED);
        assertThat(fixture.delivery.get().receipt()).isEqualTo("receipt-444");
        assertThat(fixture.delivery.get().failureCode()).isNull();
        verify(fixture.authorization).currentForRead(fixture.context);
        verify(fixture.authorization).currentForRead(refreshed);
        verify(fixture.attachments).authorize(refreshed, SCOPE, CONVERSATION, OUTPUT);
        var sent = org.mockito.ArgumentCaptor.forClass(ImDeliveryPort.Delivery.class);
        verify(fixture.transport).deliver(sent.capture());
        assertThat(sent.getValue().claim()).satisfies(claim -> {
            assertThat(claim.id()).isEqualTo(DELIVERY);
            assertThat(claim.attempt()).isEqualTo(1);
            assertThat(claim.token()).isNotBlank();
            assertThat(claim.until()).isAfter(NOW);
        });
        assertThat(sent.getValue().recipientId()).isEqualTo(PRINCIPAL);
        assertThat(sent.getValue().deliveryKey()).isEqualTo("delivery-444");
    }

    @Test
    void currentReadAuthorityCannotReplaceAppTenantPrincipalOrSession() {
        var fixture = new Fixture(ImChannelType.NATIVE);
        List<SecurityContext> replacements = List.of(
                context(11L, 23L, PRINCIPAL, SESSION, Set.of()),
                context(12L, 22L, PRINCIPAL, SESSION, Set.of()),
                context(11L, 22L, 34L, SESSION, Set.of()),
                context(11L, 22L, PRINCIPAL, 45L, Set.of()));
        for (SecurityContext replacement : replacements) {
            when(fixture.authorization.currentForRead(fixture.context)).thenReturn(replacement);
            assertThatThrownBy(() -> fixture.access.currentForRead(fixture.context))
                    .isInstanceOf(ImException.class)
                    .hasMessage("IM_IDENTITY_MISMATCH");
        }
    }

    private static SecurityContext context(Long tenant, Long app, Long principal, Long session,
            Set<String> permissions) {
        return new SecurityContext(new TenantContext(tenant, "tenant-" + tenant, "BUSINESS", "Tenant", 1L),
                new AppContext(app, "app-" + app, "App", 1L), Set.of(tenant),
                new SecurityActor(PrincipalType.SYS_USER, principal, "Requester", "INTERNAL"),
                Set.of(), permissions, List.of(), null, Set.of(), Set.of(), "im-read-test",
                AuthenticationMethod.BEARER, session);
    }

    private static final class Fixture {
        private final ImConversationRepository conversations = mock(ImConversationRepository.class);
        private final ImConfigurationRepository configurations = mock(ImConfigurationRepository.class);
        private final ImMessageRepository messages = mock(ImMessageRepository.class);
        private final ImDispatchRepository dispatches = mock(ImDispatchRepository.class);
        private final ImDeliveryRepository deliveries = mock(ImDeliveryRepository.class);
        private final ImIdentityPort identities = mock(ImIdentityPort.class);
        private final ImAttachmentPort attachments = mock(ImAttachmentPort.class);
        private final ImContentCodec payloads = mock(ImContentCodec.class);
        private final ImAgentPort agent = mock(ImAgentPort.class);
        private final ImAuthorizationPort authorization = mock(ImAuthorizationPort.class);
        private final ImDeliveryPort transport = mock(ImDeliveryPort.class);
        private final ImWorkSchedulingPort work = mock(ImWorkSchedulingPort.class);
        private final ImAccess access = new ImAccess(conversations, authorization);
        private final SecurityContext context = context(11L, 22L, PRINCIPAL, SESSION, Set.of("stale:grant"));
        private final AtomicLong ids = new AtomicLong(1000);
        private final AtomicReference<ImConversation> conversation;
        private final AtomicReference<ImDispatch> dispatch;
        private final AtomicReference<ImMessage> message;
        private final AtomicReference<ImDelivery> delivery;
        private final ImChannel channel;

        private Fixture(ImChannelType type) {
            Long binding = type == ImChannelType.NATIVE ? null : BINDING;
            channel = new ImChannel(CHANNEL, 11L, 22L, "channel-66", type, ImChannelStatus.ACTIVE,
                    555L, "published", "https://receiver.example/im", true,
                    PRINCIPAL, PRINCIPAL, NOW, NOW, 0L);
            conversation = new AtomicReference<>(new ImConversation(CONVERSATION, 11L, 22L, CHANNEL,
                    "external-conversation", ImMode.BOT, null, 1L, DISPATCH, PRINCIPAL,
                    "SYS_USER", PRINCIPAL, NOW, NOW, 0L));
            dispatch = new AtomicReference<>(new ImDispatch(DISPATCH, 11L, 22L, CONVERSATION, INPUT,
                    PRINCIPAL, SESSION, "identity-33", binding, ImDispatchState.ACTIVE, THREAD, RUN,
                    null, null, NOW, 0, false, null, null, null, null, 0L, NOW));
            message = new AtomicReference<>(new ImMessage(ANSWER, 11L, 22L, CONVERSATION, 2L,
                    ImMessageRole.BOT, null, PRINCIPAL, ImVisibility.RECIPIENT, false, INPUT, RUN,
                    "result-222", "answer-json", NOW));
            delivery = new AtomicReference<>(new ImDelivery(DELIVERY, 11L, 22L, CONVERSATION, ANSWER,
                    DISPATCH, CHANNEL, "delivery-444", ImDeliveryState.PENDING, 0, null, null, NOW,
                    null, null, null, null, 0L, NOW, false, null));
            when(conversations.lock(SCOPE, CONVERSATION)).thenAnswer(call -> conversation.get());
            when(conversations.updateConversation(any(), anyLong())).thenAnswer(call -> {
                ImConversation next = call.getArgument(0);
                if ((long) call.getArgument(1) != conversation.get().version()) return 0;
                conversation.set(next);
                return 1;
            });
            when(conversations.participant(SCOPE, CONVERSATION, PRINCIPAL)).thenReturn(
                    new ImParticipant(556L, 11L, 22L, CONVERSATION, PRINCIPAL, false, true,
                            0L, PRINCIPAL, null, null, NOW, null, null));
            when(configurations.findChannel(SCOPE, CHANNEL)).thenReturn(channel);
            when(configurations.findExternalBinding(SCOPE, BINDING)).thenReturn(
                    new ImExternalBinding(BINDING, 11L, 22L, CHANNEL, "external-user", PRINCIPAL,
                            ImBindingStatus.ACTIVE, "identity-33", SESSION, PRINCIPAL, NOW,
                            PRINCIPAL, NOW, null, null));
            when(dispatches.findDispatch(SCOPE, DISPATCH)).thenAnswer(call -> dispatch.get());
            when(dispatches.updateDispatch(any(), anyLong())).thenAnswer(call -> {
                ImDispatch next = call.getArgument(0);
                if ((long) call.getArgument(1) != dispatch.get().version()) return 0;
                dispatch.set(next);
                return 1;
            });
            when(dispatches.threadBinding(SCOPE, CONVERSATION, PRINCIPAL)).thenReturn(
                    new ImThreadBinding(557L, 11L, 22L, CONVERSATION, PRINCIPAL, THREAD, PRINCIPAL, NOW));
            when(messages.findMessage(eq(SCOPE), anyLong())).thenAnswer(call -> message.get());
            when(messages.insertMessage(any())).thenAnswer(call -> {
                message.set(call.getArgument(0));
                return 1;
            });
            when(deliveries.findDelivery(SCOPE, DELIVERY)).thenAnswer(call -> delivery.get());
            when(deliveries.insertDelivery(any())).thenAnswer(call -> {
                delivery.set(call.getArgument(0));
                return 1;
            });
            when(deliveries.updateDelivery(any(), anyLong())).thenAnswer(call -> {
                ImDelivery next = call.getArgument(0);
                if ((long) call.getArgument(1) != delivery.get().version()) return 0;
                delivery.set(next);
                return 1;
            });
            when(identities.validate(any())).thenReturn(context);
            when(authorization.currentForRead(context)).thenReturn(context);
            when(payloads.encode(OUTPUT)).thenReturn("answer-json");
            when(payloads.decode("answer-json")).thenReturn(OUTPUT);
        }

        private void revokeReadAtFinalLock() {
            var revoked = new AtomicBoolean();
            var locks = new AtomicLong();
            when(conversations.lock(SCOPE, CONVERSATION)).thenAnswer(call -> {
                if (locks.incrementAndGet() == 2) revoked.set(true);
                return conversation.get();
            });
            when(authorization.currentForRead(any())).thenAnswer(call -> {
                if (revoked.get()) throw new ImException("IM_PERMISSION_DENIED");
                return call.getArgument(0);
            });
        }

        private ImDispatchService dispatchService() {
            return new ImDispatchService(conversations, configurations, messages, dispatches, deliveries,
                    identities, attachments, payloads, agent, access, TransactionOperations.withoutTransaction(),
                    ids::incrementAndGet, CLOCK, work);
        }

        private ImDeliveryService deliveryService() {
            return new ImDeliveryService(conversations, configurations, messages, dispatches, deliveries,
                    identities, attachments, payloads, transport, access, null,
                    TransactionOperations.withoutTransaction(), CLOCK);
        }
    }
}
