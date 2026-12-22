package io.saasforge.messaging.port;

import io.saasforge.messaging.core.MessageOutboxMessage;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface MessageOutboxRepository {

    Long insert(MessageOutboxMessage message);

    /**
     * Claims runnable outbox rows for exclusive dispatch.
     * Uses {@code FOR UPDATE SKIP LOCKED} semantics and moves rows to {@code SENDING}.
     * Also reclaims stale {@code SENDING} rows whose {@code updated_at} is before {@code staleBefore}.
     */
    List<MessageOutboxMessage> claimRunnable(Instant now, Instant staleBefore, int limit);

    /**
     * Claims one outbox row by id for exclusive dispatch.
     * Returns empty when the row is missing, not claimable, or already locked by another worker.
     */
    Optional<MessageOutboxMessage> claimById(Long outboxId, Instant now, Instant staleBefore);

    boolean markSent(Long outboxId, long expectedVersionNo, Instant sentAt);

    boolean markRetry(Long outboxId, long expectedVersionNo, String lastError, Instant nextRunAt);

    boolean markFailed(Long outboxId, long expectedVersionNo, String lastError);
}
