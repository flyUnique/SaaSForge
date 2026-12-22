package io.saasforge.app.metadatarelease;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.ai.application.ExecuteGovernedModelTurnCommand;
import io.saasforge.ai.application.GovernedModelTurnResult;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.app.credential.upgrade.ManagedFunctionLocalAdoptionFixture;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@Import(ManagedFunctionLocalApplicationPostgresTest.Transport.class)
@TestPropertySource(properties = {
        "saasforge.ai.enabled=true", "saasforge.ai.protocol=managed-function", "saasforge.ai.provider=fixture-local",
        "saasforge.ai.managed-function.local-provider-id=49060101", "saasforge.ai.request-timeout=8s",
        "saasforge.ai.model-profiles.structured-default.model=fixture-model",
        "saasforge.ai.model-profiles.structured-default.max-input-tokens=16000",
        "saasforge.ai.model-profiles.structured-default.max-output-tokens=2000",
        "saasforge.ai.model-profiles.multimodal-default.model=fixture-model",
        "saasforge.ai.model-profiles.multimodal-default.max-input-tokens=64000",
        "saasforge.ai.model-profiles.multimodal-default.max-output-tokens=12000",
        "spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration"
})
class ManagedFunctionLocalApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    private static final String KEY = "fixture-local-managed-openai-key";
    private static final ControlledHttpsIdentity TLS = ControlledHttpsIdentity.create(List.of("local-ai-fixture.test"));
    private static final AtomicReference<String> AUTHORIZATION = new AtomicReference<>();
    private static final AtomicReference<String> MODEL = new AtomicReference<>();
    private static final HttpsServer SERVER = server();

    @Autowired GovernedModelTurnService turns;
    @Autowired org.springframework.context.ApplicationContext application;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    io.saasforge.managedfunction.application.ManagedFunctionBoundInvocationService bound;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        registry.add("saasforge.ai.openai-compatible.base-url", ManagedFunctionLocalApplicationPostgresTest::baseUrl);
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
    }

    @AfterAll static void stop() { SERVER.stop(0); TLS.close(); }

    @Test
    void admittedTurnUsesTheManagedLocalCredentialAndRecordsActualDispatch() {
        var schema = JsonContractSupport.strictMapper().readTree("""
                {"type":"object","properties":{"value":{"type":"string"}},"required":["value"],"additionalProperties":false}
                """);
        var command = new ExecuteGovernedModelTurnCommand(context(2L), "structured-default",
                List.of(AiMessage.userText("Return the fixture JSON")), schema, List.of(), AiToolChoiceMode.NONE,
                0, 100, "LOCAL_FIXTURE", "request", "local-model-1");
        var result = turns.execute(command);
        assertThat(result.status()).as(result.safeErrorCode()).isEqualTo(GovernedModelTurnResult.Status.FINAL);
        assertThat(result.finalOutput().path("value").asText()).isEqualTo("managed-local");
        assertThat(result.promptTokens()).isEqualTo(3);
        assertThat(result.completionTokens()).isEqualTo(2);
        assertThat(AUTHORIZATION.get()).isEqualTo("Bearer " + KEY);
        assertThat(MODEL.get()).isEqualTo("fixture-model");
        org.mockito.Mockito.verify(bound).invoke(
                org.mockito.ArgumentMatchers.argThat(binding -> binding.target().code().equals("local")
                        && binding.routeReference().appId().equals(2L)),
                org.mockito.ArgumentMatchers.argThat(invocation -> invocation.appId().equals("2")),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.isNotNull());
        assertThat(jdbc.queryForMap("""
                select source_app_id,tenant_id,operation,returned_at from http_provider_dispatch where owner_id=?
                """, result.invocationId())).containsEntry("source_app_id", 2L).containsEntry("tenant_id", 1L)
                .containsEntry("operation", "MANAGED_FUNCTION_AI").hasEntrySatisfying("returned_at", value -> assertThat(value).isNotNull());
        assertThat(jdbc.update("""
                update credential_binding binding set status='UNBOUND',unbound_by_type='SYS_USER',unbound_by_id=1,unbound_at=now()
                from http_provider_credential_binding selected
                where binding.id=selected.binding_id and selected.provider_id=49060101
                """)).isEqualTo(1);
        var startup = (org.springframework.beans.factory.SmartInitializingSingleton) application.getBean("managedFunctionLocalCredentialStartup");
        startup.afterSingletonsInstantiated();
        AUTHORIZATION.set(null);
        var revoked = turns.execute(new ExecuteGovernedModelTurnCommand(context(2L), "structured-default",
                List.of(AiMessage.userText("Use the same registered provider")), schema, List.of(), AiToolChoiceMode.NONE,
                0, 100, "LOCAL_FIXTURE", "revoked-request", "local-model-2"));
        assertThat(revoked.status()).isNotEqualTo(GovernedModelTurnResult.Status.FINAL);
        assertThat(AUTHORIZATION.get()).isNull();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Transport {
        @Bean FlywayMigrationStrategy managedFunctionLocalFixture() {
            return flyway -> ManagedFunctionLocalAdoptionFixture.migrate(flyway, baseUrl(), KEY);
        }

        @Bean("managedProviderHttpClient")
        HttpClient controlledProviderClient() {
            return HttpClient.newBuilder().sslContext(TLS.sslContext()).followRedirects(HttpClient.Redirect.NEVER).build();
        }
    }

    private static String baseUrl() { return "https://127.0.0.1:" + SERVER.getAddress().getPort() + "/v1"; }

    private static HttpsServer server() {
        try {
            var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(TLS.sslContext()));
            server.createContext("/v1/chat/completions", exchange -> {
                AUTHORIZATION.set(exchange.getRequestHeaders().getFirst("Authorization"));
                MODEL.set(JsonContractSupport.strictMapper().readTree(exchange.getRequestBody()).path("model").asText());
                var json = JsonContractSupport.strictMapper();
                var content = json.createObjectNode().put("outcome", "FINAL");
                content.putObject("assistant").put("value", "managed-local");
                var response = json.createObjectNode().put("id", "fixture-request");
                response.putObject("usage").put("prompt_tokens", 3).put("completion_tokens", 2);
                var choice = response.putArray("choices").addObject().put("finish_reason", "stop");
                choice.putObject("message").put("content", json.writeValueAsString(content));
                byte[] body = json.writeValueAsString(response).getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                try (var output = exchange.getResponseBody()) { output.write(body); }
            });
            server.start();
            return server;
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
