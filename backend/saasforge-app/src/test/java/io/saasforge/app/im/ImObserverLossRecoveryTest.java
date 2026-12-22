package io.saasforge.app.im;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImVisibility;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionOperations;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

@Testcontainers
class ImObserverLossRecoveryTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static final AtomicLong IDS = new AtomicLong(99000000L);
    static Boundary boundary;
    ApplicationContext beans;
    JdbcTemplate jdbc;

    @BeforeEach
    void resetSchemaForEachProviderEndpoint() {
        var source = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var database = new JdbcTemplate(source);
        database.execute("drop schema public cascade");
        database.execute("create schema public");
    }

    @Test
    void nativeAgentFailureRemainsTerminalWithImDisabledWithoutAnotherProviderRequest()
            throws Exception {
        try (var external = new Boundary()) {
            boundary = external;
            var a = start(true);
            var poolA = a.getBean(com.zaxxer.hikari.HikariDataSource.class);
            var acceptorA = ImUnattendedRecoveryTest.acceptor(a);
            io.saasforge.agent.port.execution.AgentExecutionCommand run;
            Long invocation;
            try (a) {
                attach(a);
                assertThat(a.getBean(io.saasforge.ai.port.AiModelProvider.class))
                        .isSameAs(a.getBean("fixtureProvider"));
                assertThat(
                                a.getBeansOfType(
                                        io.saasforge.agent.port.runtime
                                                .AgentProvisionalOutputObserver.class))
                        .hasSize(1);
                var scope = new ImScope(960101L, 960201L);
                var actor = seedActor(scope, IDS.incrementAndGet());
                Long definition = seedRoute(actor);
                var api = a.getBean(io.saasforge.app.im.web.ImApiService.class);
                var channel =
                        api.createChannel(
                                actor,
                                new io.saasforge.app.im.web.ImRequests.CreateChannel(
                                        ImChannelType.NATIVE,
                                        definition.toString(),
                                        "main",
                                        null,
                                        null,
                                        true, null));
                var conversation =
                        api.createConversation(
                                actor,
                                new io.saasforge.app.im.web.ImRequests.CreateConversation(
                                        channel.id().toString()));
                var input =
                        api.send(
                                actor,
                                conversation.id(),
                                new io.saasforge.app.im.web.ImRequests.Send(
                                        "unknown-restart",
                                        ImContent.text("resume safely"),
                                        ImVisibility.RECIPIENT,
                                        null));
                a.getBean(io.saasforge.asynctask.core.AsyncJobWorker.class)
                        .runById(
                                jdbc.queryForObject(
                                        "select current_job_id from im_work_job where work_id=? and"
                                            + " work_kind='DISPATCH'",
                                        Long.class,
                                        input.dispatchId()));
                Long runId =
                        jdbc.queryForObject(
                                "select run_id from im_dispatch where id=?",
                                Long.class,
                                input.dispatchId());
                run =
                        new io.saasforge.agent.port.execution.AgentExecutionCommand(
                                new io.saasforge.agent.core.scope.AgentRuntimeScope(
                                        scope.tenantId(), scope.sourceAppId()),
                                runId,
                                jdbc.queryForObject(
                                        "select async_job_id from agent_run where id=?",
                                        Long.class,
                                        runId),
                                1);
                external.lose = true;
                assertThat(
                                a.getBean(io.saasforge.asynctask.core.AsyncJobWorker.class)
                                        .runById(run.asyncJobId()))
                        .isTrue();
                assertThat(
                                jdbc.queryForObject(
                                        "select status from agent_run where id=?",
                                        String.class,
                                        runId))
                        .isEqualTo("FAILED");
                invocation =
                        jdbc.queryForObject(
                                "select id from ai_invocation where biz_id=? and tenant_id=? and"
                                    + " source_app_id=?",
                                Long.class,
                                runId.toString(),
                                scope.tenantId(),
                                scope.sourceAppId());
                assertThat(
                                jdbc.queryForObject(
                                        "select status from ai_invocation where id=?",
                                        String.class,
                                        invocation))
                        .isEqualTo("FAILED");
                assertThat(
                                jdbc.queryForObject(
                                        "select count(*) from im_stream_attempt where"
                                            + " invocation_id=?",
                                        Long.class,
                                        invocation))
                        .isZero();
                assertThat(
                                jdbc.queryForObject(
                                        "select count(*) from agent_budget_reservation where"
                                            + " run_id=? and status='UNCERTAIN'",
                                        Long.class,
                                        runId))
                        .isPositive();
                assertThat(external.calls.get()).isEqualTo(1);
            }
            assertThat(poolA.isClosed()).isTrue();
            assertThat(acceptorA.isAlive()).isFalse();
            assertThat(POSTGRES.isRunning()).isTrue();
            external.lose = false;
            var b = start(false);
            var poolB = b.getBean(com.zaxxer.hikari.HikariDataSource.class);
            var acceptorB = ImUnattendedRecoveryTest.acceptor(b);
            try (b) {
                attach(b);
                assertThat(
                                b.getBeansOfType(
                                        io.saasforge.agent.port.runtime
                                                .AgentProvisionalOutputObserver.class))
                        .isEmpty();
                assertThat(b.getBeansOfType(io.saasforge.app.im.web.ImApiService.class)).isEmpty();
                assertThat(
                                b.getBean(
                                                io.saasforge.agent.port.execution
                                                        .AgentExecutionPort.class)
                                        .execute(run))
                        .isInstanceOf(
                                io.saasforge.agent.port.execution.AgentExecutionResult
                                        .PermanentFailure.class);
                assertThat(external.calls.get()).isEqualTo(1);
                assertThat(
                                jdbc.queryForObject(
                                        "select provider_error_code from ai_invocation where id=?",
                                        String.class,
                                        invocation))
                        .isEqualTo("AGENT_MODEL_PROVIDER_FAILURE");
                assertThat(
                                jdbc.queryForObject(
                                        "select count(*) from agent_budget_reservation where"
                                            + " run_id=? and status='UNCERTAIN'",
                                        Long.class,
                                        run.runId()))
                        .isPositive();
                assertThat(
                                jdbc.queryForObject(
                                        "select count(*) from agent_usage_ledger where run_id=? and"
                                            + " budget_unit in ('INPUT_TOKEN','OUTPUT_TOKEN')",
                                        Long.class,
                                        run.runId()))
                        .isZero();
            }
            assertThat(poolB.isClosed()).isTrue();
            assertThat(acceptorB.isAlive()).isFalse();
            assertThat(POSTGRES.isRunning()).isTrue();
        } finally {
            boundary = null;
        }
    }

    @Test
    void governedOriginalStreamSafetyAndSucceededReplaySurviveObserverAndCapabilityChanges()
            throws Exception {
        try (var external = new Boundary()) {
            boundary = external;
            var context = start(true);
            var pool = context.getBean(com.zaxxer.hikari.HikariDataSource.class);
            var acceptor = ImUnattendedRecoveryTest.acceptor(context);
            try (context) {
                attach(context);
                var turns =
                        context.getBean(
                                io.saasforge.ai.application.GovernedModelTurnService.class);
                for (var scope :
                        List.of(new ImScope(960101L, 960201L), new ImScope(970101L, 970201L))) {
                    var actor = seedActor(scope, IDS.incrementAndGet());
                    for (boolean loseCapability : List.of(false, true)) {
                        external.finalOnly = false;
                        external.lose = true;
                        int before = external.calls.get();
                        var command = governedCommand(actor, "mode-" + IDS.incrementAndGet());
                        org.assertj.core.api.Assertions.assertThatThrownBy(
                                        () -> turns.execute(command, observer()))
                                .isInstanceOf(SimulatedProcessLoss.class);
                        Long id =
                                jdbc.queryForObject(
                                        "select id from ai_invocation where biz_id=?",
                                        Long.class,
                                        command.bizId());
                        assertThat(
                                        jdbc.queryForObject(
                                                "select expired_reclaim_allowed from ai_invocation"
                                                    + " where id=?",
                                                Boolean.class,
                                                id))
                                .isFalse();
                        jdbc.update(
                                "update ai_invocation set lease_expires_at=now()-interval '1"
                                    + " second' where id=?",
                                id);
                        external.lose = false;
                        external.finalOnly = loseCapability;
                        var result = turns.execute(command, loseCapability ? observer() : null);
                        assertThat(result.safeErrorCode()).isEqualTo("AI_STREAM_OUTCOME_UNKNOWN");
                        assertThat(result.streamAccounting().usage().known()).isFalse();
                        assertThat(external.calls.get()).isEqualTo(before + 1);
                        assertThat(
                                        jdbc.queryForObject(
                                                "select attempt_count from ai_invocation where"
                                                    + " id=?",
                                                Integer.class,
                                                id))
                                .isEqualTo(1);
                    }
                    external.finalOnly = false;
                    external.lose = false;
                    var completed = governedCommand(actor, "succeeded-" + IDS.incrementAndGet());
                    var first = turns.execute(completed, observer());
                    assertThat(first.status())
                            .as("safe error %s", first.safeErrorCode())
                            .isEqualTo(
                                    io.saasforge.ai.application.GovernedModelTurnResult.Status
                                            .FINAL);
                    int count = external.calls.get();
                    external.finalOnly = true;
                    var replay =
                            turns.execute(
                                    completed,
                                    null,
                                    (id, attempt, streaming) -> {
                                        throw new AssertionError(
                                                "stored result must not request dispatch"
                                                    + " admission");
                                    });
                    assertThat(replay.status())
                            .isEqualTo(
                                    io.saasforge.ai.application.GovernedModelTurnResult.Status
                                            .FINAL);
                    assertThat(replay.idempotent()).isTrue();
                    assertThat(external.calls.get()).isEqualTo(count);
                    var ordinary =
                            governedCommand(actor, "ordinary-final-" + IDS.incrementAndGet());
                    external.loseFinal = true;
                    org.assertj.core.api.Assertions.assertThatThrownBy(
                                    () -> turns.execute(ordinary))
                            .isInstanceOf(SimulatedProcessLoss.class);
                    jdbc.update(
                            "update ai_invocation set lease_expires_at=now()-interval '1 second'"
                                + " where biz_id=?",
                            ordinary.bizId());
                    external.loseFinal = false;
                    assertThat(turns.execute(ordinary).status())
                            .isEqualTo(
                                    io.saasforge.ai.application.GovernedModelTurnResult.Status
                                            .FINAL);
                    assertThat(external.calls.get()).isEqualTo(count + 2);
                }
            }
            assertThat(pool.isClosed()).isTrue();
            assertThat(acceptor.isAlive()).isFalse();
        } finally {
            boundary = null;
        }
    }

    private static io.saasforge.ai.application.ExecuteGovernedModelTurnCommand governedCommand(
            SecurityContext actor, String key) {
        return new io.saasforge.ai.application.ExecuteGovernedModelTurnCommand(
                actor,
                "fixture",
                List.of(io.saasforge.ai.port.AiMessage.userText("safe fixture")),
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "string"),
                List.of(),
                io.saasforge.ai.port.AiToolChoiceMode.NONE,
                0,
                100,
                "FIXTURE",
                key,
                key);
    }

    private static io.saasforge.ai.application.AiGovernedStream observer() {
        return new io.saasforge.ai.application.AiGovernedStream() {
            public void claimed(Long id, int attempt) {}

            public void text(Long id, int attempt, long sequence, String text) {}

            public boolean cancelled() {
                return false;
            }

            public void finished(Long id, int attempt, boolean validated) {}
        };
    }

    static final class SimulatedProcessLoss extends Error {}

    @TestConfiguration(proxyBeanMethods = false)
    static class Boundaries {
        @Bean
        AsyncJobTrigger asyncJobTrigger() {
            return new AsyncJobTrigger() {
                @Override
                public boolean supports(io.saasforge.asynctask.core.AsyncJobTriggerMode mode) {
                    return mode == io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD
                            || mode == io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED;
                }

                @Override
                public void trigger(io.saasforge.asynctask.core.AsyncJob job) {
                    AsyncJobTrigger.requireSupported(this, job.triggerMode());
                    // The fixture runs accepted jobs explicitly to control failure and restart timing.
                }
            };
        }

        @Bean
        io.saasforge.file.port.ObjectStoragePort storage() {
            return mock(io.saasforge.file.port.ObjectStoragePort.class);
        }

        @Bean(destroyMethod = "close")
        java.net.http.HttpClient fixtureHttpClient() {
            return java.net.http.HttpClient.newHttpClient();
        }

        @Bean
        io.saasforge.ai.port.AiModelProvider fixtureProvider(
                @org.springframework.beans.factory.annotation.Qualifier("fixtureHttpClient") java.net.http.HttpClient client) {
            var actual =
                    io.saasforge.ai.adapter.provider.openaicompatible
                            .OpenAiCompatibleModelProvider.forLocalFunction(
                            "fixture", client, new tools.jackson.databind.json.JsonMapper(), boundary.uri(), "fixture-only");
            return new io.saasforge.ai.port.AiModelProvider() {
                public String providerCode() {
                    return "fixture";
                }

                public Set<io.saasforge.ai.port.AiProviderCapability> capabilities() {
                    if (boundary.finalOnly)
                        return Set.of(io.saasforge.ai.port.AiProviderCapability.STRUCTURED_OUTPUT);
                    return Set.of(
                            io.saasforge.ai.port.AiProviderCapability.STRUCTURED_OUTPUT,
                            io.saasforge.ai.port.AiProviderCapability.TOKEN_STREAMING);
                }

                public io.saasforge.ai.port.AiModelResponse generate(
                        io.saasforge.ai.port.AiModelRequest request) {
                    assertThat(
                                    org.springframework.transaction.support
                                            .TransactionSynchronizationManager
                                            .isActualTransactionActive())
                            .isFalse();
                    var result = actual.generate(request);
                    if (boundary.loseFinal) throw new SimulatedProcessLoss();
                    return result;
                }

                public io.saasforge.ai.port.AiModelResponse stream(
                        io.saasforge.ai.port.AiModelRequest request,
                        io.saasforge.ai.port.AiModelStreamListener listener,
                        java.util.function.BooleanSupplier cancelled) {
                    assertThat(
                                    org.springframework.transaction.support
                                            .TransactionSynchronizationManager
                                            .isActualTransactionActive())
                            .isFalse();
                    return actual.stream(
                            request,
                            new io.saasforge.ai.port.AiModelStreamListener() {
                                public void content(String fragment) {
                                    if (boundary.lose) throw new SimulatedProcessLoss();
                                    listener.content(fragment);
                                }

                                public void usage(io.saasforge.ai.port.AiUsageEvidence usage) {
                                    listener.usage(usage);
                                }
                            },
                            cancelled);
                }
            };
        }
    }

    static final class Boundary implements AutoCloseable {
        final com.sun.net.httpserver.HttpServer server;
        final java.util.concurrent.ExecutorService executor =
                java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
        final java.util.concurrent.atomic.AtomicInteger calls =
                new java.util.concurrent.atomic.AtomicInteger();
        volatile boolean lose;
        volatile boolean loseFinal;
        volatile boolean finalOnly;

        Boundary() throws java.io.IOException {
            server =
                    com.sun.net.httpserver.HttpServer.create(
                            new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(executor);
            var nativeChat =
                    server.createContext(
                            "/chat/completions",
                            exchange -> {
                                try {
                                    var json = new tools.jackson.databind.json.JsonMapper();
                                    var request = json.readTree(exchange.getRequestBody());
                                    calls.incrementAndGet();
                                    boolean nativeRequest =
                                            exchange.getRequestURI().getPath().startsWith("/v1/");
                                    if (nativeRequest && lose) return;
                                    String content =
                                            "{\"outcome\":\"FINAL\",\"assistant\":\"retained"
                                                + " result\"}";
                                    if (nativeRequest)
                                        content = "{\"output\":{\"text\":\"retained result\"}}";
                                    String body;
                                    if (request.path("stream").asBoolean()) {
                                        var chunk =
                                                json.createObjectNode().put("id", "owned-stream");
                                        chunk.putArray("choices")
                                                .addObject()
                                                .put("index", 0)
                                                .putObject("delta")
                                                .put("content", content);
                                        var end = json.createObjectNode().put("id", "owned-stream");
                                        end.putArray("choices")
                                                .addObject()
                                                .put("index", 0)
                                                .put("finish_reason", "stop")
                                                .putObject("delta");
                                        var usage =
                                                json.createObjectNode().put("id", "owned-stream");
                                        usage.putArray("choices");
                                        usage.putObject("usage")
                                                .put("prompt_tokens", 12)
                                                .put("completion_tokens", 3);
                                        body =
                                                "data: "
                                                        + json.writeValueAsString(chunk)
                                                        + "\n\ndata: "
                                                        + json.writeValueAsString(end)
                                                        + "\n\ndata: "
                                                        + json.writeValueAsString(usage)
                                                        + "\n\ndata: [DONE]\n\n";
                                        exchange.getResponseHeaders()
                                                .add("Content-Type", "text/event-stream");
                                    } else {
                                        var result =
                                                json.createObjectNode().put("id", "owned-final");
                                        result.putArray("choices")
                                                .addObject()
                                                .put("finish_reason", "stop")
                                                .putObject("message")
                                                .put("role", "assistant")
                                                .put("content", content);
                                        result.putObject("usage")
                                                .put("prompt_tokens", 12)
                                                .put("completion_tokens", 3);
                                        body = json.writeValueAsString(result);
                                        exchange.getResponseHeaders()
                                                .add("Content-Type", "application/json");
                                    }
                                    byte[] bytes =
                                            body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                                    exchange.sendResponseHeaders(200, bytes.length);
                                    exchange.getResponseBody().write(bytes);
                                } finally {
                                    exchange.close();
                                }
                            });
            server.createContext("/v1/chat/completions", nativeChat.getHandler());
            server.start();
        }

        java.net.URI uri() {
            return java.net.URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        }

        public void close() {
            server.stop(0);
            executor.close();
        }
    }

    private static org.springframework.context.ConfigurableApplicationContext start(
            boolean includeObserver) {
        var properties = new java.util.ArrayList<String>(List.of(PROPERTIES));
        properties.add("spring.datasource.url=" + POSTGRES.getJdbcUrl());
        properties.add("spring.datasource.username=" + POSTGRES.getUsername());
        properties.add("spring.datasource.password=" + POSTGRES.getPassword());
        properties.add("saasforge.ai.openai-compatible.base-url=" + boundary.uri());
        properties.add("server.address=127.0.0.1");
        properties.add("server.port=0");
        return new org.springframework.boot.builder.SpringApplicationBuilder(
                        SaaSForgeApplication.class, Boundaries.class, ImManagedAiFixtureConfiguration.class)
                .web(org.springframework.boot.WebApplicationType.SERVLET)
                .initializers(context -> {
                    if (!includeObserver) {
                        // Simulate loss of the execution observation port after a process restart.
                        // Core IM configuration remains available; this fixture does not disable modules.
                        context.addBeanFactoryPostProcessor(factory -> {
                            var registry = (org.springframework.beans.factory.support.DefaultListableBeanFactory) factory;
                            registry.removeBeanDefinition("imNativeOutputObserver");
                            registry.removeBeanDefinition("imApi");
                        });
                    }
                })
                .run(properties.stream().map(v -> "--" + v).toArray(String[]::new));
    }

    private void attach(org.springframework.context.ConfigurableApplicationContext context) {
        beans = context;
        jdbc = context.getBean(JdbcTemplate.class);
        // The test profile disables scheduled-task bootstrap. This fixture owns one explicit
        // run/resume call; ImUnattendedRecoveryTest covers the real timer path.
    }

    private static final String[] PROPERTIES = {
        "saasforge.auth.token-secret=im-production-flow-fixture-signing-secret",
        "saasforge.redis.enabled=false",
        "saasforge.messaging.enabled=false",
        "saasforge.ocr.enabled=false",
        "saasforge.sandbox.enabled=false",
            "saasforge.ai.enabled=true",
        "saasforge.ai.provider=fixture",
        "saasforge.ai.protocol=openai-compatible",
        ImManagedAiFixtureConfiguration.PROVIDER,
        ImManagedAiFixtureConfiguration.AGENT_PROVIDER,
        ImManagedAiFixtureConfiguration.ACTIVE_KEYRING,
        ImManagedAiFixtureConfiguration.KEYRING,
        "saasforge.ai.model-profiles.fixture.model=fixture-model",
        "saasforge.ai.model-profiles.fixture.max-input-tokens=8000",
        "saasforge.ai.model-profiles.fixture.max-output-tokens=2000",
        "saasforge.agent.platform-hard-policy.execution-enabled=true",
    };

    private SecurityContext seedActor(ImScope target, Long user) {
        String appCode = "im-flow-" + target.sourceAppId(),
                tenantCode = "im-flow-" + target.tenantId();
        jdbc.update(
                "insert into"
                    + " sys_app(id,app_code,app_name,app_type,status,config_payload,created_at,updated_at,version_no)"
                    + " values (?,?,?,'BUSINESS','ACTIVE','{}',now(),now(),0) on conflict do"
                    + " nothing",
                target.sourceAppId(),
                appCode,
                "IM Flow");
        jdbc.update(
                "insert into"
                    + " sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)"
                    + " values (?,?,?,'ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on"
                    + " conflict do nothing",
                target.tenantId(),
                tenantCode,
                "IM Flow");
        jdbc.update(
                "insert into"
                    + " sys_tenant_app(id,tenant_id,app_id,status,config_payload,enabled_at,created_at,updated_at,version_no)"
                    + " values (?,?,?,'ACTIVE','{}',now(),now(),now(),0) on conflict do nothing",
                IDS.incrementAndGet(),
                target.tenantId(),
                target.sourceAppId());
        jdbc.update(
                "insert into"
                    + " sys_user(id,user_type,username,password_hash,display_name,status,mfa_enabled,created_at,updated_at,"
                    + "created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no)"
                    + " values (?,'INTERNAL',?,'fixture-only',?,'ACTIVE',false,now(),now(),"
                    + "'SYSTEM',null,'test:ImObserverLossRecoveryTest','SYSTEM',null,'test:ImObserverLossRecoveryTest',0) on"
                    + " conflict do nothing",
                user,
                "im-user-" + user,
                "IM User");
        jdbc.update(
                "insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)"
                    + " values (?,?,?,'ACTIVE',now(),now()) on conflict do nothing",
                IDS.incrementAndGet(),
                user,
                target.tenantId());
        jdbc.update(
                "insert into"
                    + " sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)"
                    + " values (?,?,'SUPER_ADMIN','Fixture"
                    + " authority','INTERNAL','ACTIVE',now(),now()) on conflict do nothing",
                target.tenantId() + 1000,
                target.tenantId());
        jdbc.update(
                "insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values"
                    + " (?,?,?,?,now()) on conflict do nothing",
                IDS.incrementAndGet(),
                target.tenantId(),
                user,
                target.tenantId() + 1000);
        jdbc.update(
                "insert into sys_app_client(id,app_id,client_code,client_name,client_type,status)"
                    + " values (?,?,?,'IM Flow','ADMIN_WEB','ACTIVE') on conflict do nothing",
                target.sourceAppId() + 1000,
                target.sourceAppId(),
                appCode + "-web");
        var current =
                beans.getBean(IamAuthenticationService.class)
                        .createSecurityContext(
                                user,
                                target.tenantId(),
                                new AppContext(target.sourceAppId(), appCode, "IM Flow", 0));
        var issued =
                beans.getBean(RefreshSessionService.class)
                        .create(
                                new CreateRefreshSessionCommand(
                                        current, RefreshClientType.ADMIN_WEB, appCode + "-web", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
        return issued.context().withSessionId(issued.sessionId());
    }

    private Long seedRoute(SecurityContext context) {
        return seedRoute(context, List.of());
    }

    private Long seedRoute(
            SecurityContext context,
            List<io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding> bindings) {
        return seedRoute(
                context,
                MetadataOwner.tenant(context.appId(), context.tenantId()),
                bindings);
    }

    private Long seedRoute(
            SecurityContext context,
            MetadataOwner metadata,
            List<io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding> bindings) {
        var now = Instant.now();
        Long definition = IDS.incrementAndGet(), release = IDS.incrementAndGet();
        beans.getBean(AgentDefinitionRepository.class)
                .insert(
                        AgentDefinition.create(
                                definition,
                                metadata,
                                "im-" + definition,
                                "IM Flow",
                                null,
                                context.actor().actorId(),
                                now));
        beans.getBean("agentTransactionOperations", TransactionOperations.class)
                .executeWithoutResult(
                        tx -> {
                            beans.getBean(AgentReleaseRepository.class)
                                    .insert(
                                            AgentRelease.stage(
                                                            release,
                                                            metadata,
                                                            definition,
                                                            1,
                                                            content(),
                                                            bindings,
                                                            "release-" + release,
                                                            "a".repeat(64),
                                                            context.actor().actorId(),
                                                            now)
                                                    .activate(
                                                            context.actor().actorId(),
                                                            now));
                            beans.getBean(AgentAliasRepository.class)
                                    .insert(
                                            new AgentAlias(
                                                    IDS.incrementAndGet(),
                                                    metadata,
                                                    definition,
                                                    "main",
                                                    release,
                                                    AgentAliasStatus.ACTIVE,
                                                    context.actor().actorId(),
                                                    now,
                                                    context.actor().actorId(),
                                                    now,
                                                    0));
                        });
        return definition;
    }

    private static AgentReleaseContent content() {
        return new AgentReleaseContent(
                AgentExecutionMode.AGENT_LOOP,
                "fixture",
                Set.of("STRUCTURED_OUTPUT"),
                "Answer safely.",
                AgentDataClassification.INTERNAL,
                AgentDataClassification.INTERNAL,
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "object"),
                new AgentRetentionPolicy(
                        Duration.ofDays(7),
                        Duration.ofDays(3),
                        Duration.ofDays(3),
                        Duration.ofDays(1)),
                new AgentTimingPolicy(Duration.ofMinutes(2)),
                Set.of("admin-web"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                3,
                3,
                1,
                60000,
                8000,
                2000,
                32000,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE);
    }
}
