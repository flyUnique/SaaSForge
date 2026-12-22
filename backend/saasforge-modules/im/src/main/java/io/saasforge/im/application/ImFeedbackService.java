package io.saasforge.im.application;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImFeedback;
import io.saasforge.im.core.ImMessageKind;
import io.saasforge.im.core.ImMessageRole;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.port.ImAuthorizationPort;
import io.saasforge.im.port.ImFeedbackRepository;
import io.saasforge.im.port.ImOperationsMetricsPort;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.function.Supplier;

public final class ImFeedbackService {
    public record Submit(String operationKey, ImFeedback.Rating rating, ImFeedback.Reason reason) {}
    public record View(Long id, Long messageId, long revision, ImFeedback.Rating rating,
                       ImFeedback.Reason reason, Long submittedBy, java.time.Instant createdAt,
                       boolean replayed) {}

    private final ImFeedbackRepository repository;
    private final ImMessageService messages;
    private final ImAuthorizationPort authorization;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final ImOperationsMetricsPort metrics;

    public ImFeedbackService(ImFeedbackRepository repository, ImMessageService messages,
            ImAuthorizationPort authorization, TransactionOperations transactions, Supplier<Long> ids,
            Clock clock, ImOperationsMetricsPort metrics) {
        this.repository = repository;
        this.messages = messages;
        this.authorization = authorization;
        this.transactions = transactions;
        this.ids = ids;
        this.clock = clock;
        this.metrics = metrics;
    }

    public View submit(SecurityContext context, Long messageId, Submit command) {
        validate(command);
        authorization.requireFeedbackWrite(context);
        requireAnswer(messages.get(context, messageId));
        View result = transactions.execute(status -> submitLocked(context, messageId, command));
        metrics.feedback(result.rating(), result.replayed());
        return result;
    }

    public List<View> list(SecurityContext context, Long messageId, long after, int limit) {
        authorization.requireFeedbackRead(context);
        ImMessageService.View answer = messages.get(context, messageId);
        authorization.requireFeedbackRead(context);
        requireAnswer(answer);
        ImActor actor = ImActor.from(context);
        ImRules.require(after >= 0, "IM_INVALID_CURSOR");
        return repository.list(actor.scope(), messageId, actor.principalId(), after,
                ImRules.limit(limit)).stream().map(row -> view(row, false)).toList();
    }

    private View submitLocked(SecurityContext context, Long messageId, Submit command) {
        ImActor actor = ImActor.from(context);
        ImRules.require(repository.lockMessage(actor.scope(), messageId), "IM_MESSAGE_NOT_FOUND");
        authorization.requireFeedbackWrite(context);
        ImMessageService.View answer = messages.get(context, messageId);
        requireAnswer(answer);
        String digest = digest(messageId, command);
        ImFeedback prior = repository.findOperation(actor.scope(), actor.principalId(), command.operationKey());
        if (prior != null) {
            ImRules.require(prior.messageId().equals(messageId) && prior.requestDigest().equals(digest),
                    "IM_FEEDBACK_OPERATION_CONFLICT");
            return view(prior, true);
        }
        ImFeedback row = new ImFeedback(ids.get(), actor.scope().tenantId(), actor.scope().sourceAppId(),
                answer.conversationId(), messageId,
                repository.nextRevision(actor.scope(), messageId, actor.principalId()),
                command.rating(), command.reason(), actor.principalId(), actor.sessionId(),
                command.operationKey(), digest, clock.instant());
        ImAccess.changed(repository.insert(row));
        return view(row, false);
    }

    private static void validate(Submit command) {
        ImRules.require(command != null && command.rating() != null && command.reason() != null,
                "IM_REQUEST_INVALID");
        ImRules.require(command.operationKey() != null
                && command.operationKey().matches("[A-Za-z0-9_.:-]{1,128}"),
                "IM_FEEDBACK_OPERATION_KEY_INVALID");
    }

    private static void requireAnswer(ImMessageService.View message) {
        ImRules.require(message != null && !message.draft()
                && (message.role() == ImMessageRole.BOT || message.role() == ImMessageRole.HUMAN)
                && message.contentStatus() == ImMessageService.ContentStatus.AVAILABLE
                && message.content() != null
                && message.content().parts().stream().anyMatch(part -> part.kind() != ImMessageKind.ACTION),
                "IM_FEEDBACK_ANSWER_NOT_VISIBLE");
    }

    private static String digest(Long messageId, Submit command) {
        String value = messageId + "\n" + command.rating() + "\n" + command.reason();
        return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private static View view(ImFeedback row, boolean replayed) {
        return new View(row.id(), row.messageId(), row.revisionNo(), row.rating(), row.reason(),
                row.submittedBy(), row.createdAt(), replayed);
    }
}
