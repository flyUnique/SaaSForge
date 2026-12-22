package io.saasforge.im.application;

import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImConversation;
import io.saasforge.im.core.ImParticipant;
import io.saasforge.im.core.ImMode;
import io.saasforge.im.core.ImMessage;
import io.saasforge.im.core.ImMessageRole;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImDelivery;
import io.saasforge.im.core.ImDeliveryState;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImChannelCredentials;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImDeliveryRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.im.port.ImContentCodec;
import io.saasforge.im.port.ImDeliveryPort;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.List;

public final class ImDeliveryService {
    private final ImConversationRepository conversations;
    private final ImConfigurationRepository configurations;
    private final ImMessageRepository messages;
    private final ImDispatchRepository dispatches;
    private final ImDeliveryRepository deliveries;
    private final ImIdentityPort identities;
    private final ImAttachmentPort attachments;
    private final ImContentCodec payloads;
    private final ImDeliveryPort transport;
    private final ImChannelCredentials credentials;
    private final ImAccess access;
    private final TransactionOperations transactions;
    private final Clock clock;
    public ImDeliveryService(ImConversationRepository conversations, ImConfigurationRepository configurations,
            ImMessageRepository messages, ImDispatchRepository dispatches, ImDeliveryRepository deliveries,
            ImIdentityPort identities, ImAttachmentPort attachments, ImContentCodec payloads, ImDeliveryPort transport,
            ImAccess access, ImChannelCredentials credentials, TransactionOperations transactions, Clock clock) {
        this.conversations = conversations; this.configurations = configurations; this.messages = messages;
        this.dispatches = dispatches; this.deliveries = deliveries; this.identities = identities;
        this.attachments = attachments; this.payloads = payloads; this.transport = transport;
        this.access = access; this.credentials = credentials; this.transactions = transactions; this.clock = clock;
    }
    private record Claim(ImScope scope, ImConversation conversation, ImChannel channel, ImMessage message,
                         ImDispatch dispatch, ImDelivery delivery) { }
    public int scanDue(int limit) {
        var due = deliveries.scanDueSystem(clock.instant(), ImRules.limit(limit));
        due.forEach(d -> tick(new ImScope(d.tenantId(), d.sourceAppId()), d.id())); return due.size();
    }
    public void tick(ImScope scope, Long id) {
        Claim claim = transactions.execute(tx -> claim(scope, id));
        if (claim == null) { return; }
        ImContent content;
        try {
            var identity = ImDispatchService.identity(claim.dispatch());
            SecurityContext context = identities.validate(identity); identity.matches(ImActor.from(context));
            context = access.currentForRead(context);
            content = payloads.decode(claim.message().content());
            attachments.authorize(context, scope, claim.conversation().id(), content);
            SecurityContext readContext = context;
            if (!Boolean.TRUE.equals(transactions.execute(tx -> ready(claim, readContext)))) { return; }
        } catch (io.saasforge.im.core.ImException denied) {
            finish(claim, new ImDeliveryPort.Result(ImDeliveryPort.Outcome.REJECTED, null, "IM_DELIVERY_AUTHORIZATION_DENIED"));
            return;
        } catch (RuntimeException unavailable) {
            // No transport call has happened; this attempt is known not sent.
            finish(claim, new ImDeliveryPort.Result(ImDeliveryPort.Outcome.RETRYABLE, null, "IM_DELIVERY_PREFLIGHT_UNAVAILABLE"));
            return;
        }
        ImDeliveryPort.Result result;
        try {
            if (claim.channel().type() == ImChannelType.NATIVE) {
                result = new ImDeliveryPort.Result(ImDeliveryPort.Outcome.ACCEPTED, "native:" + claim.message().id(), null);
            } else {
                result = transport.deliver(new ImDeliveryPort.Delivery(scope, claim.channel(), claim.conversation().id(),
                        claim.message().id(), claim.message().recipientId(), claim.conversation().externalKey(),
                        claim.dispatch().identityReference(), claim.dispatch().externalBindingId(), claim.delivery().deliveryKey(),
                        content, claim.dispatch().sessionId(), new ImDeliveryPort.Claim(claim.delivery().id(),
                                claim.delivery().version(), claim.delivery().attempts(), claim.delivery().claimToken(),
                                claim.delivery().claimUntil())));
            }
        } catch (RuntimeException uncertain) {
            result = new ImDeliveryPort.Result(ImDeliveryPort.Outcome.UNKNOWN, null, "IM_DELIVERY_IO_UNKNOWN");
        }
        finish(claim, result);
    }
    private void finish(Claim claim, ImDeliveryPort.Result result) {
        transactions.executeWithoutResult(tx -> record(claim, result));
    }
    private Claim claim(ImScope scope, Long id) {
        ImDelivery candidate = deliveries.findDelivery(scope, id);
        if (candidate == null) { return null; }
        ImConversation c = conversations.lock(scope, candidate.conversationId());
        ImDelivery d = deliveries.findDelivery(scope, id); var now = clock.instant();
        if (!(d.state() == ImDeliveryState.PENDING || d.state() == ImDeliveryState.RETRYABLE || d.state() == ImDeliveryState.CLAIMED)
                || d.nextAttemptAt().isAfter(now) || (d.claimUntil() != null && d.claimUntil().isAfter(now))) { return null; }
        ImChannel channel = configurations.findChannel(scope, d.channelId());
        if (d.state() == ImDeliveryState.CLAIMED && !channel.receiverDedupe() && channel.type() != ImChannelType.NATIVE) {
            save(d, ImDeliveryState.UNKNOWN, null, null, "IM_DELIVERY_CLAIM_EXPIRED_UNKNOWN"); return null;
        }
        if (d.attempts() >= 5) {
            save(d, d.state() == ImDeliveryState.CLAIMED ? ImDeliveryState.UNKNOWN : ImDeliveryState.REJECTED,
                    null, null, "IM_DELIVERY_ATTEMPTS_EXHAUSTED"); return null;
        }
        ImDelivery claimed = copy(d, ImDeliveryState.CLAIMED, d.attempts() + 1, UUID.randomUUID().toString(),
                now.plusSeconds(60), now, d.receipt(), null,
                d.unresolvedAcceptance() || (d.state() == ImDeliveryState.CLAIMED && channel.type() != ImChannelType.NATIVE));
        ImAccess.changed(deliveries.updateDelivery(claimed, d.version()));
        if (channel.type() == ImChannelType.SIGNED_HTTP && credentials != null) {
            channel = configurations.lockChannel(scope, d.channelId());
            credentials.pinOutbound(channel, claimed);
            // Use the actual persisted lease time and precision in the transport proof.
            claimed = deliveries.findDelivery(scope, id);
        }
        return new Claim(scope, c, channel, messages.findMessage(scope, d.messageId()),
                dispatches.findDispatch(scope, d.dispatchId()), claimed);
    }
    private boolean ready(Claim claim, SecurityContext context) {
        ImConversation c = conversations.lock(claim.scope(), claim.conversation().id());
        ImDelivery d = current(claim); if (d == null) { return false; }
        access.currentForRead(context);
        ImChannel channel = configurations.findChannel(claim.scope(), d.channelId());
        ImParticipant member = conversations.participant(claim.scope(), c.id(), claim.message().recipientId());
        if (member == null || !member.active() || channel.status() != ImChannelStatus.ACTIVE
                || !ImBindingAccess.allowed(configurations, claim.scope(), channel, claim.dispatch().externalBindingId(),
                    claim.dispatch().requestedBy(), claim.dispatch().sessionId())) {
            save(d, ImDeliveryState.REJECTED, null, null, "IM_DELIVERY_AUTHORIZATION_DENIED"); return false;
        }
        if ((c.mode() != ImMode.BOT && d.releasedBy() == null && claim.message().role() != ImMessageRole.SYSTEM)
                || claim.message().draft()) {
            save(d, ImDeliveryState.HELD, null, null, "IM_RESPONSE_HELD"); return false;
        }
        return true;
    }
    private void record(Claim claim, ImDeliveryPort.Result result) {
        conversations.lock(claim.scope(), claim.conversation().id()); ImDelivery d = current(claim);
        if (d == null) { return; }
        boolean unresolved = result.outcome() != ImDeliveryPort.Outcome.ACCEPTED
                && (d.unresolvedAcceptance() || result.outcome() == ImDeliveryPort.Outcome.UNKNOWN);
        ImDeliveryState state = switch (result.outcome()) {
            case ACCEPTED -> ImDeliveryState.ACCEPTED;
            case RETRYABLE -> d.attempts() < 5 ? ImDeliveryState.RETRYABLE : ImDeliveryState.REJECTED;
            case REJECTED -> ImDeliveryState.REJECTED;
            case UNKNOWN -> claim.channel().receiverDedupe() && d.attempts() < 5
                    ? ImDeliveryState.RETRYABLE : ImDeliveryState.UNKNOWN;
        };
        // Receiver details are bounded metadata, never exception strings or response bodies.
        String receipt = result.receipt() == null ? null : ImRules.text(result.receipt(), 256);
        String code = result.failureCode() == null ? null : ImRules.text(result.failureCode(), 128);
        save(d, state, receipt, clock.instant().plusSeconds(5L << Math.min(d.attempts(), 9)), code, unresolved);
    }
    public List<ImDelivery> diagnostics(SecurityContext context, Long conversationId, Long afterId, int limit) {
        ImActor actor = ImActor.from(context); access.requireHandler(context, actor, conversationId);
        ImRules.require(afterId != null && afterId >= 0, "IM_INVALID_CURSOR");
        return deliveries.deliveries(actor.scope(), conversationId, afterId, ImRules.limit(limit));
    }
    public void retry(SecurityContext context, Long id) {
        ImActor actor = ImActor.from(context);
        transactions.executeWithoutResult(tx -> {
            ImDelivery before = deliveries.findDelivery(actor.scope(), id);
            ImRules.require(before != null, "IM_DELIVERY_NOT_FOUND");
            conversations.lock(actor.scope(), before.conversationId()); access.requireHandler(context, actor, before.conversationId());
            ImDelivery d = deliveries.findDelivery(actor.scope(), id);
            ImChannel channel = configurations.findChannel(actor.scope(), d.channelId());
            ImRules.require(d.attempts() < 5 && (d.state() == ImDeliveryState.RETRYABLE
                    || (d.state() == ImDeliveryState.UNKNOWN && channel.receiverDedupe())), "IM_DELIVERY_NOT_RETRYABLE");
            save(d, ImDeliveryState.PENDING, d.receipt(), clock.instant(), null);
        });
    }
    private ImDelivery current(Claim claim) {
        ImDelivery d = deliveries.findDelivery(claim.scope(), claim.delivery().id());
        return d != null && d.version() == claim.delivery().version()
                && java.util.Objects.equals(d.claimToken(), claim.delivery().claimToken()) ? d : null;
    }
    private void save(ImDelivery d, ImDeliveryState state, String receipt, Instant next, String code) {
        save(d, state, receipt, next, code, d.unresolvedAcceptance() || state == ImDeliveryState.UNKNOWN);
    }
    private void save(ImDelivery d, ImDeliveryState state, String receipt, Instant next, String code, boolean unresolved) {
        if (state == ImDeliveryState.ACCEPTED) { unresolved = false; }
        if (unresolved && (state == ImDeliveryState.REJECTED || state == ImDeliveryState.HELD)) { state = ImDeliveryState.UNKNOWN; }
        ImAccess.changed(deliveries.updateDelivery(copy(d, state, d.attempts(), null, null,
                next == null ? clock.instant() : next, receipt, code, unresolved), d.version()));
    }
    private ImDelivery copy(ImDelivery d, ImDeliveryState state, int attempts, String token, Instant until,
                            Instant next, String receipt, String failure, boolean unresolved) {
        return new ImDelivery(d.id(), d.tenantId(), d.sourceAppId(), d.conversationId(), d.messageId(), d.dispatchId(),
                d.channelId(), d.deliveryKey(), state, attempts, token, until, next, d.releasedBy(), d.releasedAt(), receipt,
                failure, d.version() + 1, d.createdAt(), unresolved, terminal(state) ? clock.instant() : null);
    }
    private static boolean terminal(ImDeliveryState state) {
        return state == ImDeliveryState.ACCEPTED || state == ImDeliveryState.REJECTED
                || state == ImDeliveryState.UNKNOWN;
    }
}
