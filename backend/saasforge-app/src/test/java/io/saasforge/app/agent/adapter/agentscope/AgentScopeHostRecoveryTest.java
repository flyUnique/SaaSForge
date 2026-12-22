package io.saasforge.app.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.context.AgentOutputAcceptancePort;
import io.saasforge.agent.port.execution.AgentExecutionPort;
import io.saasforge.agent.port.execution.AgentExecutionResult;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.security.SecurityContext;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Each delivery uses a new full Spring context and a new connection pool against the same test DB.
 */
class AgentScopeHostRecoveryTest extends AgentScopeHostFixture {
    @Test
    void sdkCommitBeforeAcceptanceAndAcceptanceBeforeAckSurviveFullApplicationRestarts()
            throws Exception {
        var original = invocation(5);
        ready(original);
        var calls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/v1/chat/completions",
                exchange -> {
                    var request = new tools.jackson.databind.json.JsonMapper().readTree(exchange.getRequestBody());
                    if (!request.path("response_format")
                                    .path("json_schema")
                                    .path("schema")
                                    .path("type")
                                    .asText()
                                    .equals("object")
                            || request.path("response_format")
                                    .path("json_schema")
                                    .path("strict")
                                    .asBoolean(true)
                            || !"agent_response"
                                    .equals(
                                            request.path("response_format")
                                                    .path("json_schema")
                                                    .path("name")
                                                    .asText())) {
                        exchange.sendResponseHeaders(400, -1);
                        exchange.close();
                        return;
                    }
                    calls.incrementAndGet();
                    byte[] bytes =
                            """
{"id":"native-restart","object":"chat.completion","created":1,"model":"fixture-model",
 "choices":[{"index":0,"message":{"role":"assistant","content":"{\\"output\\":{\\"text\\":\\"persisted native answer\\"}}"},"finish_reason":"stop"}],
 "usage":{"prompt_tokens":4,"completion_tokens":3,"total_tokens":7}}
"""
                                    .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                    exchange.close();
                });
        server.start();
        try {
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            try (var first = restart(original, endpoint, true)) {
                assertThat(first.getBean(AgentExecutionPort.class).execute(command(original, 1)))
                        .isInstanceOf(AgentExecutionResult.RetryableFailure.class);
                assertThat(
                                first.getBean(AgentRunResultRepository.class)
                                        .findByRunId(original.run().scope(), original.run().id()))
                        .isEmpty();
                assertThat(calls).hasValue(1);
                assertThat(
                                first.getBean(JdbcTemplate.class)
                                        .queryForObject(
                                                "select count(*) from agent_scope_session_state"
                                                        + " where turn_run_id=? and state_key like"
                                                        + " 'turn:%'",
                                                Integer.class, original.run().id()))
                        .isEqualTo(1);
            }
            try (var second = restart(original, endpoint, false)) {
                assertThat(second.getBean(AgentExecutionPort.class).execute(command(original, 2)))
                        .isInstanceOf(AgentExecutionResult.Completed.class);
                var result =
                        second.getBean(AgentRunResultRepository.class)
                                .findByRunId(original.run().scope(), original.run().id())
                                .orElseThrow();
                assertThat(result.acceptedById()).isNull();
                assertThat(result.asyncJobId()).isEqualTo(original.run().asyncJobId());
                assertThat(calls).hasValue(1);
                // Simulate death before the AsyncJob worker acknowledges this already accepted
                // result.
            }
            try (var third = restart(original, endpoint, false)) {
                var result = third.getBean(AgentExecutionPort.class).execute(command(original, 3));
                assertThat(result).isInstanceOf(AgentExecutionResult.Completed.class);
                assertThat(calls).hasValue(1);
                var database = third.getBean(JdbcTemplate.class);
                assertThat(
                                database.queryForObject(
                                        "select count(*) from agent_run_result where run_id=?",
                                        Integer.class,
                                        original.run().id()))
                        .isEqualTo(1);
                assertThat(
                                database.queryForObject(
                                        "select count(*) from agent_message where run_id=? and"
                                                + " role='ASSISTANT'",
                                        Integer.class,
                                        original.run().id()))
                        .isEqualTo(1);
                assertThat(
                                database.queryForObject(
                                        "select count(*) from agent_run_event where run_id=? and"
                                                + " event_type='RUN_SUCCEEDED'",
                                        Integer.class,
                                        original.run().id()))
                        .isEqualTo(1);
                var audit =
                        database.queryForList(
                                "select actor_type,actor_id,payload::text as payload from audit_log"
                                        + " where resource_id=? and action='agent.run.succeeded'",
                                original.run().id().toString());
                assertThat(audit).isEmpty();
                assertThat(
                                database.queryForObject(
                                        "select count(*) from ai_invocation where biz_id=?",
                                        Integer.class,
                                        original.run().id().toString()))
                        .isEqualTo(1);
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void ambiguousProviderFailureAcrossApplicationRestartNeverDispatchesAgain() throws Exception {
        var original = invocation(5);
        ready(original);
        var calls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/v1/chat/completions",
                exchange -> {
                    calls.incrementAndGet();
                    exchange.getRequestBody().readAllBytes();
                    exchange.sendResponseHeaders(500, -1);
                    exchange.close();
                });
        server.start();
        String endpoint = "http://127.0.0.1:" + server.getAddress().getPort();
        try {
            try (var first = restart(original, endpoint, false)) {
                assertThat(first.getBean(AgentExecutionPort.class).execute(command(original, 1)))
                        .isInstanceOf(AgentExecutionResult.PermanentFailure.class);
                assertThat(
                                first.getBean(JdbcTemplate.class)
                                        .queryForObject(
                                                "select status from agent_budget_reservation where"
                                                    + " run_id=? and budget_unit='INPUT_TOKEN'",
                                                String.class,
                                                original.run().id()))
                        .isEqualTo("UNCERTAIN");
            }
            try (var second = restart(original, endpoint, false)) {
                assertThat(second.getBean(AgentExecutionPort.class).execute(command(original, 2)))
                        .isInstanceOf(AgentExecutionResult.PermanentFailure.class);
                assertThat(
                                second.getBean(AgentRunResultRepository.class)
                                        .findByRunId(original.run().scope(), original.run().id()))
                        .isEmpty();
            }
            assertThat(calls).hasValue(1);
        } finally {
            server.stop(0);
        }
    }

    private ConfigurableApplicationContext restart(
            AgentScopeInvocation original, String endpoint, boolean failAcceptance)
            throws Exception {
        var pool = jdbc.getDataSource().unwrap(com.zaxxer.hikari.HikariDataSource.class);
        var properties = new HashMap<String, Object>();
        properties.put("spring.datasource.url", pool.getJdbcUrl());
        properties.put("spring.datasource.username", pool.getUsername());
        properties.put("spring.datasource.password", pool.getPassword());
        properties.put("spring.main.web-application-type", "none");
        properties.put("spring.main.keep-alive", "false");
        for (String disabled :
                java.util.List.of(
                        "redis", "messaging", "ocr", "file-parsing", "sandbox"))
            properties.put("saasforge." + disabled + ".enabled", "false");
        properties.put("saasforge.agent.platform-hard-policy.execution-enabled", "true");
        properties.put("saasforge.ai.enabled", "true");
        properties.put("saasforge.ai.provider", "fixture-provider");
        properties.put("saasforge.ai.protocol", "openai-compatible");
        properties.put("saasforge.ai.openai-compatible.base-url", endpoint);
        properties.put("saasforge.ai.openai-compatible.provider-id", "1");
        properties.put("saasforge.ai.openai-compatible.agent-provider-id", "1");
        properties.put("saasforge.ai.model-profiles.fixture.model", "fixture-model");
        properties.put("saasforge.ai.model-profiles.fixture.max-input-tokens", 64000);
        properties.put("saasforge.ai.model-profiles.fixture.max-output-tokens", 4096);
        properties.put("saasforge.ai.model-profiles.structured-default.model", "fixture-model");
        properties.put("saasforge.ai.model-profiles.multimodal-default.model", "fixture-model");
        for (String profile : java.util.List.of("structured-default", "multimodal-default")) {
            properties.put("saasforge.ai.model-profiles." + profile + ".max-input-tokens", 64000);
            properties.put("saasforge.ai.model-profiles." + profile + ".max-output-tokens", 4096);
        }
        return new SpringApplicationBuilder(
                        SaaSForgeApplication.class, PayloadConfig.class, RecoveryConfiguration.class)
                .web(org.springframework.boot.WebApplicationType.NONE)
                .initializers(
                        context -> {
                            context.getEnvironment()
                                    .getPropertySources()
                                    .addFirst(
                                            new MapPropertySource(
                                                    "native-restart-fixture", properties));
                            context.getBeanFactory()
                                    .registerSingleton(
                                            "nativeRecoveryIdentity", original.securityContext());
                            context.getBeanFactory()
                                    .registerSingleton(
                                            "nativeAcceptanceFault",
                                            new AtomicBoolean(failAcceptance));
                        })
                .run();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RecoveryConfiguration {
        // Recovery tests inject faults after SDK response handling. The app acceptance test covers vault admission.
        @Bean @Primary
        io.saasforge.common.http.ProviderHttpCredentials recoveryFixtureProvider() {
            return new io.saasforge.common.http.ProviderHttpCredentials() {
                @Override public Route requireRoute(Long id, long revision, Protocol protocol, String code, java.net.URI endpoint) {
                    return new Route(id, revision, io.saasforge.metadata.MetadataOwner.global(), protocol, code, endpoint);
                }
                @Override public <T> T use(Request request, java.util.function.Function<Lease, T> action) {
                    return action.apply(new Lease() {
                        @Override public java.time.Duration remaining() { return java.time.Duration.ofSeconds(10); }
                        @Override public String dispatch(java.net.URI endpoint, java.util.function.BooleanSupplier cancelled) { return "Bearer fixture-key"; }
                        @Override public void requireNoEcho(String response) { }
                        @Override public void returned() { }
                    });
                }
            };
        }
        @Bean
        @Primary
        AgentCurrentSecurityContextResolver nativeRecoveryIdentityResolver(
                SecurityContext identity) {
            return snapshot -> {
                assertThat(snapshot.sourceAppId()).isEqualTo(identity.appId());
                assertThat(snapshot.tenantId()).isEqualTo(identity.tenantId());
                assertThat(snapshot.principalId()).isEqualTo(identity.actor().actorId());
                assertThat(snapshot.sessionId()).isEqualTo(identity.sessionId());
                return identity;
            };
        }

        @Bean
        AgentOutputAcceptancePort nativeRecoveryAcceptanceFault(AtomicBoolean fault) {
            return output -> {
                if (fault.getAndSet(false))
                    throw new org.springframework.dao.TransientDataAccessResourceException(
                            "fixture-before-result-commit");
            };
        }
    }
}
