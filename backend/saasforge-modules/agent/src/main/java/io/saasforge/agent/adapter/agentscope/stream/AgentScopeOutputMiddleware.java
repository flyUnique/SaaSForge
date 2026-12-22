package io.saasforge.agent.adapter.agentscope.stream;

import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentNativeOutputMapper;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.core.session.AgentScopeInvocation;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;

import reactor.core.publisher.Flux;

import java.util.function.Function;

/** Persists typed provisional output while the host still owns the native subscription. */
public final class AgentScopeOutputMiddleware implements MiddlewareBase {
    private final AgentScopeInvocation invocation;
    private final AgentNativeOutputMapper receipts;
    private final AgentScopeEventProjector projector;

    public AgentScopeOutputMiddleware(
            AgentScopeInvocation invocation,
            AgentNativeOutputMapper receipts,
            AgentScopeEventProjector projector) {
        this.invocation = invocation;
        this.receipts = receipts;
        this.projector = projector;
    }

    @Override
    public Flux<AgentEvent> onAgent(
            Agent agent,
            RuntimeContext context,
            AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        return next.apply(input)
                .doOnNext(
                        event -> {
                            if (!(event instanceof AgentResultEvent) || event.getSource() != null)
                                return;
                            var receipt =
                                    receipts.latest(
                                            invocation.run().scope(), invocation.run().id());
                            if (receipt == null)
                                throw new AgentRuntimePolicyException(
                                        "AGENT_NATIVE_OBSERVATION_MISSING");
                            projector.accept(event, receipt.observationId(), receipt.attemptId());
                        });
    }
}
