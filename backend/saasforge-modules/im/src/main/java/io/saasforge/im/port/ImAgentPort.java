package io.saasforge.im.port;

import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImAgentState;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImRules;
import java.util.Optional;

public interface ImAgentPort {
    /**
     * Perform external authorization/preflight outside transactions, then register DB-only Thread/Run
     * through ImSubmissionGuard using the actual joining Agent transaction template. Never register
     * a Run outside that guard: the claim token/version fences cancellation and lease recovery.
     */
    Run submit(Submission submission);
    /** Trusted durable lookup, including expired requester sessions; does not grant delivery authority. */
    Optional<Run> findByExecutionKey(ImScope scope, String executionKey);
    Run status(ImScope scope, Long runId);
    /** Current full-result source authorization before automatic IM publication; no external I/O. */
    void authorizeResult(io.saasforge.security.SecurityContext context,ImScope scope,Long runId);
    void cancel(ImScope scope, ImExecutionIdentity identity, Long runId);
    record Submission(ImScope scope, Long conversationId, Long messageId, Long senderId,
                      ImExecutionIdentity identity, Long definitionId, String alias, Long threadId,
                      String executionKey, ImContent content, Long dispatchId, String claimToken, long claimVersion) { }
    record Run(Long threadId, Long runId, ImAgentState state, String resultKey, ImContent output, String failureCode) {
        public Run(Long threadId, Long runId, ImAgentState state, String resultKey, ImContent output) {
            this(threadId, runId, state, resultKey, output, null);
        }
        public Run {
            if (failureCode != null) { ImRules.text(failureCode, 128); }
            ImRules.id(threadId); ImRules.id(runId); java.util.Objects.requireNonNull(state);
            if (output != null) {
                ImRules.require(state.terminal(), "IM_NONTERMINAL_OUTPUT");
                ImRules.text(resultKey, 128);
            }
        }
    }
}
