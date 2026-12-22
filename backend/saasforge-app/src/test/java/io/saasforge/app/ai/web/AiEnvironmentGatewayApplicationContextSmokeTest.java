package io.saasforge.app.ai.web;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.ai.port.AiGatewayModelSource;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "saasforge.ai.enabled=true",
        "saasforge.ai.openai-compatible.api-key=synthetic-environment-secret",
        "saasforge.redis.enabled=false",
        "saasforge.messaging.enabled=false",
        "spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration"
})
@Testcontainers(disabledWithoutDocker = true)
class AiEnvironmentGatewayApplicationContextSmokeTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final AtomicReference<String> AUTHORIZATION = new AtomicReference<>();
    private static HttpServer gateway;

    @Autowired private AiModelProvider provider;
    @Autowired private AiGatewayModelSource catalogSource;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private CurrentCredentialUser users;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws IOException {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/v1/models", exchange -> {
            try (exchange) {
                AUTHORIZATION.set(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] body = """
                        {"data":[{"id":"fixture-model"}]}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        gateway.start();
        registry.add("saasforge.ai.openai-compatible.base-url",
                () -> "http://127.0.0.1:" + gateway.getAddress().getPort() + "/v1");
    }

    @AfterAll
    static void stopGateway() {
        if (gateway != null) gateway.stop(0);
    }

    @Test
    void startsAndReadsGatewayModelsWithoutCredentialRegistration() {
        var current = mock(SecurityContext.class, RETURNS_DEEP_STUBS);
        when(current.actor().actorType()).thenReturn(PrincipalType.SYS_USER);
        when(current.actor().actorId()).thenReturn(1L);
        when(current.authMethod()).thenReturn(AuthenticationMethod.BEARER);
        when(current.hasPermission("ai:model:write")).thenReturn(true);
        when(current.hasDataScope("ai:model", DataScopeType.ALL)).thenReturn(true);
        when(current.tenantContext().tenantType()).thenReturn("ADMIN");
        when(current.appId()).thenReturn(1L);
        when(current.isSuperAdmin()).thenReturn(true);
        when(users.requireSession(current)).thenReturn(current);

        assertThat(provider.providerCode()).isEqualTo("openai-compatible");
        assertThat(provider.requiresHttpCredentialProof()).isFalse();
        assertThat(catalogSource.readCatalog(current).modelIds()).containsExactly("fixture-model");
        assertThat(AUTHORIZATION.get()).isEqualTo("Bearer synthetic-environment-secret");
        assertThat(jdbc.queryForObject("select count(*) from http_provider_registration", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from http_provider_dispatch", Long.class)).isZero();
    }
}
