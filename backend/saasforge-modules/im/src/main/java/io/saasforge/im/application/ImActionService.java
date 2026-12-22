package io.saasforge.im.application;

import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImAction;
import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImParticipant;
import io.saasforge.im.core.ImHistory;
import io.saasforge.im.port.ImActionRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;
import java.time.Clock;
import java.time.Instant;
import java.util.function.Supplier;

public final class ImActionService {
    private final ImActionRepository actions;
    private final ImDispatchRepository dispatches;
    private final ImConversationRepository conversations;
    private final ImAccess access;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    public ImActionService(ImActionRepository actions, ImDispatchRepository dispatches, ImConversationRepository conversations,
            ImAccess access, TransactionOperations transactions, Supplier<Long> ids, Clock clock) {
        this.actions = actions; this.dispatches = dispatches; this.conversations = conversations;
        this.access = access; this.transactions = transactions; this.ids = ids; this.clock = clock;
    }
    public ImAction create(SecurityContext context, Long conversationId, Long dispatchId, Long subjectId,
                           Long approvalId, Instant expiresAt) {
        ImActor actor = ImActor.from(context); ImRules.id(subjectId); ImRules.id(approvalId);
        ImRules.require(expiresAt != null && expiresAt.isAfter(clock.instant())
                && !expiresAt.isAfter(clock.instant().plusSeconds(86400)), "IM_INVALID_ACTION_EXPIRY");
        return transactions.execute(tx -> {
            access.lock(actor.scope(), conversationId); access.member(actor, conversationId);
            ImDispatch d = dispatches.findDispatch(actor.scope(), dispatchId);
            ImRules.require(d != null && d.conversationId().equals(conversationId) && d.runId() != null, "IM_RUN_NOT_FOUND");
            if (!actor.principalId().equals(d.requestedBy()) || !subjectId.equals(actor.principalId())) {
                access.requireHandler(context, actor, conversationId);
            }
            ImParticipant subject = conversations.participant(actor.scope(), conversationId, subjectId);
            ImRules.require(subject != null && subject.active(), "IM_ACTION_SUBJECT_NOT_MEMBER");
            ImAction action = new ImAction(ids.get(), actor.scope().tenantId(), actor.scope().sourceAppId(), conversationId,
                    subjectId, d.runId(), approvalId, expiresAt, actor.principalId(), clock.instant(), null, null);
            ImAccess.changed(actions.insertAction(action)); return action;
        });
    }
    /** Joins a caller transaction so the concrete approval bridge can commit approval and one-use claim atomically. */
    public ImAction claim(SecurityContext context, Long id, Long expectedRunId, Long expectedApprovalId) {
        ImActor actor = ImActor.from(context);
        return transactions.execute(tx -> {
            ImAction action = actions.findAction(actor.scope(), id);
            ImRules.require(action != null, "IM_ACTION_NOT_FOUND");
            access.lock(actor.scope(), action.conversationId()); access.member(actor, action.conversationId());
            ImRules.require(action.runId().equals(expectedRunId) && action.approvalId().equals(expectedApprovalId), "IM_ACTION_REFERENCE_MISMATCH");
            ImRules.action(action.subjectId(), actor.principalId(), action.expiresAt(), action.claimedAt() != null, clock.instant());
            ImAccess.changed(actions.claim(actor.scope(), id, actor.principalId(), clock.instant()));
            ImAccess.changed(conversations.insertHistory(new ImHistory(ids.get(), actor.scope().tenantId(), actor.scope().sourceAppId(),
                    action.conversationId(), "ACTION_CLAIMED", actor.principalId(), id, clock.instant())));
            return actions.findAction(actor.scope(), id);
        });
    }
}
