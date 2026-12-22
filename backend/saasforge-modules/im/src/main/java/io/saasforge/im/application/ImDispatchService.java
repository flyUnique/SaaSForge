package io.saasforge.im.application;

import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImConversation;
import io.saasforge.im.core.ImParticipant;
import io.saasforge.im.core.ImMode;
import io.saasforge.im.core.ImMessage;
import io.saasforge.im.core.ImMessageRole;
import io.saasforge.im.core.ImVisibility;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImDispatchState;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImThreadBinding;
import io.saasforge.im.core.ImDelivery;
import io.saasforge.im.core.ImDeliveryState;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImDeliveryRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.im.port.ImContentCodec;
import io.saasforge.im.port.ImWorkSchedulingPort;
import io.saasforge.im.port.ImAgentPort;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.Objects;
import java.util.function.Supplier;

/** Database claims and result commits surround port I/O; no external call holds a transaction. */
public final class ImDispatchService {
    private final ImConversationRepository conversations;
    private final ImConfigurationRepository configurations;
    private final ImMessageRepository messages;
    private final ImDispatchRepository dispatches;
    private final ImDeliveryRepository deliveries;
    private final ImIdentityPort identities;
    private final ImAttachmentPort attachments;
    private final ImContentCodec payloads;
    private final ImAgentPort agent;
    private final ImAccess access;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final ImWorkSchedulingPort work;
    public ImDispatchService(ImConversationRepository conversations, ImConfigurationRepository configurations,
            ImMessageRepository messages, ImDispatchRepository dispatches, ImDeliveryRepository deliveries,
            ImIdentityPort identities, ImAttachmentPort attachments, ImContentCodec payloads, ImAgentPort agent, ImAccess access,
            TransactionOperations transactions, Supplier<Long> ids, Clock clock, ImWorkSchedulingPort work) {
        this.conversations = Objects.requireNonNull(conversations, "conversations");
        this.configurations = Objects.requireNonNull(configurations, "configurations");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.dispatches = Objects.requireNonNull(dispatches, "dispatches");
        this.deliveries = Objects.requireNonNull(deliveries, "deliveries");
        this.identities = Objects.requireNonNull(identities, "identities");
        this.attachments = Objects.requireNonNull(attachments, "attachments");
        this.payloads = Objects.requireNonNull(payloads, "payloads");
        this.agent = Objects.requireNonNull(agent, "agent");
        this.access = Objects.requireNonNull(access, "access");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.work = Objects.requireNonNull(work, "work");
    }
    private record Claim(ImScope scope, ImConversation conversation, ImChannel channel, ImDispatch dispatch,
                         ImMessage message, ImExecutionIdentity identity) { }
    public int scanDue(int limit) {
        var due = dispatches.scanDueSystem(clock.instant(), ImRules.limit(limit));
        due.forEach(d -> tick(new ImScope(d.tenantId(), d.sourceAppId()), d.id())); return due.size();
    }
    public void tick(ImScope scope, Long dispatchId) {
        Claim claim = transactions.execute(tx -> claim(scope, dispatchId));
        if (claim == null) { return; }
        ImDispatch d = claim.dispatch();
        try {
            ImAgentPort.Run run = d.runId() == null
                    ? agent.findByExecutionKey(scope, "im:" + d.messageId()).orElse(null)
                    : agent.status(scope, d.runId());
            if (run == null) {
                SecurityContext context;
                try {
                    context = identities.validate(claim.identity()); claim.identity().matches(ImActor.from(context));
                } catch (ImException e) {
                    failBeforeSubmission(claim, "IM_IDENTITY_REVOKED"); return;
                }
                ImContent content = payloads.decode(claim.message().content());
                try { attachments.authorize(context, scope, d.conversationId(), content); }
                catch (ImException denied) { failBeforeSubmission(claim, "IM_ATTACHMENT_AUTHORIZATION_DENIED"); return; }
                boolean allowed = Boolean.TRUE.equals(transactions.execute(tx -> readyForSubmit(claim)));
                if (!allowed) { return; }
                try {
                    run = agent.submit(new ImAgentPort.Submission(scope, d.conversationId(), d.messageId(), d.requestedBy(),
                            claim.identity(), claim.channel().definitionId(), claim.channel().alias(), d.threadId(),
                            "im:" + d.messageId(), content, d.id(), d.claimToken(), d.version()));
                } catch (ImException denied) {
                    if (java.util.Set.of("IM_PERMISSION_DENIED", "IM_TENANT_NOT_ENABLED",
                                    "IM_FEATURE_UNAVAILABLE", "IM_IDENTITY_UNAVAILABLE", "IM_IDENTITY_MISMATCH")
                            .contains(denied.code())) {
                        failBeforeSubmission(claim, "IM_IDENTITY_REVOKED");
                        return;
                    }
                    throw denied;
                }
            }
            if (d.cancelRequested() && !run.state().terminal()) {
                try {
                    ImExecutionIdentity cancellingIdentity = new ImExecutionIdentity(d.cancelIdentityReference(), scope,
                            d.cancelRequestedBy(), d.cancelSessionId());
                    SecurityContext context = identities.validate(cancellingIdentity);
                    cancellingIdentity.matches(ImActor.from(context));
                    agent.cancel(scope, cancellingIdentity, run.runId());
                } catch (ImException revoked) {
                    // Still poll the accepted run; never treat a refused cancellation as terminal.
                }
            }
            boolean deliveryAuthorized = true;
            SecurityContext context = null;
            if (run.state().terminal() && run.output() != null) {
                try {
                    context = identities.validate(claim.identity());
                    claim.identity().matches(ImActor.from(context));
                } catch (ImException denied) { deliveryAuthorized = false; }
                if (deliveryAuthorized) {
                    try { agent.authorizeResult(context,scope,run.runId()); }
                    catch (ImException denied) {
                        if (!"IM_AGENT_RESULT_ACCESS_DENIED".equals(denied.code())) { throw denied; }
                        deliveryAuthorized=false;
                    }
                }
                if (deliveryAuthorized) {
                    try { attachments.authorize(context, scope, d.conversationId(), run.output()); }
                    catch (RuntimeException denied) { deliveryAuthorized=false; }
                }
            }
            ImAgentPort.Run observed = run; boolean authorized = deliveryAuthorized;
            SecurityContext resultContext = context;
            transactions.executeWithoutResult(tx -> record(claim, observed, authorized, resultContext));
        } catch (RuntimeException failure) {
            transactions.executeWithoutResult(tx -> retryUnknown(claim));
        }
    }
    private Claim claim(ImScope scope, Long id) {
        ImDispatch candidate = dispatches.findDispatch(scope, id);
        if (candidate == null) { return null; }
        ImConversation c = conversations.lock(scope, candidate.conversationId());
        ImDispatch d = dispatches.findDispatch(scope, id);
        var now = clock.instant();
        if (c == null || !runnable(d) || d.nextAttemptAt().isAfter(now)
                || (d.claimUntil() != null && d.claimUntil().isAfter(now))) { return null; }
        if (c.activeDispatchId() != null && !c.activeDispatchId().equals(d.id())) { return null; }
        if (d.state() == ImDispatchState.QUEUED) {
            if (c.mode() != ImMode.BOT) { return null; }
            ImDispatch first = dispatches.nextQueued(scope, c.id());
            if (first == null || !first.id().equals(id)) { return null; }
        }
        ImChannel channel = configurations.findChannel(scope, c.channelId());
        if (channel == null) { throw new ImException("IM_CHANNEL_NOT_FOUND"); }
        ImThreadBinding binding = dispatches.threadBinding(scope, c.id(), d.requestedBy());
        ImDispatch claimed = copy(d, d.runId() == null ? ImDispatchState.CLAIMED : ImDispatchState.ACTIVE,
                binding == null ? d.threadId() : binding.threadId(), d.runId(), UUID.randomUUID().toString(),
                now.plusSeconds(60), now, d.attempts() + 1, d.failureCode());
        ImAccess.changed(dispatches.updateDispatch(claimed, d.version()));
        if (c.activeDispatchId() == null) {
            ImAccess.changed(conversations.updateConversation(ImConversationService.changed(c, c.mode(), c.handlerId(),
                    c.sequenceNo(), d.id(), null, now), c.version()));
        }
        return new Claim(scope, c, channel, claimed, messages.findMessage(scope, d.messageId()), identity(claimed));
    }
    private boolean readyForSubmit(Claim claim) {
        ImConversation c = conversations.lock(claim.scope(), claim.dispatch().conversationId());
        ImDispatch current = current(claim);
        if (current == null) { return false; }
        ImParticipant member = conversations.participant(claim.scope(), c.id(), current.requestedBy());
        ImChannel channel = configurations.findChannel(claim.scope(), c.channelId());
        if (member == null || !member.active() || channel.status() != ImChannelStatus.ACTIVE || current.cancelRequested()
                || !ImBindingAccess.allowed(configurations, claim.scope(), channel, current.externalBindingId(),
                    current.requestedBy(), current.sessionId())) {
            finishWithoutRun(c, current, current.cancelRequested() ? ImDispatchState.CANCELLED : ImDispatchState.FAILED,
                    current.cancelRequested() ? "IM_INPUT_CANCELLED" : "IM_AUTHORIZATION_REVOKED"); return false;
        }
        if (c.mode() != ImMode.BOT) {
            ImDispatch queued = copy(current, ImDispatchState.QUEUED, current.threadId(), null, null, null,
                    clock.instant(), current.attempts(), null);
            ImAccess.changed(dispatches.updateDispatch(queued, current.version())); release(c); return false;
        }
        return true;
    }
    private void record(Claim claim, ImAgentPort.Run run, boolean authorized, SecurityContext context) {
        ImConversation c = conversations.lock(claim.scope(), claim.dispatch().conversationId());
        ImDispatch d = current(claim);
        if (d == null) {
            // The guard atomically persisted this Run and advanced the version before returning.
            ImDispatch registered = dispatches.findDispatch(claim.scope(), claim.dispatch().id());
            if (registered != null && registered.version() == claim.dispatch().version() + 1
                    && java.util.Objects.equals(registered.claimToken(), claim.dispatch().claimToken())
                    && java.util.Objects.equals(registered.runId(), run.runId())) { d = registered; }
        }
        if (d == null) { return; }
        if (run.state().terminal() && run.output() != null && authorized) {
            try { access.currentForRead(context); }
            catch (ImException denied) { authorized = false; }
        }
        if (d.runId() != null) { ImRules.require(d.runId().equals(run.runId()), "IM_RUN_MISMATCH"); }
        ImThreadBinding binding = dispatches.threadBinding(claim.scope(), c.id(), d.requestedBy());
        if (binding == null) {
            ImAccess.changed(dispatches.insertThreadBinding(new ImThreadBinding(ids.get(), c.tenantId(), c.sourceAppId(),
                    c.id(), d.requestedBy(), run.threadId(), d.requestedBy(), clock.instant())));
        } else { ImRules.require(binding.threadId().equals(run.threadId()), "IM_THREAD_MISMATCH"); }
        ImDispatch changed = copy(d, run.state().terminal() ? ImDispatchState.COMPLETE : ImDispatchState.ACTIVE,
                run.threadId(), run.runId(), null, null, clock.instant().plusSeconds(3), d.attempts(), run.failureCode());
        ImAccess.changed(dispatches.updateDispatch(changed, d.version()));
        if (!run.state().terminal()) { return; }
        long sequence = c.sequenceNo();
        if (run.output() != null) {
            ImParticipant member = conversations.participant(claim.scope(), c.id(), d.requestedBy());
            boolean held = c.mode() != ImMode.BOT || !authorized || member == null || !member.active()
                    || !ImBindingAccess.allowed(configurations, claim.scope(), claim.channel(), d.externalBindingId(),
                        d.requestedBy(), d.sessionId());
            Long messageId = ids.get(); sequence++;
            ImMessage answer = new ImMessage(messageId, c.tenantId(), c.sourceAppId(), c.id(), sequence,
                    ImMessageRole.BOT, null, d.requestedBy(), ImVisibility.RECIPIENT, held, d.messageId(), run.runId(),
                    run.resultKey(), payloads.encode(run.output()), clock.instant());
            ImAccess.changed(messages.insertMessage(answer));
            Long deliveryId = ids.get();
            ImAccess.changed(deliveries.insertDelivery(new ImDelivery(deliveryId, c.tenantId(), c.sourceAppId(), c.id(),
                    messageId, d.id(), c.channelId(), "im-delivery:" + messageId,
                    held ? ImDeliveryState.HELD : ImDeliveryState.PENDING, 0, null, null, clock.instant(),
                    null, null, null, held ? "IM_RESPONSE_HELD" : null, 0, clock.instant(), false, null)));
            work.delivery(claim.scope(), deliveryId);
        }
        ImAccess.changed(conversations.updateConversation(ImConversationService.changed(c, c.mode(), c.handlerId(), sequence,
                null, null, clock.instant()), c.version()));
    }
    private void retryUnknown(Claim claim) {
        conversations.lock(claim.scope(), claim.dispatch().conversationId()); ImDispatch d = current(claim);
        if (d == null) { return; }
        ImAccess.changed(dispatches.updateDispatch(copy(d, d.state(), d.threadId(), d.runId(), null, null,
                clock.instant().plusSeconds(Math.min(3600, 5L << Math.min(d.attempts(), 9))), d.attempts(),
                "IM_AGENT_IO_UNKNOWN"), d.version()));
    }
    private void failBeforeSubmission(Claim claim, String code) {
        transactions.executeWithoutResult(tx -> {
            ImConversation c = conversations.lock(claim.scope(), claim.dispatch().conversationId());
            ImDispatch d = current(claim);
            if (d != null) { finishWithoutRun(c, d, ImDispatchState.FAILED, code); }
        });
    }
    private void finishWithoutRun(ImConversation c, ImDispatch d, ImDispatchState state, String code) {
        ImAccess.changed(dispatches.updateDispatch(copy(d, state, d.threadId(), d.runId(), null, null,
                clock.instant(), d.attempts(), code), d.version())); release(c);
    }
    private void release(ImConversation c) {
        ImAccess.changed(conversations.updateConversation(ImConversationService.changed(c, c.mode(), c.handlerId(),
                c.sequenceNo(), null, null, clock.instant()), c.version()));
    }
    private ImDispatch current(Claim claim) {
        ImDispatch d = dispatches.findDispatch(claim.scope(), claim.dispatch().id());
        return d != null && d.version() == claim.dispatch().version()
                && java.util.Objects.equals(d.claimToken(), claim.dispatch().claimToken()) ? d : null;
    }
    private boolean runnable(ImDispatch d) {
        return d.state() == ImDispatchState.QUEUED || d.state() == ImDispatchState.CLAIMED || d.state() == ImDispatchState.ACTIVE;
    }
    static ImExecutionIdentity identity(ImDispatch d) {
        return new ImExecutionIdentity(d.identityReference(), new ImScope(d.tenantId(), d.sourceAppId()), d.requestedBy(), d.sessionId());
    }
    static ImDispatch copy(ImDispatch d, ImDispatchState state, Long thread, Long run, String token,
                           Instant until, Instant next, int attempts, String failure) {
        return new ImDispatch(d.id(), d.tenantId(), d.sourceAppId(), d.conversationId(), d.messageId(), d.requestedBy(),
                d.sessionId(), d.identityReference(), d.externalBindingId(), state, thread, run, token, until, next, attempts,
                d.cancelRequested(), d.cancelRequestedBy(), d.cancelSessionId(), d.cancelIdentityReference(), failure, d.version() + 1, d.createdAt());
    }
}
