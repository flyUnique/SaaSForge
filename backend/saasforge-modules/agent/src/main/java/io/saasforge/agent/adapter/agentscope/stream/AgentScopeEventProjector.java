package io.saasforge.agent.adapter.agentscope.stream;

import io.saasforge.agent.core.run.AgentOutputEvent;
import io.saasforge.agent.core.support.AgentContracts;

import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.message.GenerateReason;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/** Consumes typed native events. Only the complete display answer may become provisional output. */
public final class AgentScopeEventProjector {
    private final Long run;
    private final Runnable current;
    private final Consumer<AgentOutputEvent> sink;
    private final java.util.function.Function<String, String> display;
    private final Set<String> emitted = new HashSet<>();

    public AgentScopeEventProjector(Long run, Runnable current, Consumer<AgentOutputEvent> sink) {
        this(run, current, sink, java.util.function.Function.identity());
    }

    public AgentScopeEventProjector(
            Long run,
            Runnable current,
            Consumer<AgentOutputEvent> sink,
            java.util.function.Function<String, String> display) {
        this.display = Objects.requireNonNull(display);
        this.run = AgentContracts.requirePositiveId(run, "run");
        this.current = Objects.requireNonNull(current);
        this.sink = Objects.requireNonNull(sink);
    }

    public synchronized void accept(AgentEvent event, Long observation, String attempt) {
        if (!(event instanceof AgentResultEvent result) || event.getSource() != null) return;
        var message = result.getResult();
        if (message == null
                || message.getRole() != MsgRole.ASSISTANT
                || (message.getGenerateReason() != GenerateReason.MODEL_STOP
                        && message.getGenerateReason() != GenerateReason.STRUCTURED_OUTPUT)
                || message.getContent().stream().anyMatch(ToolUseBlock.class::isInstance)) return;
        String text =
                message.getContent().stream()
                        .filter(TextBlock.class::isInstance)
                        .map(TextBlock.class::cast)
                        .map(TextBlock::getText)
                        .collect(java.util.stream.Collectors.joining("\n"));
        text = display.apply(text);
        if (text.isEmpty()) return;
        current.run();
        String identity = observation + ":" + attempt;
        if (emitted.contains(identity)) return;
        sink.accept(
                new AgentOutputEvent(
                        run, observation, attempt, 1, AgentOutputEvent.Kind.ANSWER_DELTA, text));
        emitted.add(identity);
    }
}
