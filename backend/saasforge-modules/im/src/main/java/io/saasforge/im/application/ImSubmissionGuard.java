package io.saasforge.im.application;

import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImConversation;
import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImDispatchState;
import io.saasforge.im.core.ImMode;
import io.saasforge.im.core.ImParticipant;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImThreadBinding;
import io.saasforge.im.port.ImAgentPort;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImDispatchRepository;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Fences database-only Agent registration against cancellation and claim recovery.
 * The bridge must finish model and file preflight before calling this guard, refresh current IAM
 * after these locks inside the callback, and pass the
 * actual transaction template used by its Thread/Run services. The callback must use that joining
 * boundary; it must not open an independent transaction or perform external I/O. After-commit
 * scheduling may run only once both the Agent rows and the IM association have committed.
 */
public final class ImSubmissionGuard {
    private final ImConversationRepository conversations;
    private final ImConfigurationRepository configurations;
    private final ImDispatchRepository dispatches;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;

    public ImSubmissionGuard(ImConversationRepository conversations, ImConfigurationRepository configurations,
            ImDispatchRepository dispatches, TransactionOperations transactions, Supplier<Long> ids, Clock clock) {
        this.conversations = conversations; this.configurations = configurations; this.dispatches = dispatches;
        this.transactions = transactions; this.ids = ids; this.clock = clock;
    }

    public ImAgentPort.Run register(ImAgentPort.Submission request, TransactionOperations registrationTransactions,
                                   Supplier<ImAgentPort.Run> databaseRegistration) {
        requireJoiningTransactions(registrationTransactions);
        return transactions.execute(tx -> {
            // All IM mutations lock conversation before dispatch. A stale callback cannot register a Run.
            ImConversation c = conversations.lock(request.scope(), request.conversationId());
            ImDispatch d = dispatches.lockDispatch(request.scope(), request.dispatchId());
            ImRules.require(c != null && d != null && Objects.equals(d.conversationId(), c.id())
                    && Objects.equals(c.activeDispatchId(), d.id()) && c.mode() == ImMode.BOT
                    && d.state() == ImDispatchState.CLAIMED && d.runId() == null && !d.cancelRequested()
                    && d.version() == request.claimVersion() && Objects.equals(d.claimToken(), request.claimToken())
                    && d.claimToken() != null && d.claimUntil() != null && d.claimUntil().isAfter(clock.instant()),
                    "IM_SUBMISSION_CLAIM_STALE");
            ImRules.require(Objects.equals(d.messageId(), request.messageId())
                    && Objects.equals(d.requestedBy(), request.senderId())
                    && ImDispatchService.identity(d).equals(request.identity())
                    && ("im:" + d.messageId()).equals(request.executionKey())
                    && Objects.equals(d.threadId(), request.threadId()), "IM_SUBMISSION_MISMATCH");
            ImChannel channel = configurations.findChannel(request.scope(), c.channelId());
            ImParticipant member = conversations.participant(request.scope(), c.id(), d.requestedBy());
            ImRules.require(channel != null && channel.status() == ImChannelStatus.ACTIVE
                    && Objects.equals(channel.definitionId(), request.definitionId()) && Objects.equals(channel.alias(), request.alias())
                    && member != null && member.active()
                    && ImBindingAccess.allowed(configurations, request.scope(), channel, d.externalBindingId(), d.requestedBy(), d.sessionId()),
                    "IM_SUBMISSION_AUTHORIZATION_REVOKED");
            ImAgentPort.Run run = registrationTransactions.execute(joined -> {
                ImRules.require(TransactionSynchronizationManager.isActualTransactionActive(), "IM_SUBMISSION_TRANSACTION_REQUIRED");
                return Objects.requireNonNull(databaseRegistration.get());
            });
            Objects.requireNonNull(run);
            ImThreadBinding binding = dispatches.threadBinding(request.scope(), c.id(), d.requestedBy());
            if (binding == null) {
                ImAccess.changed(dispatches.insertThreadBinding(new ImThreadBinding(ids.get(), c.tenantId(), c.sourceAppId(),
                        c.id(), d.requestedBy(), run.threadId(), d.requestedBy(), clock.instant())));
            } else { ImRules.require(binding.threadId().equals(run.threadId()), "IM_THREAD_MISMATCH"); }
            ImAccess.changed(dispatches.updateDispatch(ImDispatchService.copy(d, ImDispatchState.ACTIVE,
                    run.threadId(), run.runId(), d.claimToken(), d.claimUntil(), clock.instant(), d.attempts(), null), d.version()));
            return run;
        });
    }

    private void requireJoiningTransactions(TransactionOperations registration) {
        ImRules.require(transactions instanceof TransactionTemplate && registration instanceof TransactionTemplate,
                "IM_SUBMISSION_TRANSACTION_REQUIRED");
        TransactionTemplate im = (TransactionTemplate) transactions;
        TransactionTemplate agent = (TransactionTemplate) registration;
        ImRules.require(im.getTransactionManager() != null && im.getTransactionManager() == agent.getTransactionManager()
                && joins(im) && joins(agent) && !im.isReadOnly() && !agent.isReadOnly()
                && !TransactionSynchronizationManager.isActualTransactionActive(), "IM_SUBMISSION_TRANSACTION_REQUIRED");
    }
    private boolean joins(TransactionTemplate template) {
        return template.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRED
                || template.getPropagationBehavior() == TransactionDefinition.PROPAGATION_MANDATORY;
    }
}
