package io.saasforge.agent.application.thread;

import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentThread;

import java.util.List;
import java.util.function.ToIntFunction;

/** The repository returns the latest rows in chronological order, with any lookahead first. */
record AgentMessageWindow<T>(List<T> items, Long nextBeforeSequenceExclusive) {

    static long before(AgentThread thread, long requested) {
        AgentContracts.requireNonNegative(requested, "beforeSequence");
        long upperBound = (long) thread.lastMessageSequence() + 1;
        return requested == 0 ? upperBound : Math.min(requested, upperBound);
    }

    static <T> AgentMessageWindow<T> latest(List<T> rows, int limit, ToIntFunction<T> sequence) {
        int start = rows.size() - limit;
        if (start <= 0) {
            return new AgentMessageWindow<>(List.copyOf(rows), null);
        }
        List<T> page = List.copyOf(rows.subList(start, rows.size()));
        return new AgentMessageWindow<>(page, (long) sequence.applyAsInt(page.getFirst()));
    }
}
