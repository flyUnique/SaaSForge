package io.saasforge.agent.adapter.agentscope.context;

import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.context.AgentContextSupplementPort;
import io.saasforge.agent.port.context.AgentContextSupplementRequest;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.ai.port.AiMessage;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;

import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** Injects only authorized new sources. SDK owns all history and compaction. */
public final class AgentScopeContextMiddleware implements MiddlewareBase {
    private final AgentScopeInvocation invocation;
    private final AgentSessionSourcePolicy sources;
    private final Runnable guard;
    private final List<AgentContextSupplementPort> supplements;
    private final AgentContextSupplementRequest request;

    public AgentScopeContextMiddleware(
            AgentScopeInvocation invocation,
            AgentSessionSourcePolicy sources,
            Runnable guard,
            List<AgentContextSupplementPort> supplements,
            AgentContextSupplementRequest request) {
        this.invocation = Objects.requireNonNull(invocation);
        this.sources = Objects.requireNonNull(sources);
        this.guard = Objects.requireNonNull(guard);
        this.supplements = List.copyOf(supplements);
        this.request = request;
        if (request != null
                && (!request.runId().equals(invocation.run().id())
                        || !request.scope().equals(invocation.run().scope())
                        || !request.threadId().equals(invocation.run().threadId())
                        || !request.releaseId().equals(invocation.run().agentReleaseId())))
            throw new IllegalArgumentException("AGENT_CONTEXT_SCOPE_MISMATCH");
    }

    @Override
    public int order() {
        return Integer.MAX_VALUE;
    }

    @Override
    public Flux<AgentEvent> onAgent(
            Agent agent,
            RuntimeContext runtime,
            AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        return Flux.defer(
                () -> {
                    guard.run();
                    var messages = new ArrayList<Msg>();
                    long bytes = 0;
                    if (request != null && !input.msgs().isEmpty())
                        for (var supplement : supplements) {
                            var items = List.copyOf(supplement.supplement(request));
                            bytes +=
                                    items.stream()
                                            .mapToLong(
                                                    item ->
                                                            item.content()
                                                                    .getBytes(
                                                                            java.nio.charset
                                                                                    .StandardCharsets
                                                                                    .UTF_8)
                                                                    .length)
                                            .sum();
                            if (bytes > request.maxBytes())
                                throw new io.saasforge.agent.application.runtime
                                        .AgentRuntimePolicyException("AGENT_CONTEXT_TOO_LARGE");
                            var provider =
                                    items.stream()
                                            .map(item -> AiMessage.userText(item.content()))
                                            .toList();
                            supplement.retain(
                                    request.scope(),
                                    request.runId(),
                                    request.modelObservationId(),
                                    request.context(),
                                    provider);
                            var dependencies = supplement.sourceDependencies(request);
                            if (!items.isEmpty() && dependencies.isEmpty())
                                throw new io.saasforge.agent.application.runtime
                                        .AgentRuntimePolicyException(
                                        "AGENT_CONTEXT_LINEAGE_REQUIRED");
                            sources.register(invocation, dependencies);
                            items.forEach(
                                    item ->
                                            messages.add(
                                                    Msg.builder()
                                                            .role(MsgRole.USER)
                                                            .content(
                                                                    List.of(
                                                                            TextBlock.builder()
                                                                                    .text(
                                                                                            item
                                                                                                    .content())
                                                                                    .build()))
                                                            .build()));
                        }
                    messages.addAll(input.msgs());
                    guard.run();
                    return next.apply(new AgentInput(List.copyOf(messages)));
                });
    }

    @Override
    public Flux<AgentEvent> onActing(
            Agent agent,
            RuntimeContext runtime,
            ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next) {
        return Flux.defer(
                () -> {
                    guard.run();
                    return next.apply(input);
                });
    }
}
