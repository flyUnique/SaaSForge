package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentMessageSequenceAllocation;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Optional;
import java.util.List;

public interface AgentThreadRepository {

    /** Return the persisted thread, including the winning row of an identical concurrent creation. */
    AgentThread insert(AgentThread thread);

    /** A zero cursor starts with the newest thread. Positive cursors exclude the supplied ID. */
    List<AgentThread> listByCreator(AgentRuntimeScope scope, PrincipalType creatorType,
            Long creatorId, long beforeIdExclusive, int limit);

    /** Latest Run ID is a read projection; USER messages intentionally have no run_id. */
    Optional<Long> findLatestRunId(AgentRuntimeScope scope, Long threadId);

    Optional<AgentThread> findById(AgentRuntimeScope scope, Long threadId);

    Optional<AgentThread> findByIdForUpdate(AgentRuntimeScope scope, Long threadId);

    Optional<AgentThread> findByCreatorAndIdempotencyKey(
            AgentRuntimeScope scope,
            PrincipalType creatorType,
            Long creatorId,
            String idempotencyKey);

    Optional<AgentMessageSequenceAllocation> advanceMessageSequence(
            AgentRuntimeScope scope,
            Long threadId,
            long expectedVersionNo,
            long expectedLastSequence,
            Instant now);
}
