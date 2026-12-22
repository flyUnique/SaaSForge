package io.saasforge.agent.adapter.agentscope.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.session.AgentSessionLease;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiModelProfile;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.URLSource;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

class GovernedAgentScopeMediaTest {
    @Test
    void eachSubscriptionReauthorizesAndHydratesButObservationRetainsOnlyReferences() {
        var order = new ArrayList<String>();
        var audited = new ArrayList<List<Msg>>();
        var sent = new ArrayList<List<Msg>>();
        var model = governed(order, audited, sent).withInputProfile(profile())
                .withMediaResolver(ref -> {
                    order.add("resolve");
                    return new Base64Source("image/png", "AQID");
                });
        var original = List.of(Msg.builder().role(MsgRole.TOOL).content(ToolResultBlock.of("call", "load_skill",
                List.of(new ImageBlock(new URLSource("agent-skill://71/81/" + "a".repeat(64)))))).build());
        var publisher = model.withPurpose(AgentScopeModelPurpose.COMPACTION).withSourceGuard(() -> order.add("guard"))
                .stream(original, List.of(), null);
        assertThat(order).isEmpty();
        publisher.blockLast(Duration.ofSeconds(5));
        publisher.blockLast(Duration.ofSeconds(5));
        assertThat(order).containsExactly("guard", "resolve", "guard", "observation", "dispatch",
                "guard", "resolve", "guard", "observation", "dispatch");
        assertThat(audited).hasSize(2);
        assertThat(sent).hasSize(2);
        for (var request : audited) assertThat(source(request)).isInstanceOf(URLSource.class);
        for (var request : sent) assertThat(source(request)).isInstanceOf(Base64Source.class);
        assertThat(source(original)).isInstanceOf(URLSource.class);
    }

    @Test
    void textOnlyModelFailsBeforeResolverObservationAndDispatch() {
        var order = new ArrayList<String>();
        var model = governed(order, new ArrayList<>(), new ArrayList<>()).withMediaResolver(ref -> {
            order.add("resolve"); return new Base64Source("image/png", "AQID");
        });
        assertThatThrownBy(() -> model.stream(List.of(Msg.builder().role(MsgRole.USER)
                        .content(new ImageBlock(new URLSource("agent-skill://71/81/" + "a".repeat(64)))).build()),
                List.of(), null).blockLast(Duration.ofSeconds(5)))
                .hasMessageContaining("AGENT_MODEL_INPUT_MODALITY_UNSUPPORTED");
        assertThat(order).isEmpty();
    }

    private static io.agentscope.core.message.Source source(List<Msg> messages) {
        return ((ImageBlock) ((ToolResultBlock) messages.getFirst().getFirstContentBlock()).getOutput().getFirst()).getSource();
    }

    private static AiModelProfile profile() {
        return new AiModelProfile("p", "provider", "model", 64000, 4096,
                Set.of(AiInputModality.TEXT, AiInputModality.IMAGE), 4096, 8192);
    }

    private static GovernedAgentScopeModel governed(List<String> order, List<List<Msg>> audited, List<List<Msg>> sent) {
        var invocation = mock(AgentScopeInvocation.class);
        var run = mock(AgentRun.class);
        var lease = mock(AgentSessionLease.class);
        when(invocation.run()).thenReturn(run);
        when(invocation.lease()).thenReturn(lease);
        when(run.id()).thenReturn(1L);
        when(run.deadlineAt()).thenReturn(Instant.now().plusSeconds(30));
        when(lease.sessionId()).thenReturn(71L);
        var leases = mock(AgentSessionLeaseRepository.class);
        when(leases.withActiveLease(any(), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
        var observations = mock(AgentScopeModelObservation.Factory.class);
        when(observations.begin(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            assertThat((AiModelProfile) call.getArgument(6)).isEqualTo(profile());
            order.add("observation");
            audited.add(call.getArgument(2));
            var observation = mock(AgentScopeModelObservation.class);
            when(observation.observe(any())).thenAnswer(observed -> observed.getArgument(0));
            return observation;
        });
        Model delegate = new Model() {
            public String getModelName() { return "model"; }
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                order.add("dispatch"); sent.add(messages);
                return Flux.just(ChatResponse.builder().content(List.of(TextBlock.builder().text("ok").build())).build());
            }
        };
        var security = mock(AgentCurrentSecurityContextResolver.class);
        when(security.resolve(any())).thenReturn(mock(io.saasforge.security.SecurityContext.class));
        return new GovernedAgentScopeModel(invocation, delegate, observations, leases, security, Clock.systemUTC());
    }
}
