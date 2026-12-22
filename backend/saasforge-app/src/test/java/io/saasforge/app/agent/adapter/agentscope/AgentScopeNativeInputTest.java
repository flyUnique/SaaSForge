package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.saasforge.agent.application.runtime.AgentMessageSourceValidator;
import io.saasforge.agent.application.runtime.AgentNativeInputService;
import io.saasforge.agent.application.runtime.AgentRunHostService;
import io.saasforge.agent.core.context.AgentContextItem;
import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.context.AgentContextSupplementPort;
import io.saasforge.agent.port.context.AgentContextSupplementRequest;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.List;

class AgentScopeNativeInputTest extends AgentScopeHostFixture {
    @Test
    void contextPreparationIsPersistedSeparatelyFromModelCallsAndNeverUsesCheckpoints() {
        var original = invocation(5);
        ready(original);
        var running = host(original).start(host(original).admit(command(original, 1)).invocation());
        var captured =
                new java.util.concurrent.atomic.AtomicReference<AgentContextSupplementRequest>();
        AgentContextSupplementPort supplement =
                new AgentContextSupplementPort() {
                    public java.util.List<io.saasforge.agent.core.context.AgentSourceReference> sourceDependencies(
                            io.saasforge.agent.port.context.AgentContextSupplementRequest request) {
                        return java.util.List.of();
                    }
                    public void retain(io.saasforge.agent.core.scope.AgentRuntimeScope scope,
                            Long runId, Long stepId, io.saasforge.security.SecurityContext context,
                            java.util.List<io.saasforge.ai.port.AiMessage> messages) {
                        // This fixture contributes no authorized external sources.
                    }
                    public List<AgentContextItem> supplement(
                            AgentContextSupplementRequest request) {
                        assertThat(
                                        org.springframework.transaction.support
                                                .TransactionSynchronizationManager
                                                .isActualTransactionActive())
                                .isFalse();
                        captured.set(request);
                        return List.of();
                    }
                };
        var prepared = inputs(original, List.of(supplement)).prepare(running);
        assertThat(prepared.input()).isNotBlank();
        var observation =
                steps.findById(original.run().scope(), captured.get().modelObservationId()).orElseThrow();
        assertThat(observation.type().name()).isEqualTo("CONTEXT");
        assertThat(observation.status().name()).isEqualTo("SUCCEEDED");
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from information_schema.tables where"
                                    + " table_schema='public' and table_name='agent_checkpoint'",
                                Integer.class))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from ai_invocation where biz_id=?",
                                Integer.class,
                                original.run().id().toString()))
                .isZero();
        sources.requireAccessible(
                original.securityContext(), AgentRunHostService.key(original.run()));
        jdbc.update(
                "update agent_message set"
                    + " content_retention_expires_at=clock_timestamp(),content_redacted_at=clock_timestamp(),content_payload=null"
                    + " where id=?",
                original.run().inputMessageId());
        assertThatThrownBy(
                        () ->
                                sources.requireAccessible(
                                        original.securityContext(),
                                        AgentRunHostService.key(original.run())))
                .hasMessageContaining("AGENT_SESSION_SOURCE_UNAVAILABLE");
    }

    @Test
    void inputSourceCannotCrossAppOrThreadEvenForTheSameRequester() {
        var first = invocation(5);
        var second = invocation(5);
        var message =
                messages.findById(first.run().scope(), first.run().inputMessageId()).orElseThrow();
        var reference =
                new AgentSourceReference(
                        "AGENT_MESSAGE",
                        message.id(),
                        message.contentFingerprint().digest(),
                        message.retentionExpiresAt());
        var validator = new AgentMessageSourceValidator(messages, Clock.systemUTC());
        validator.requireAccessible(
                first.securityContext(), AgentRunHostService.key(first.run()), reference);
        assertThatThrownBy(
                        () ->
                                validator.requireAccessible(
                                        second.securityContext(),
                                        AgentRunHostService.key(second.run()),
                                        reference))
                .hasMessageContaining("AGENT_SESSION_SOURCE_UNAVAILABLE");
    }

    private AgentNativeInputService inputs(
            AgentScopeInvocation original, List<AgentContextSupplementPort> supplements) {
        return new AgentNativeInputService(
                runs,
                messages,
                steps,
                leases,
                sources,
                snapshot -> original.securityContext(),
                payloadCodec,
                supplements,
                IDS::incrementAndGet,
                Clock.systemUTC(),
                262144);
    }
}
