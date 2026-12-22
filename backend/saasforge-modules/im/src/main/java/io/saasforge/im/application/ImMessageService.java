package io.saasforge.im.application;

import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImDelivery;
import io.saasforge.im.core.ImDeliveryState;
import io.saasforge.im.core.ImHistory;
import io.saasforge.im.port.ImDeliveryRepository;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImConversation;
import io.saasforge.im.core.ImParticipant;
import io.saasforge.im.core.ImMode;
import io.saasforge.im.core.ImMessage;
import io.saasforge.im.core.ImMessageRole;
import io.saasforge.im.core.ImVisibility;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImInbox;
import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImDispatchState;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImVerifiedChannelProof;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.im.port.ImContentCodec;
import io.saasforge.im.port.ImWorkSchedulingPort;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class ImMessageService {
    private final ImConversationRepository conversations;
    private final ImConfigurationRepository configurations;
    private final ImMessageRepository messages;
    private final ImDispatchRepository dispatches;
    private final ImDeliveryRepository deliveries;
    private final ImIdentityPort identities;
    private final ImAttachmentPort attachments;
    private final ImContentCodec payloads;
    private final ImAccess access;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final ImWorkSchedulingPort work;
    public ImMessageService(ImConversationRepository conversations, ImConfigurationRepository configurations,
            ImMessageRepository messages, ImDispatchRepository dispatches, ImDeliveryRepository deliveries, ImIdentityPort identities,
            ImAttachmentPort attachments, ImContentCodec payloads, ImAccess access,
            TransactionOperations transactions, Supplier<Long> ids, Clock clock, ImWorkSchedulingPort work) {
        this.conversations = Objects.requireNonNull(conversations, "conversations");
        this.configurations = Objects.requireNonNull(configurations, "configurations");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.dispatches = Objects.requireNonNull(dispatches, "dispatches");
        this.deliveries = Objects.requireNonNull(deliveries, "deliveries");
        this.identities = Objects.requireNonNull(identities, "identities");
        this.attachments = Objects.requireNonNull(attachments, "attachments");
        this.payloads = Objects.requireNonNull(payloads, "payloads");
        this.access = Objects.requireNonNull(access, "access");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.work = Objects.requireNonNull(work, "work");
    }
    public record Receive(Long conversationId, String externalMessageKey, ImContent content,
                          ImVisibility visibility, Long replyToId, Long externalBindingId) {
        public Receive(Long conversationId, String externalMessageKey, ImContent content, ImVisibility visibility, Long replyToId) {
            this(conversationId, externalMessageKey, content, visibility, replyToId, null);
        }
    }
    public record Acceptance(Long messageId, Long dispatchId, long sequenceNo, ImDispatchState state,
                             ImMode mode, boolean automaticExecutionPaused, boolean replayed) { }
    public enum ContentStatus { AVAILABLE, UNAVAILABLE }
    public record View(Long id, Long conversationId, long sequenceNo, ImMessageRole role, Long senderId,
                       Long recipientId, ImVisibility visibility, boolean draft, Long replyToId,
                       Long runId, ImContent content, java.time.Instant createdAt, ContentStatus contentStatus) { }
    private record Fingerprint(ImScope scope, Long channelId, Long conversationId, Long senderId,
                               ImVisibility visibility, Long replyToId, Long externalBindingId, ImContent content) { }
    private record ChannelCommandFingerprint(String type, ImScope scope, Long channelId, Long conversationId,
                                             Long requesterId, Long bindingId, String input) { }

    public record ChannelCommandResult(String code, String text) {
        public ChannelCommandResult {
            ImRules.text(code, 128);
            ImRules.text(text, 32000);
        }
    }
    public Acceptance receive(SecurityContext context, Receive command) {
        return receive(context, command, null);
    }

    public Acceptance receive(SecurityContext context, Receive command, ImVerifiedChannelProof proof) {
        return receive(context, command, proof, accepted -> { });
    }

    /** Store transport facts in the same transaction as a newly accepted input. */
    public Acceptance receive(SecurityContext context, Receive command, ImVerifiedChannelProof proof,
            Consumer<Acceptance> onAccepted) {
        ImActor actor = ImActor.from(context); ImRules.id(command.conversationId());
        ImRules.text(command.externalMessageKey(), 256); java.util.Objects.requireNonNull(command.content());
        java.util.Objects.requireNonNull(command.visibility());
        access.member(actor, command.conversationId());
        ImExecutionIdentity identity = identities.capture(context); identity.matches(actor);
        attachments.authorize(context, actor.scope(), command.conversationId(), command.content());
        return transactions.execute(tx -> {
            ImConversation conversation = access.lock(actor.scope(), command.conversationId());
            SecurityContext current = access.currentForSend(context);
            identity.matches(ImActor.from(current));
            ImParticipant member = access.member(actor, conversation.id());
            ImChannel channel = proof == null ? configurations.findChannel(actor.scope(), conversation.channelId())
                    : configurations.lockChannel(actor.scope(), conversation.channelId());
            ImRules.require(channel != null && channel.status() == ImChannelStatus.ACTIVE, "IM_CHANNEL_UNAVAILABLE");
            if (proof != null) proof.requireCurrent(current, channel);
            ImRules.require(ImBindingAccess.allowed(configurations, actor.scope(), channel, command.externalBindingId(),
                    actor.principalId(), identity.sessionId()), "IM_EXTERNAL_BINDING_DENIED");
            String fingerprint = payloads.fingerprint(new Fingerprint(actor.scope(), channel.id(), conversation.id(),
                    actor.principalId(), command.visibility(), command.replyToId(), command.externalBindingId(), command.content()));
            ImInbox existing = messages.inbox(actor.scope(), channel.id(), command.externalMessageKey());
            if (existing != null) {
                ImRules.require(existing.fingerprint().equals(fingerprint), "IM_MESSAGE_KEY_CONFLICT");
                ImMessage message = messages.findMessage(actor.scope(), existing.messageId());
                ImDispatch dispatch = dispatches.findDispatch(actor.scope(), existing.dispatchId());
                return acceptance(message, dispatch, conversation.mode(), true);
            }
            if (command.replyToId() != null) {
                ImMessage reply = messages.findMessage(actor.scope(), command.replyToId());
                ImRules.require(reply != null && reply.conversationId().equals(conversation.id())
                        && access.visible(reply, actor.principalId(), access.handler(current, member)), "IM_REPLY_NOT_VISIBLE");
            }
            Long messageId = ids.get(); Long dispatchId = ids.get(); var now = clock.instant();
            ImMessage message = new ImMessage(messageId, actor.scope().tenantId(), actor.scope().sourceAppId(),
                    conversation.id(), conversation.sequenceNo() + 1, ImMessageRole.USER, actor.principalId(),
                    command.visibility() == ImVisibility.RECIPIENT ? actor.principalId() : null,
                    command.visibility(), false, command.replyToId(), null, null,
                    payloads.encode(command.content()), now);
            ImDispatch dispatch = new ImDispatch(dispatchId, actor.scope().tenantId(), actor.scope().sourceAppId(),
                    conversation.id(), messageId, actor.principalId(), identity.sessionId(), identity.reference(), command.externalBindingId(),
                    ImDispatchState.QUEUED, null, null, null, null, now, 0, false, null, null, null, null, 0, now);
            ImAccess.changed(messages.insertMessage(message));
            attachments.recordReferences(current, actor.scope(), message.conversationId(), message.id(), command.content()); ImAccess.changed(dispatches.insertDispatch(dispatch));
            work.dispatch(actor.scope(), dispatch.id());
            ImAccess.changed(messages.insertInbox(new ImInbox(ids.get(), actor.scope().tenantId(), actor.scope().sourceAppId(),
                    channel.id(), command.externalMessageKey(), fingerprint, messageId, dispatchId, actor.principalId(), now)));
            ImAccess.changed(conversations.updateConversation(ImConversationService.changed(conversation, conversation.mode(),
                    conversation.handlerId(), message.sequenceNo(), conversation.activeDispatchId(), actor.principalId(), now),
                    conversation.version()));
            var accepted = acceptance(message, dispatch, conversation.mode(), false);
            onAccepted.accept(accepted);
            return accepted;
        });
    }

    /** Store a trusted channel command receipt and schedule its delivery without creating Agent work. */
    public Acceptance receiveChannelCommand(SecurityContext context, Long conversationId, String messageKey,
            Long bindingId, String input, ChannelCommandResult result, ImVerifiedChannelProof proof,
            Consumer<Acceptance> onAccepted) {
        ImActor actor = ImActor.from(context);
        ImRules.id(conversationId);
        ImRules.id(bindingId);
        ImRules.text(messageKey, 256);
        ImRules.text(input, 128);
        Objects.requireNonNull(proof);
        Objects.requireNonNull(onAccepted);
        ImExecutionIdentity identity = identities.capture(context);
        identity.matches(actor);
        return transactions.execute(tx -> {
            ImScope scope = actor.scope();
            ImConversation conversation = access.lock(scope, conversationId);
            SecurityContext current = access.currentForSend(context);
            identity.matches(ImActor.from(current));
            access.member(actor, conversation.id());
            ImChannel channel = configurations.lockChannel(scope, conversation.channelId());
            ImRules.require(channel != null && channel.type() == ImChannelType.PROVIDER
                    && channel.status() == ImChannelStatus.ACTIVE, "IM_PROVIDER_CHANNEL_DENIED");
            proof.requireCurrent(current, channel);
            ImRules.require(ImBindingAccess.allowed(configurations, scope, channel, bindingId,
                    actor.principalId(), identity.sessionId()), "IM_EXTERNAL_BINDING_DENIED");

            String fingerprint = payloads.fingerprint(new ChannelCommandFingerprint("CHANNEL_COMMAND", scope,
                    channel.id(), conversation.id(), actor.principalId(), bindingId, input));
            ImInbox existing = messages.inbox(scope, channel.id(), messageKey);
            if (existing != null) {
                ImRules.require(existing.fingerprint().equals(fingerprint), "IM_MESSAGE_KEY_CONFLICT");
                ImMessage receipt = messages.findMessage(scope, existing.messageId());
                ImDispatch origin = dispatches.findDispatch(scope, existing.dispatchId());
                return acceptance(receipt, origin, conversation.mode(), true);
            }
            ImRules.require(result != null, "IM_CHANNEL_COMMAND_RESULT_REQUIRED");

            Long messageId = ids.get();
            Long dispatchId = ids.get();
            Long deliveryId = ids.get();
            var now = clock.instant();
            var receipt = new ImMessage(messageId, scope.tenantId(), scope.sourceAppId(), conversation.id(),
                    conversation.sequenceNo() + 1, ImMessageRole.SYSTEM, null, actor.principalId(), ImVisibility.RECIPIENT,
                    false, null, null, result.code(), payloads.encode(ImContent.text(result.text())), now);
            var origin = new ImDispatch(dispatchId, scope.tenantId(), scope.sourceAppId(), conversation.id(), messageId,
                    actor.principalId(), identity.sessionId(), identity.reference(), bindingId, ImDispatchState.COMPLETE,
                    null, null, null, null, now, 0, false, null, null, null, null, 0, now);
            var delivery = new ImDelivery(deliveryId, scope.tenantId(), scope.sourceAppId(), conversation.id(), messageId,
                    dispatchId, channel.id(), "im-delivery:" + messageId, ImDeliveryState.PENDING, 0, null, null, now,
                    null, null, null, null, 0, now, false, null);

            ImAccess.changed(messages.insertMessage(receipt));
            ImAccess.changed(dispatches.insertDispatch(origin));
            ImAccess.changed(messages.insertInbox(new ImInbox(ids.get(), scope.tenantId(), scope.sourceAppId(), channel.id(),
                    messageKey, fingerprint, messageId, dispatchId, actor.principalId(), now)));
            ImAccess.changed(deliveries.insertDelivery(delivery));
            ImAccess.changed(conversations.updateConversation(ImConversationService.changed(conversation, conversation.mode(),
                    conversation.handlerId(), receipt.sequenceNo(), conversation.activeDispatchId(), actor.principalId(), now),
                    conversation.version()));
            Acceptance accepted = acceptance(receipt, origin, conversation.mode(), false);
            onAccepted.accept(accepted);
            work.delivery(scope, deliveryId);
            return accepted;
        });
    }
    public record HumanReply(Long conversationId, Long recipientDispatchId, String externalMessageKey,
                             ImContent content, ImVisibility visibility, Long replyToId) { }
    public record HumanAcceptance(Long messageId, Long deliveryId, long sequenceNo, ImDeliveryState state, boolean replayed) { }
    private record HumanFingerprint(ImScope scope, Long channelId, Long conversationId, Long senderId,
                                    Long recipientDispatchId, ImVisibility visibility, Long replyToId, ImContent content) { }
    /** A handler answer is delivered independently; it does not enqueue an Agent run. */
    public HumanAcceptance humanReply(SecurityContext context, HumanReply command) {
        ImActor actor = ImActor.from(context); ImRules.id(command.conversationId()); ImRules.id(command.recipientDispatchId());
        ImRules.text(command.externalMessageKey(), 256); java.util.Objects.requireNonNull(command.visibility());
        java.util.Objects.requireNonNull(command.content()); access.requireHandler(context, actor, command.conversationId());
        ImExecutionIdentity handlerIdentity = identities.capture(context); handlerIdentity.matches(actor);
        attachments.authorize(context, actor.scope(), command.conversationId(), command.content());
        return transactions.execute(tx -> {
            ImConversation c = access.lock(actor.scope(), command.conversationId()); access.requireHandler(context, actor, c.id());
            ImRules.require(c.mode() == ImMode.HUMAN && actor.principalId().equals(c.handlerId()), "IM_HUMAN_HANDLER_REQUIRED");
            ImDispatch target = dispatches.findDispatch(actor.scope(), command.recipientDispatchId());
            ImRules.require(target != null && target.conversationId().equals(c.id()), "IM_RECIPIENT_INPUT_NOT_FOUND");
            ImParticipant recipient = conversations.participant(actor.scope(), c.id(), target.requestedBy());
            ImRules.require(recipient != null && recipient.active(), "IM_RECIPIENT_NOT_MEMBER");
            ImChannel channel = configurations.findChannel(actor.scope(), c.channelId());
            ImRules.require(channel != null && channel.status() == ImChannelStatus.ACTIVE, "IM_CHANNEL_UNAVAILABLE");
            String fingerprint = payloads.fingerprint(new HumanFingerprint(actor.scope(), c.channelId(), c.id(), actor.principalId(),
                    target.id(), command.visibility(), command.replyToId(), command.content()));
            ImInbox existing = messages.inbox(actor.scope(), c.channelId(), command.externalMessageKey());
            if (existing != null) {
                ImRules.require(existing.fingerprint().equals(fingerprint), "IM_MESSAGE_KEY_CONFLICT");
                ImMessage message = messages.findMessage(actor.scope(), existing.messageId());
                ImDelivery delivery = deliveries.forMessage(actor.scope(), message.id());
                return new HumanAcceptance(message.id(), delivery.id(), message.sequenceNo(), delivery.state(), true);
            }
            if (command.replyToId() != null) {
                ImMessage reply = messages.findMessage(actor.scope(), command.replyToId());
                ImRules.require(reply != null && reply.conversationId().equals(c.id()), "IM_REPLY_NOT_VISIBLE");
            }
            Long messageId = ids.get(); var now = clock.instant();
            ImMessage message = new ImMessage(messageId, c.tenantId(), c.sourceAppId(), c.id(), c.sequenceNo() + 1,
                    ImMessageRole.HUMAN, actor.principalId(), target.requestedBy(), command.visibility(), false,
                    command.replyToId(), null, null, payloads.encode(command.content()), now);
            ImDelivery delivery = new ImDelivery(ids.get(), c.tenantId(), c.sourceAppId(), c.id(), messageId, target.id(),
                    c.channelId(), "im-delivery:" + messageId, ImDeliveryState.PENDING, 0, null, null, now,
                    actor.principalId(), now, null, null, 0, now, false, null);
            ImAccess.changed(messages.insertMessage(message));
            attachments.recordReferences(context, actor.scope(), message.conversationId(), message.id(), command.content()); ImAccess.changed(deliveries.insertDelivery(delivery));
            work.delivery(actor.scope(), delivery.id());
            ImAccess.changed(messages.insertInbox(new ImInbox(ids.get(), c.tenantId(), c.sourceAppId(), c.channelId(),
                    command.externalMessageKey(), fingerprint, messageId, target.id(), actor.principalId(), now)));
            if (target.state() == ImDispatchState.QUEUED || target.state() == ImDispatchState.CLAIMED || target.state() == ImDispatchState.ACTIVE) {
                ImAccess.changed(dispatches.updateDispatch(new ImDispatch(target.id(), target.tenantId(), target.sourceAppId(),
                        target.conversationId(), target.messageId(), target.requestedBy(), target.sessionId(), target.identityReference(),
                        target.externalBindingId(), target.state() == ImDispatchState.QUEUED ? ImDispatchState.CANCELLED : target.state(),
                        target.threadId(), target.runId(), target.claimToken(), target.claimUntil(), now, target.attempts(), true,
                        actor.principalId(), handlerIdentity.sessionId(), handlerIdentity.reference(), "IM_HANDLED_BY_HUMAN",
                        target.version() + 1, target.createdAt()), target.version()));
            }
            ImAccess.changed(conversations.updateConversation(ImConversationService.changed(c, c.mode(), c.handlerId(),
                    message.sequenceNo(), c.activeDispatchId(), actor.principalId(), now), c.version()));
            ImAccess.changed(conversations.insertHistory(new ImHistory(ids.get(), c.tenantId(), c.sourceAppId(), c.id(),
                    "HUMAN_REPLIED", actor.principalId(), messageId, now)));
            return new HumanAcceptance(messageId, delivery.id(), message.sequenceNo(), delivery.state(), false);
        });
    }

    public List<View> list(SecurityContext context, Long conversationId, long afterSequence, int limit) {
        ImActor actor = ImActor.from(context); ImParticipant member = access.member(actor, conversationId);
        ImRules.require(afterSequence >= 0, "IM_INVALID_CURSOR");
        boolean handler = access.handler(context, member);
        return messages.visibleMessages(actor.scope(), conversationId, actor.principalId(), handler, afterSequence,
                ImRules.limit(limit)).stream().map(message -> reveal(context, actor, message)).toList();
    }
    public List<View> recent(SecurityContext context, Long conversationId, long beforeSequence, int limit) {
        ImActor actor = ImActor.from(context); ImParticipant member = access.member(actor, conversationId);
        ImRules.require(beforeSequence >= 0, "IM_INVALID_CURSOR");
        boolean handler = access.handler(context, member);
        // Limit within the authorized range, then return chronological display order.
        return messages.recentVisibleMessages(actor.scope(), conversationId, actor.principalId(), handler,
                beforeSequence, ImRules.limit(limit)).reversed().stream()
                .map(message -> reveal(context, actor, message)).toList();
    }
    public View get(SecurityContext context, Long messageId) {
        ImActor actor = ImActor.from(context); ImMessage message = messages.findMessage(actor.scope(), messageId);
        ImRules.require(message != null, "IM_MESSAGE_NOT_FOUND");
        ImParticipant member = access.member(actor, message.conversationId());
        ImRules.require(access.visible(message, actor.principalId(), access.handler(context, member)), "IM_MESSAGE_NOT_VISIBLE");
        return reveal(context, actor, message);
    }
    private View reveal(SecurityContext context, ImActor actor, ImMessage message) {
        requireVisible(context, actor, message);
        ImContent content = payloads.decode(message.content());
        ContentStatus status = ContentStatus.AVAILABLE;
        try {
            content = attachments.forRead(context, actor.scope(), message.conversationId(), content);
        } catch (io.saasforge.im.core.ImException denied) {
            if (!java.util.Set.of("IM_FILE_ACCESS_DENIED", "IM_ACTION_REFERENCE_DENIED", "IM_CITATION_UNAVAILABLE").contains(denied.code())) {
                throw denied;
            }
            content = null;
            status = ContentStatus.UNAVAILABLE;
        }
        requireVisible(context, actor, message);
        return new View(message.id(), message.conversationId(), message.sequenceNo(), message.role(), message.senderId(),
                message.recipientId(), message.visibility(), message.draft(), message.replyToId(), message.runId(), content, message.createdAt(), status);
    }
    private void requireVisible(SecurityContext context, ImActor actor, ImMessage message) {
        ImParticipant currentMember = access.member(actor, message.conversationId());
        ImRules.require(access.visible(message, actor.principalId(), access.handler(context, currentMember)), "IM_MESSAGE_NOT_VISIBLE");
    }
    private Acceptance acceptance(ImMessage message, ImDispatch dispatch, ImMode mode, boolean replayed) {
        return new Acceptance(message.id(), dispatch.id(), message.sequenceNo(), dispatch.state(), mode, mode != ImMode.BOT, replayed);
    }
}
