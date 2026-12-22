package io.saasforge.agent.port.session;

import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.session.AgentSessionLease;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

public interface AgentSessionLeaseRepository {
    /** Read one coherent status for display only. Dispatch still requires the locked admission checks. */
    Optional<ContinuationStatus> findContinuationStatus(AgentSessionKey key);

    record ContinuationStatus(boolean executionBlocked, boolean invalidated, boolean directoryUnavailable) {}

    boolean isExecutionBlocked(AgentSessionKey key);

    /** Inside the locked lease transaction, fence a fresh dispatch or resume. Never gate receipt settlement. */
    boolean directoryBlocked(AgentSessionLease lease);

    void blockExecution(AgentSessionKey key, Long runId, String safeCode);

    /**
     * Control-plane transaction, including an invalidated or currently unleased session. No
     * external IO.
     */
    <T> T withSessionLock(AgentSessionKey key, Supplier<T> action);

    void revoke(AgentSessionKey key, Long runId);

    boolean isInvalidated(AgentSessionKey key);

    /** Recheck pauses since the session was created, before accepting a continuation. */
    boolean isDirectoryUnavailable(AgentSessionKey key);

    Optional<AgentSessionLease> claim(
            AgentSessionKey key, Long runId, Long asyncJobId, Duration ttl);

    AgentSessionLease renew(AgentSessionLease lease, Duration ttl);

    void requireActive(AgentSessionLease lease);

    void release(AgentSessionLease lease);

    /**
     * Short database-only callback. Never perform model, network or tool dispatch while holding
     * this lock.
     */
    <T> T withActiveLease(AgentSessionLease lease, Supplier<T> action);

    /** Supplies the locked current expiry, which can differ from the captured lease after renewal. */
    default <T> T withActiveLeaseDeadline(AgentSessionLease lease, Function<Instant, T> action) {
        throw new SecurityException("AGENT_LIVE_LEASE_DEADLINE_UNAVAILABLE");
    }
}
