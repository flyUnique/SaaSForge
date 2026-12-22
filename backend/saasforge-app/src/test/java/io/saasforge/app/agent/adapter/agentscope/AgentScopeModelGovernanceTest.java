package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;

import org.junit.jupiter.api.Test;

import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

class AgentScopeModelGovernanceTest extends AgentScopeRuntimeFixture {
    @org.junit.jupiter.api.io.TempDir java.nio.file.Path hostWorkspace;

    @Test
    void mediaUsesReferenceAuditAndReserveInsteadOfEncodedLength() {
        var invocation = invocation(4);
        var profile = new io.saasforge.ai.core.AiModelProfile("fixture", "fixture-provider", "fixture-model", 64000, 4096,
                java.util.Set.of(io.saasforge.ai.core.AiInputModality.TEXT, io.saasforge.ai.core.AiInputModality.IMAGE),
                4096, 8192);
        var data = java.util.Base64.getEncoder().encodeToString(new byte[200_000]);
        var sent = new java.util.ArrayList<List<Msg>>();
        Model delegate = new Model() {
            public String getModelName() { return "fixture-model"; }
            public Flux<ChatResponse> stream(List<Msg> values, List<ToolSchema> tools, GenerateOptions options) {
                sent.add(values);
                return Flux.just(response(new ChatUsage(5000, 4, 0)));
            }
        };
        String reference = "agent-skill://" + invocation.lease().sessionId() + "/81/" + "a".repeat(64);
        var request = List.of(Msg.builder().role(MsgRole.USER)
                .content(new io.agentscope.core.message.ImageBlock(new io.agentscope.core.message.URLSource(reference))).build());
        var model = governed(invocation, delegate, profile).withMediaResolver(ref ->
                new io.agentscope.core.message.Base64Source("image/png", data));
        assertThat(model.estimateInputTokens(request, List.of(), null)).isLessThan(64000);
        model.stream(request, List.of(), null).blockLast(Duration.ofSeconds(5));
        assertThat(sent).hasSize(1);
        var invocationId = jdbc.queryForObject("select id from ai_invocation where biz_id=?",
                Long.class, invocation.run().id().toString());
        var persisted = invocations.findById(invocation.run().scope().sourceAppId(),
                invocation.run().scope().tenantId(), invocationId).orElseThrow();
        var audit = modelLifecycle.revealRequest(persisted).toString();
        assertThat(audit).contains(reference).doesNotContain(data, "base64");
        assertThat(audit.getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThan(4096);
        assertThat(((io.agentscope.core.message.Base64Source) ((io.agentscope.core.message.ImageBlock)
                sent.getFirst().getFirst().getFirstContentBlock()).getSource()).getData()).isEqualTo(data);
        assertThat(count("ai_invocation", invocation, "status='SUCCEEDED'")).isEqualTo(1);
        assertThat(jdbc.queryForObject("select sum(amount) from agent_usage_ledger where run_id=? and budget_unit='INPUT_TOKEN'",
                Long.class, invocation.run().id())).isEqualTo(5000L);
    }

    @Test
    void mediaReserveExceedingProfileIsRejectedBeforeProviderDispatch() {
        var invocation = invocation(4);
        var profile = new io.saasforge.ai.core.AiModelProfile("fixture", "fixture-provider", "fixture-model", 8000, 4096,
                java.util.Set.of(io.saasforge.ai.core.AiInputModality.TEXT, io.saasforge.ai.core.AiInputModality.IMAGE),
                8000, 8192);
        var dispatches = new AtomicInteger();
        var model = governed(invocation, model(dispatches, () -> Flux.just(response(new ChatUsage(0, 0, 0)))), profile)
                .withMediaResolver(ref -> new io.agentscope.core.message.Base64Source("image/png", "AQID"));
        String reference = "agent-skill://" + invocation.lease().sessionId() + "/81/" + "a".repeat(64);
        var request = List.of(Msg.builder().role(MsgRole.USER)
                .content(new io.agentscope.core.message.ImageBlock(new io.agentscope.core.message.URLSource(reference))).build());
        assertThatThrownBy(() -> model.stream(request, List.of(), null).blockLast(Duration.ofSeconds(5)))
                .hasMessageContaining("AGENT_CONTEXT_LIMIT_EXCEEDED");
        assertThat(dispatches).hasValue(0);
        assertThat(count("ai_invocation", invocation, "1=1")).isZero();
    }

    @Test
    void eachSubscriptionCreatesOneDurableAttemptAndSettlesMeasuredAggregateOnce() {
        var invocation = invocation(4);
        AtomicInteger dispatches = new AtomicInteger();
        var model =
                governed(
                        invocation,
                        model(
                                dispatches,
                                () ->
                                        Flux.just(
                                                response(new ChatUsage(7, 4, 0)),
                                                response(new ChatUsage(7, 4, 0)))));
        var publisher = model.stream(messages(), List.of(), null);
        assertThat(dispatches).hasValue(0);
        assertThat(
                        invocations.countByScope(
                                invocation.run().scope().sourceAppId(),
                                invocation.run().scope().tenantId()))
                .isZero();
        publisher.blockLast(Duration.ofSeconds(5));
        publisher.blockLast(Duration.ofSeconds(5));
        assertThat(dispatches).hasValue(2);
        assertThat(count("ai_invocation", invocation, "status='SUCCEEDED'")).isEqualTo(2);
        assertThat(count("agent_run_step", invocation, "status='SUCCEEDED'")).isEqualTo(2);
        assertThat(
                        jdbc.queryForObject(
                                "select sum(amount) from agent_usage_ledger where run_id=? and"
                                        + " budget_unit='INPUT_TOKEN'",
                                Long.class,
                                invocation.run().id()))
                .isEqualTo(14);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from ai_invocation_attempt where tenant_id=? and"
                                        + " source_app_id=?",
                                Long.class,
                                invocation.run().scope().tenantId(),
                                invocation.run().scope().sourceAppId()))
                .isEqualTo(2);
    }

    @Test
    void modelMetricsUseOneCompletedAttemptAndMeasuredAggregateWithoutResponseDoubleCounting() {
        modelMetrics = org.mockito.Mockito.mock(io.saasforge.agent.port.AgentMetrics.class);
        var invocation = invocation(4);
        governed(
                        invocation,
                        model(
                                new AtomicInteger(),
                                () ->
                                        Flux.just(
                                                response(new ChatUsage(7, 4, 0)),
                                                response(new ChatUsage(7, 4, 0)))))
                .stream(messages(), List.of(), null)
                .blockLast(Duration.ofSeconds(5));
        org.mockito.Mockito.verify(modelMetrics)
                .recordModelTurn(
                        org.mockito.ArgumentMatchers.eq("fixture-provider"),
                        org.mockito.ArgumentMatchers.eq("success"),
                        org.mockito.ArgumentMatchers.eq(7L),
                        org.mockito.ArgumentMatchers.eq(4L),
                        org.mockito.ArgumentMatchers.any(Duration.class));
        org.mockito.Mockito.verifyNoMoreInteractions(modelMetrics);
    }

    @Test
    void measuredUsageIsDurableBeforeCompletionWithoutAnyImOutput() {
        var invocation = invocation(4);
        var subscription =
                governed(
                                invocation,
                                model(
                                        new AtomicInteger(),
                                        () ->
                                                Flux.concat(
                                                        Flux.just(response(new ChatUsage(7, 4, 0))),
                                                        Flux.never())))
                        .stream(messages(), List.of(), null)
                        .subscribe();
        try {
            assertThat(
                            jdbc.queryForObject(
                                    "select result_summary_payload::text from ai_invocation where"
                                        + " biz_id=?",
                                    String.class,
                                    invocation.run().id().toString()))
                    .contains("\"promptTokens\": 7", "usageAttemptNo");
            assertThat(
                            count(
                                    "agent_budget_reservation",
                                    invocation,
                                    "status='UNCERTAIN' and budget_unit='INPUT_TOKEN'"))
                    .isEqualTo(1);
            assertThat(
                            jdbc.queryForObject(
                                    "select count(*) from im_stream_attempt where run_id=?",
                                    Integer.class,
                                    invocation.run().id()))
                    .isZero();
            var recovery =
                    new io.saasforge.agent.adapter.persistence.runtime
                            .AgentModelUsageReconciliation(
                            jdbc,
                            new tools.jackson.databind.json.JsonMapper(),
                            modelGovernance);
            recovery.reconcile(100);
            recovery.reconcile(100);
            assertThat(
                            jdbc.queryForObject(
                                    "select sum(amount) from agent_usage_ledger where run_id=? and"
                                        + " budget_unit='INPUT_TOKEN'",
                                    Long.class,
                                    invocation.run().id()))
                    .isEqualTo(7L);
            assertThat(
                            count(
                                    "agent_budget_reservation",
                                    invocation,
                                    "status='SETTLED' and budget_unit='INPUT_TOKEN'"))
                    .isEqualTo(1);
        } finally {
            subscription.dispose();
        }
    }

    @Test
    void cancellationReachesActualSubscriptionAndKeepsUnmeasuredTokensUncertain() {
        var invocation = invocation(4);
        AtomicInteger dispatches = new AtomicInteger();
        AtomicBoolean cancelled = new AtomicBoolean();
        var publisher =
                governed(
                        invocation,
                        model(
                                dispatches,
                                () ->
                                        Flux.<ChatResponse>never()
                                                .doOnCancel(() -> cancelled.set(true))))
                        .stream(messages(), List.of(), null);
        var subscription = publisher.subscribe();
        subscription.dispose();
        assertThat(cancelled).isTrue();
        assertThat(dispatches).hasValue(1);
        assertThat(
                        count(
                                "ai_invocation",
                                invocation,
                                "status='FAILED' and provider_error_code='AGENT_MODEL_CANCELLED'"))
                .isEqualTo(1);
        assertThat(
                        count(
                                "agent_budget_reservation",
                                invocation,
                                "status='UNCERTAIN' and budget_unit in"
                                        + " ('INPUT_TOKEN','OUTPUT_TOKEN')"))
                .isEqualTo(2);
        assertThat(
                        count(
                                "agent_usage_ledger",
                                invocation,
                                "budget_unit in ('INPUT_TOKEN','OUTPUT_TOKEN')"))
                .isZero();
    }

    @Test
    void absentUsageOnSuccessIsNotChargedAsZeroButMeasuredZeroCanSettle() {
        var unknown = invocation(4);
        governed(unknown, model(new AtomicInteger(), () -> Flux.just(response(null)))).stream(
                        messages(), List.of(), null)
                .blockLast(Duration.ofSeconds(5));
        assertThat(
                        count(
                                "agent_budget_reservation",
                                unknown,
                                "status='UNCERTAIN' and budget_unit in"
                                        + " ('INPUT_TOKEN','OUTPUT_TOKEN')"))
                .isEqualTo(2);
        var zero = invocation(4);
        governed(
                        zero,
                        model(
                                new AtomicInteger(),
                                () -> Flux.just(response(new ChatUsage(0, 0, 0)))))
                .stream(messages(), List.of(), null)
                .blockLast(Duration.ofSeconds(5));
        assertThat(
                        count(
                                "agent_budget_reservation",
                                zero,
                                "status='SETTLED' and consumed_amount=0 and budget_unit in"
                                        + " ('INPUT_TOKEN','OUTPUT_TOKEN')"))
                .isEqualTo(2);
    }

    @Test
    void budgetFailureAndRevokedLeasePreventAnyProviderDispatch() {
        var invocation = invocation(1);
        AtomicInteger dispatches = new AtomicInteger();
        var model =
                governed(
                        invocation,
                        model(dispatches, () -> Flux.just(response(new ChatUsage(1, 1, 0)))));
        model.stream(messages(), List.of(), null).blockLast(Duration.ofSeconds(5));
        assertThatThrownBy(
                        () ->
                                model.stream(messages(), List.of(), null)
                                        .blockLast(Duration.ofSeconds(5)))
                .hasMessage("AGENT_USAGE_LIMIT_EXCEEDED");
        assertThat(dispatches).hasValue(1);
        assertThat(count("ai_invocation", invocation, "1=1")).isEqualTo(1);
        expire(invocation.lease());
        assertThatThrownBy(
                        () ->
                                model.stream(messages(), List.of(), null)
                                        .blockLast(Duration.ofSeconds(5)))
                .hasMessage("AGENT_SESSION_CONFLICT");
        assertThat(dispatches).hasValue(1);
    }

    @Test
    void providerFailureDoesNotReleaseUnknownTokenReservationOrExposeProviderText() {
        var invocation = invocation(4);
        AtomicInteger dispatches = new AtomicInteger();
        var model =
                governed(
                        invocation,
                        model(
                                dispatches,
                                () ->
                                        Flux.error(
                                                new IllegalStateException(
                                                        "provider-secret-marker"))));
        assertThatThrownBy(
                        () ->
                                model.stream(messages(), List.of(), null)
                                        .blockLast(Duration.ofSeconds(5)))
                .hasMessage("AGENT_MODEL_PROVIDER_FAILURE");
        assertThat(count("ai_invocation", invocation, "status='FAILED'")).isEqualTo(1);
        assertThat(
                        count(
                                "agent_budget_reservation",
                                invocation,
                                "status='UNCERTAIN' and budget_unit in"
                                        + " ('INPUT_TOKEN','OUTPUT_TOKEN')"))
                .isEqualTo(2);
    }

    @Test
    void actualHarnessCompactionUsesTheSameAdmissionAndCannotExceedTurnBudget() throws Exception {
        var server =
                com.sun.net.httpserver.HttpServer.create(
                        new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger requests = new AtomicInteger();
        server.createContext(
                "/v1/chat/completions",
                exchange -> {
                    requests.incrementAndGet();
                    exchange.getRequestBody().readAllBytes();
                    byte[] body =
                            ("{\"id\":\"r\",\"choices\":[{\"index\":0,\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":\"safe"
                                 + " answer\"}}],"
                                 + "\"usage\":{\"prompt_tokens\":7,\"completion_tokens\":4,\"total_tokens\":11}}")
                                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
        server.start();
        try {
            for (int turns : List.of(4, 1)) {
                int before = requests.get();
                var invocation = invocation(turns);
                var nativeModel =
                        io.agentscope.extensions.model.openai.OpenAIChatModel.builder()
                                .apiKey("fixture")
                                .baseUrl(
                                        "http://127.0.0.1:" + server.getAddress().getPort() + "/v1")
                                .modelName("fixture-model")
                                .stream(false)
                                .formatter(
                                        new io.saasforge.agent.adapter.agentscope.model
                                                .AgentScopeOpenAiFormatter())
                                .httpTransport(
                                        io.agentscope.core.model.transport.JdkHttpTransport
                                                .builder()
                                                .build())
                                .build();
                var governed = governed(invocation, nativeModel);
                var lease = invocation.lease();
                var config =
                        new io.saasforge.agent.adapter.agentscope.AgentScopeHarnessConfiguration(
                                "test",
                                "Answer.",
                                governed,
                                new io.agentscope.core.tool.Toolkit(),
                                store(lease),
                                new io.agentscope.harness.agent.filesystem.remote.RemoteFilesystem(
                                        workspace(lease), List.of("workspace")),
                                hostWorkspace,
                                4,
                                3,
                                1);
                var rc =
                        io.agentscope.core.agent.RuntimeContext.builder()
                                .userId(lease.key().userKey())
                                .sessionId(lease.key().sessionKey())
                                .build();
                try (var harness =
                        new io.saasforge.agent.adapter.agentscope.AgentScopeHarnessFactory()
                                .create(config)) {
                    harness.call("first message", rc).block(Duration.ofSeconds(10));
                    if (turns == 1) {
                        assertThatThrownBy(
                                        () ->
                                                harness.call("second message", rc)
                                                        .block(Duration.ofSeconds(10)))
                                .hasMessageContaining("AGENT_USAGE_LIMIT_EXCEEDED");
                    } else {
                        harness.call("second message", rc).block(Duration.ofSeconds(10));
                        try (var files = java.nio.file.Files.walk(hostWorkspace)) {
                            assertThat(files.filter(java.nio.file.Files::isRegularFile).toList())
                                    .isEmpty();
                        }
                        assertThat(
                                        count(
                                                "ai_invocation",
                                                invocation,
                                                "result_summary_payload::jsonb->>'purpose'='COMPACTION'"))
                                .isGreaterThanOrEqualTo(1);
                    }
                }
                assertThat(count("ai_invocation", invocation, "1=1"))
                        .isEqualTo(requests.get() - before);
                assertThat(requests.get() - before).isEqualTo(turns == 1 ? 1 : 3);
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void timeoutIsAnAbsoluteCallDeadlineEvenWhileResponsesKeepArriving() throws Exception {
        var invocation = invocation(4, 1000);
        var cancelled = new java.util.concurrent.CountDownLatch(1);
        var delegate =
                model(
                        new AtomicInteger(),
                        () ->
                                Flux.interval(Duration.ofMillis(20))
                                        .map(i -> response(null))
                                        .doOnCancel(cancelled::countDown));
        assertThatThrownBy(
                        () ->
                                governed(invocation, delegate).stream(messages(), List.of(), null)
                                        .blockLast(Duration.ofSeconds(2)))
                .hasMessage("AGENT_MODEL_TIMEOUT");
        assertThat(cancelled.await(1, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(
                        count(
                                "ai_invocation",
                                invocation,
                                "status='FAILED' and provider_error_code='AGENT_MODEL_TIMEOUT'"))
                .isEqualTo(1);
    }

    @Test
    void revocationIsCheckedAtEverySubscriptionAndKnownFailedAttemptsCanRetryIndependently() {
        var invocation = invocation(4);
        AtomicInteger dispatches = new AtomicInteger();
        var allowed = new AtomicBoolean(true);
        var delegate =
                model(
                        dispatches,
                        () ->
                                dispatches.get() == 1
                                        ? Flux.concat(
                                                Flux.just(response(new ChatUsage(7, 4, 0))),
                                                Flux.error(new IllegalStateException("private")))
                                        : Flux.just(response(new ChatUsage(2, 1, 0))));
        var governed =
                governed(
                        invocation,
                        delegate,
                        snapshot -> {
                            if (!allowed.get()) throw new SecurityException("SESSION_REVOKED");
                            return invocation.securityContext();
                        });
        assertThatThrownBy(
                        () ->
                                governed.stream(messages(), List.of(), null)
                                        .blockLast(Duration.ofSeconds(5)))
                .hasMessage("AGENT_MODEL_PROVIDER_FAILURE");
        governed.stream(messages(), List.of(), null).blockLast(Duration.ofSeconds(5));
        allowed.set(false);
        assertThatThrownBy(
                        () ->
                                governed.stream(messages(), List.of(), null)
                                        .blockLast(Duration.ofSeconds(5)))
                .hasMessage("SESSION_REVOKED");
        assertThat(dispatches).hasValue(2);
        assertThat(count("ai_invocation", invocation, "1=1")).isEqualTo(2);
        assertThat(count("agent_budget_reservation", invocation, "status='UNCERTAIN'")).isZero();
    }

    @Test
    void retiredReleaseCannotOpenAnotherNativeAttempt() {
        var invocation = invocation(4);
        var dispatched = new AtomicInteger();
        var model =
                governed(
                        invocation,
                        model(dispatched, () -> Flux.just(response(new ChatUsage(1, 1, 0)))));
        model.stream(messages(), List.of(), null).blockLast(Duration.ofSeconds(5));
        jdbc.update(
                "update agent_release set status='RETIRED',retired_by=9001,retired_at=now(),version_no=version_no+1 where"
                        + " id=?",
                invocation.run().agentReleaseId());
        assertThatThrownBy(
                        () ->
                                model.stream(messages(), List.of(), null)
                                        .blockLast(Duration.ofSeconds(5)))
                .hasMessage("AGENT_RELEASE_NOT_EXECUTABLE");
        assertThat(dispatched).hasValue(1);
        assertThat(count("ai_invocation", invocation, "1=1")).isEqualTo(1);
    }

    @Test
    void disabledDirectoryStillBlocksAnActiveReleaseBeforeReservingOrDispatching() {
        var invocation = invocation(4);
        var dispatched = new AtomicInteger();
        var model = governed(invocation, model(dispatched, () -> Flux.just(response(new ChatUsage(1, 1, 0)))));
        assertThat(jdbc.update("""
                update agent_definition d
                   set status='DISABLED', updated_by=9001, updated_at=now(), version_no=d.version_no+1
                  from agent_release r
                 where d.app_id=? and d.tenant_id is null and d.status='ACTIVE'
                   and r.app_id=d.app_id and r.tenant_id is null and r.definition_id=d.id
                   and r.id=? and r.status='ACTIVE'
                """, invocation.run().scope().sourceAppId(), invocation.run().agentReleaseId())).isEqualTo(1);

        assertThatThrownBy(() -> model.stream(messages(), List.of(), null).blockLast(Duration.ofSeconds(5)))
                .hasMessage("AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE");
        assertThat(dispatched).hasValue(0);
        assertThat(count("agent_run_step", invocation, "1=1")).isZero();
        assertThat(count("agent_budget_reservation", invocation, "1=1")).isZero();
        assertThat(count("ai_invocation", invocation, "1=1")).isZero();
    }

    @Test
    void requestedOptionsCannotOverrideTrustedRouteCredentialsOrRetryLimits() {
        var invocation = invocation(4);
        var observed = new java.util.concurrent.atomic.AtomicReference<GenerateOptions>();
        Model delegate =
                new Model() {
                    public String getModelName() {
                        return "fixture-model";
                    }

                    public Flux<ChatResponse> stream(
                            List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                        observed.set(options);
                        return Flux.just(response(new ChatUsage(1, 1, 0)));
                    }
                };
        var requested =
                GenerateOptions.builder()
                        .apiKey("untrusted")
                        .baseUrl("http://untrusted.invalid")
                        .modelName("other-model")
                        .additionalHeaders(Map.of("Authorization", "untrusted"))
                        .additionalBodyParams(Map.of("model", "other-model"))
                        .maxTokens(Integer.MAX_VALUE)
                        .executionConfig(
                                io.agentscope.core.model.ExecutionConfig.builder()
                                        .maxAttempts(9)
                                        .build())
                        .build();
        governed(invocation, delegate).stream(messages(), List.of(), requested)
                .blockLast(Duration.ofSeconds(5));
        var actual = observed.get();
        assertThat(actual.getApiKey()).isNull();
        assertThat(actual.getBaseUrl()).isNull();
        assertThat(actual.getModelName()).isNull();
        assertThat(actual.getAdditionalHeaders()).isEmpty();
        assertThat(actual.getAdditionalBodyParams()).isEmpty();
        assertThat(actual.getExecutionConfig().getMaxAttempts()).isEqualTo(1);
        assertThat(actual.getMaxTokens()).isEqualTo(4096);
    }

    private static Model model(AtomicInteger calls, Supplier<Flux<ChatResponse>> responses) {
        return new Model() {
            public String getModelName() {
                return "fixture-model";
            }

            public Flux<ChatResponse> stream(
                    List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                calls.incrementAndGet();
                return responses.get();
            }
        };
    }

    private static ChatResponse response(ChatUsage usage) {
        return new ChatResponse(
                "fixture-response",
                List.of(TextBlock.builder().text("answer").build()),
                usage,
                Map.of(),
                "stop");
    }

    private static List<Msg> messages() {
        return List.of(
                Msg.builder()
                        .role(MsgRole.USER)
                        .content(TextBlock.builder().text("request-marker").build())
                        .build());
    }
}
