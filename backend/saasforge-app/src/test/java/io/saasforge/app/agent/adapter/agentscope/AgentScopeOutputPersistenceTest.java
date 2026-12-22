package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.saasforge.agent.adapter.agentscope.context.AgentScopeSourceGuard;
import io.saasforge.agent.adapter.agentscope.stream.ScopedAgentOutputEventSink;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentNativeOutputMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.MybatisAgentOutputEventProjection;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentSessionSourceMapper;
import io.saasforge.agent.adapter.persistence.mybatis.session.MybatisAgentSessionSourcePolicy;
import io.saasforge.agent.core.run.AgentOutputEvent;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import reactor.core.publisher.Flux;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

class AgentScopeOutputPersistenceTest extends AgentScopeRuntimeFixture {
    @Autowired AgentSessionSourceMapper sourceRows;
    @Autowired AgentNativeOutputMapper outputRows;
    @Autowired AgentRunEventRepository eventRows;

    @Test
    void storedAnswerIsIdempotentAndCurrentReaderCanReplayButStaleAttemptCannotPublish() {
        var invocation = invocation(5);
        assertThat(
                        runs.updateIfVersionMatches(
                                invocation
                                        .run()
                                        .start(
                                                invocation.run().asyncJobId(),
                                                java.time.Instant.now()),
                                invocation.run().versionNo()))
                .isTrue();
        var sources =
                new MybatisAgentSessionSourcePolicy(
                        sourceRows,
                        leases,
                        List.of(),
                        new TransactionTemplate(transactionManager),
                        IDS::incrementAndGet,
                        Clock.systemUTC());
        var guard =
                new AgentScopeSourceGuard(
                        invocation, sources, ignored -> invocation.securityContext());
        var sink =
                new ScopedAgentOutputEventSink(
                        invocation,
                        guard,
                        leases,
                        outputRows,
                        runs,
                        eventRows,
                        payloadCodec,
                        IDS::incrementAndGet,
                        Clock.systemUTC());
        var first = answer(invocation, "private-final-marker");
        sink.append(invocation.run().scope(), first);
        sink.append(invocation.run().scope(), first);
        assertThat(eventRows.listAfter(invocation.run().scope(), invocation.run().id(), 0, 100))
                .hasSize(1);
        var row =
                eventRows
                        .listAfter(invocation.run().scope(), invocation.run().id(), 0, 100)
                        .getFirst();
        assertThat(row.safePayload().path("body").asText()).isEqualTo("private-final-marker");
        assertThat(row.safePayload().path("bodyDigest").asText()).hasSize(64);
        var reader = new MybatisAgentOutputEventProjection(sources, payloadCodec, Clock.systemUTC());
        assertThat(
                        reader.project(invocation.securityContext(), invocation.run(), row)
                                .safePayload()
                                .path("text")
                                .asText())
                .isEqualTo("private-final-marker");
        answer(invocation, "newer-answer");
        assertThatThrownBy(
                        () ->
                                sink.append(
                                        invocation.run().scope(),
                                        new AgentOutputEvent(
                                                first.runId(),
                                                first.observationId(),
                                                first.attemptId(),
                                                2,
                                                first.kind(),
                                                "late-marker")))
                .hasMessageContaining("AGENT_OUTPUT_ATTEMPT_STALE");
        jdbc.update(
                "update agent_run set"
                    + " status='CANCELLED',terminal_at=now(),terminal_reason_code='TEST_CANCELLED'"
                    + " where id=?",
                invocation.run().id());
        assertThatThrownBy(() -> sink.append(invocation.run().scope(), first))
                .isInstanceOf(RuntimeException.class);
        assertThat(eventRows.listAfter(invocation.run().scope(), invocation.run().id(), 0, 100))
                .hasSize(1);
    }

    private AgentOutputEvent answer(AgentScopeInvocation invocation, String text) {
        var model =
                new Model() {
                    public String getModelName() {
                        return "fixture-model";
                    }

                    public Flux<ChatResponse> stream(
                            List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                        return Flux.just(
                                ChatResponse.builder()
                                        .content(List.of(TextBlock.builder().text(text).build()))
                                        .usage(new ChatUsage(3, 2, 5))
                                        .build());
                    }
                };
        governed(invocation, model).stream(
                        List.of(
                                Msg.builder()
                                        .role(MsgRole.USER)
                                        .content(
                                                List.of(TextBlock.builder().text("answer").build()))
                                        .build()),
                        List.of(),
                        null)
                .blockLast(Duration.ofSeconds(5));
        return jdbc.queryForObject(
                "select s.id,i.id as invocation,i.attempt_count from agent_run_step s join"
                    + " ai_invocation i on i.tenant_id=s.tenant_id and"
                    + " i.source_app_id=s.source_app_id and i.idempotency_key=s.idempotency_key"
                    + " where s.run_id=? order by s.step_no desc limit 1",
                (row, n) ->
                        new AgentOutputEvent(
                                invocation.run().id(),
                                row.getLong("id"),
                                row.getLong("invocation") + ":" + row.getInt("attempt_count"),
                                1,
                                AgentOutputEvent.Kind.ANSWER_DELTA,
                                text),
                invocation.run().id());
    }
}
