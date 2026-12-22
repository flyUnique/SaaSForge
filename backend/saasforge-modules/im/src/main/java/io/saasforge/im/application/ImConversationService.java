package io.saasforge.im.application;

import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImConversation;
import io.saasforge.im.core.ImParticipant;
import io.saasforge.im.core.ImMode;
import io.saasforge.im.core.ImMessage;
import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImDispatchState;
import io.saasforge.im.core.ImHistory;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImDeliveryRepository;
import io.saasforge.im.port.ImAuthorizationPort;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImVerifiedChannelProof;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

public final class ImConversationService {
    private final ImConversationRepository repository;
    private final ImConfigurationRepository configurations;
    private final ImDispatchRepository dispatches;
    private final ImMessageRepository messages;
    private final ImDeliveryRepository deliveries;
    private final ImAuthorizationPort authorization;
    private final ImIdentityPort identities;
    private final ImAccess access;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    public ImConversationService(ImConversationRepository repository, ImConfigurationRepository configurations,
            ImDispatchRepository dispatches, ImMessageRepository messages, ImDeliveryRepository deliveries,
            ImAuthorizationPort authorization, ImIdentityPort identities, ImAccess access, TransactionOperations transactions, Supplier<Long> ids, Clock clock) {
        this.repository = repository; this.configurations = configurations; this.dispatches = dispatches;
        this.messages = messages; this.deliveries = deliveries; this.authorization = authorization; this.identities = identities;
        this.access = access; this.transactions = transactions; this.ids = ids; this.clock = clock;
    }
    public ImConversation create(SecurityContext context, Long channelId, String externalKey) {
        return create(context, channelId, externalKey, null);
    }

    public ImConversation create(SecurityContext context, Long channelId, String externalKey, ImVerifiedChannelProof proof) {
        ImActor actor = ImActor.from(context); ImRules.text(externalKey, 256);
        return transactions.execute(tx -> {
            ImChannel channel = proof == null ? configurations.findChannel(actor.scope(), channelId)
                    : configurations.lockChannel(actor.scope(), channelId);
            ImRules.require(channel != null && channel.status() == ImChannelStatus.ACTIVE, "IM_CHANNEL_UNAVAILABLE");
            if (proof != null) proof.requireCurrent(context, channel);
            var now = clock.instant();
            ImConversation c = new ImConversation(ids.get(), actor.scope().tenantId(), actor.scope().sourceAppId(),
                    channelId, externalKey, ImMode.BOT, null, 0, null, actor.principalId(), "SYS_USER", actor.principalId(), now, now, 0);
            ImAccess.changed(repository.insertConversation(c));
            ImAccess.changed(repository.insertParticipant(new ImParticipant(ids.get(), c.tenantId(), c.sourceAppId(), c.id(),
                    actor.principalId(), false, true, 0, actor.principalId(), null, null, now, null, null)));
            history(actor, c.id(), "CREATED", c.id()); return c;
        });
    }
    public ImConversation get(SecurityContext context, Long id) {
        ImActor actor = ImActor.from(context); access.member(actor, id);
        ImConversation c = repository.findConversation(actor.scope(), id);
        ImRules.require(c != null, "IM_CONVERSATION_NOT_FOUND"); return c;
    }
    public List<ImConversation> list(SecurityContext context, Long afterId, int limit) {
        ImActor actor = ImActor.from(context); ImRules.require(afterId != null && afterId >= 0, "IM_INVALID_CURSOR");
        return repository.conversations(actor.scope(), actor.principalId(), afterId, ImRules.limit(limit));
    }
    /** Administrative membership authority does not imply authority to read any conversation. */
    public void setMember(SecurityContext context, Long conversationId, Long principalId, boolean active, boolean handler) {
        ImActor actor = ImActor.from(context); ImRules.id(principalId);
        authorization.requireMembershipManager(context, conversationId);
        transactions.executeWithoutResult(tx -> {
            access.lock(actor.scope(), conversationId);
            ImParticipant old = repository.participant(actor.scope(), conversationId, principalId);
            var now = clock.instant();
            if (old == null) {
                ImRules.require(active, "IM_PARTICIPANT_NOT_FOUND");
                ImAccess.changed(repository.insertParticipant(new ImParticipant(ids.get(), actor.scope().tenantId(),
                        actor.scope().sourceAppId(), conversationId, principalId, handler, true, 0,
                        actor.principalId(), null, null, now, null, null)));
            } else {
                ImAccess.changed(repository.updateParticipant(new ImParticipant(old.id(), old.tenantId(), old.sourceAppId(),
                        old.conversationId(), old.principalId(), handler, active, old.readSequence(),
                        active && !old.active() ? actor.principalId() : old.boundBy(), active ? null : actor.principalId(),
                        old.readBy(), active && !old.active() ? now : old.boundAt(), active ? null : now, old.readAt())));
            }
            history(actor, conversationId, active ? "MEMBER_BOUND" : "MEMBER_REMOVED", principalId);
        });
    }
    public List<ImParticipant> participants(SecurityContext context, Long conversationId, Long afterId, int limit) {
        ImActor actor = ImActor.from(context); access.member(actor, conversationId);
        ImRules.require(afterId != null && afterId >= 0, "IM_INVALID_CURSOR");
        return repository.participants(actor.scope(), conversationId, afterId, ImRules.limit(limit));
    }
    public ImConversation changeMode(SecurityContext context, Long conversationId, ImMode next, long expectedVersion) {
        ImActor actor = ImActor.from(context);
        return transactions.execute(tx -> {
            ImConversation c = access.lock(actor.scope(), conversationId); access.member(actor, conversationId);
            if (next == ImMode.HUMAN) { access.requireHandlerCapability(context, actor, conversationId); }
            else if (next == ImMode.BOT) { access.requireHandler(context, actor, conversationId); }
            ImRules.require(c.version() == expectedVersion, "IM_CONCURRENT_CHANGE"); c.mode().transition(next);
            ImConversation changed = changed(c, next, next == ImMode.HUMAN ? actor.principalId() : null,
                    c.sequenceNo(), c.activeDispatchId(), actor.principalId(), clock.instant());
            ImAccess.changed(repository.updateConversation(changed, c.version()));
            history(actor, conversationId, "MODE_" + next.name(), null); return changed;
        });
    }
    public ImConversation transferHuman(SecurityContext context, Long conversationId, Long handlerId, long expectedVersion) {
        ImActor actor = ImActor.from(context);
        return transactions.execute(tx -> {
            ImConversation c = access.lock(actor.scope(), conversationId); access.requireHandlerCapability(context, actor, conversationId);
            ImParticipant target = repository.participant(actor.scope(), conversationId, handlerId);
            ImRules.require(c.mode() == ImMode.HUMAN && c.version() == expectedVersion && target != null
                    && target.active() && target.handler(), "IM_HANDLER_TRANSFER_DENIED");
            ImConversation changed = changed(c, c.mode(), handlerId, c.sequenceNo(), c.activeDispatchId(), actor.principalId(), clock.instant());
            ImAccess.changed(repository.updateConversation(changed, c.version()));
            history(actor, conversationId, "HUMAN_TRANSFERRED", handlerId); return changed;
        });
    }
    public io.saasforge.im.core.ImReadState readState(SecurityContext context, Long conversationId) {
        ImActor actor = ImActor.from(context);
        return transactions.execute(tx -> {
            // Share the existing conversation lock with membership, assignment and read advancement.
            access.lock(actor.scope(), conversationId);
            ImParticipant member = access.member(actor, conversationId);
            return messages.readState(actor.scope(), conversationId, actor.principalId(),
                    access.handler(context, member), member.readSequence());
        });
    }
    public long markRead(SecurityContext context, Long conversationId, long sequence) {
        ImActor actor = ImActor.from(context);
        return transactions.execute(tx -> {
            access.lock(actor.scope(), conversationId); ImParticipant p = access.member(actor, conversationId);
            boolean handler = access.handler(context, p);
            long max = messages.maxVisibleSequence(actor.scope(), conversationId, actor.principalId(), handler);
            ImRules.require(sequence >= 0 && sequence <= max && (sequence == 0 || messages.visibleSequence(
                    actor.scope(), conversationId, actor.principalId(), handler, sequence)), "IM_INVALID_READ_CURSOR");
            long next = Math.max(sequence, p.readSequence());
            ImAccess.changed(repository.updateParticipant(new ImParticipant(p.id(), p.tenantId(), p.sourceAppId(), p.conversationId(),
                    p.principalId(), p.handler(), p.active(), next, p.boundBy(), p.unboundBy(), actor.principalId(),
                    p.boundAt(), p.unboundAt(), clock.instant()))); return next;
        });
    }
    public void cancelInput(SecurityContext context, Long conversationId, Long dispatchId) {
        ImActor actor = ImActor.from(context);
        ImExecutionIdentity cancellingIdentity = identities.capture(context); cancellingIdentity.matches(actor);
        transactions.executeWithoutResult(tx -> {
            access.lock(actor.scope(), conversationId); access.member(actor, conversationId);
            ImDispatch d = dispatches.findDispatch(actor.scope(), dispatchId);
            ImRules.require(d != null && d.conversationId().equals(conversationId), "IM_DISPATCH_NOT_FOUND");
            if (!d.requestedBy().equals(actor.principalId())) { access.requireHandler(context, actor, conversationId); }
            ImRules.require(d.state() == ImDispatchState.QUEUED || d.state() == ImDispatchState.CLAIMED
                    || d.state() == ImDispatchState.ACTIVE, "IM_DISPATCH_TERMINAL");
            ImDispatchState state = d.state() == ImDispatchState.QUEUED ? ImDispatchState.CANCELLED : d.state();
            ImAccess.changed(dispatches.updateDispatch(new ImDispatch(d.id(), d.tenantId(), d.sourceAppId(), d.conversationId(),
                    d.messageId(), d.requestedBy(), d.sessionId(), d.identityReference(), d.externalBindingId(), state, d.threadId(), d.runId(),
                    d.claimToken(), d.claimUntil(), clock.instant(), d.attempts(), true, actor.principalId(),
                    cancellingIdentity.sessionId(), cancellingIdentity.reference(), d.failureCode(), d.version() + 1, d.createdAt()), d.version()));
            history(actor, conversationId, "CANCEL_REQUESTED", dispatchId);
        });
    }
    public void publishHeld(SecurityContext context, Long conversationId, Long messageId) {
        ImActor actor = ImActor.from(context);
        transactions.executeWithoutResult(tx -> {
            access.lock(actor.scope(), conversationId); access.requireHandler(context, actor, conversationId);
            ImMessage message = messages.findMessage(actor.scope(), messageId);
            ImRules.require(message != null && message.conversationId().equals(conversationId), "IM_DRAFT_NOT_FOUND");
            if (message.draft()) { ImAccess.changed(messages.publish(actor.scope(), messageId)); }
            ImAccess.changed(deliveries.releaseHeld(actor.scope(), messageId, actor.principalId(), clock.instant()));
            history(actor, conversationId, "DRAFT_PUBLISHED", messageId);
        });
    }
    public List<ImHistory> history(SecurityContext context, Long conversationId, Long afterId, int limit) {
        ImActor actor = ImActor.from(context); access.requireHandler(context, actor, conversationId);
        ImRules.require(afterId != null && afterId >= 0, "IM_INVALID_CURSOR");
        return repository.history(actor.scope(), conversationId, afterId, ImRules.limit(limit));
    }
    private void history(ImActor actor, Long conversationId, String action, Long targetId) {
        ImAccess.changed(repository.insertHistory(new ImHistory(ids.get(), actor.scope().tenantId(), actor.scope().sourceAppId(),
                conversationId, action, actor.principalId(), targetId, clock.instant())));
    }
    static ImConversation changed(ImConversation c, ImMode mode, Long handler, long sequence, Long dispatch,
                                  Long actorId, Instant now) {
        return new ImConversation(c.id(), c.tenantId(), c.sourceAppId(), c.channelId(), c.externalKey(), mode, handler,
                sequence, dispatch, c.createdBy(), actorId == null ? "SYSTEM" : "SYS_USER", actorId,
                c.createdAt(), now, c.version() + 1);
    }
}
