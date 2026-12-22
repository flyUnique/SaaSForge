package io.saasforge.app.messaging;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.messaging.adapter.runtime.MessagingClientRegistry;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessagingProbeRegistry;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.RabbitConnectionSettings;
import io.saasforge.messaging.core.config.RocketMqConnectionSettings;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.rabbitmq.RabbitBrokerClientFactory;
import io.saasforge.messaging.rocketmq.RocketMqBrokerClientFactory;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.net.SocketFactory;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@SpringBootTest(classes = SaaSForgeApplication.class, properties = {
        "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false", "saasforge.messaging.clients.reconcile-interval=250ms",
        "saasforge.bootstrap.admin.enabled=true", "saasforge.bootstrap.admin.execution-id=managed-probe-close-fixture",
        "saasforge.verification.code-secret=synthetic-managed-probe-verification-key"})
class ManagedBrokerProbeCloseApplicationTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");

    @Autowired JdbcTemplate jdbc;
    @Autowired IamAuthenticationService authentication;
    @Autowired RefreshSessionService sessions;
    @Autowired AppContextResolver apps;
    @Autowired CredentialManagementService credentials;
    @Autowired MessagingConnectionService connections;
    @Autowired AuthTokenService tokens;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ObjectProvider<MessagingClientRegistry> senders;
    @Autowired ObjectProvider<MessagingProbeRegistry> owners;
    @MockitoSpyBean RabbitBrokerClientFactory rabbit;
    @MockitoSpyBean RocketMqBrokerClientFactory rocket;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> "Synthetic-Probe-Close-Admin-Only");
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
    }

    @Test void rabbitRetriesTheSamePhysicalSocketAfterPartialHandshake() throws Exception {
        assertThat(senders.getIfAvailable()).isNull();
        assertThat(owners.getIfAvailable()).isNotNull();
        var manager = manager();
        var closeAllowed = new AtomicBoolean();
        var allocations = new AtomicInteger();
        var socket = new Socket() {
            @Override public synchronized void close() throws IOException {
                if (!closeAllowed.get()) throw new IOException("controlled Rabbit physical close failure");
                super.close();
            }
        };
        var sockets = mock(SocketFactory.class);
        when(sockets.createSocket()).thenReturn(socket);
        var instrumented = doAnswer(call -> {
            allocations.incrementAndGet();
            var cache = (CachingConnectionFactory) call.callRealMethod();
            cache.getRabbitConnectionFactory().setSocketFactory(sockets);
            return cache;
        }).when(rabbit);
        ReflectionTestUtils.invokeMethod(instrumented, "connectionFactory", new Object[]{any(ConnectionAccess.class)});
        try (var peer = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
                var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            peer.setSoTimeout(4_000);
            var credential = credentials.create(manager, new CreateCredentialCommand(CredentialScope.app(manager.appId()),
                    "probe-rabbit", "Rabbit probe", new CredentialMaterial.UsernamePassword("synthetic", "fixture-password"), null));
            var pin = draft(manager, "probe-rabbit", new RabbitConnectionSettings(List.of("127.0.0.1:" + peer.getLocalPort()),
                    "/", false, Duration.ofSeconds(2)), CredentialUpdate.bind(credential.id()));
            var started = worker.submit(() -> probe(manager, pin));
            try (var accepted = peer.accept()) {
                accepted.setSoTimeout(3_000);
                assertThat(accepted.getInputStream().read()).isEqualTo((int) 'A');
            }
            assertSafeFailure(started.get(7, TimeUnit.SECONDS));
            assertThat(socket.isClosed()).isFalse();
            closeAllowed.set(true);
            await().atMost(Duration.ofSeconds(8)).until(socket::isClosed);
            assertThat(allocations).hasValue(1);
            verify(sockets).createSocket();
            peer.setSoTimeout(250);
            assertThatThrownBy(peer::accept).isInstanceOf(SocketTimeoutException.class);
            assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message", Long.class)).isZero();
        } finally {
            closeAllowed.set(true);
            socket.close();
        }
    }

    @Test void rocketRetriesTheOriginalNameServerTransportAfterSuccessfulReadOnlyProbe() throws Exception {
        assertThat(senders.getIfAvailable()).isNull();
        assertThat(owners.getIfAvailable()).isNotNull();
        var manager = manager();
        var closeAllowed = new AtomicBoolean();
        var original = new AtomicReference<DefaultMQProducer>();
        var closeAttempts = new AtomicInteger();
        var allocations = new AtomicInteger();
        try (var broker = RealBrokerFixture.concurrentCluster("rocketmq")) {
            long baseline = broker.establishedRocketNameServerConnections();
            var pin = draft(manager, "probe-rocket", new RocketMqConnectionSettings(List.of(broker.address()), "probe-only", false,
                    MessagingCredentialKind.NONE, Duration.ofSeconds(3)), CredentialUpdate.clear());
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                    assertThat(probe(manager, pin).path("connected").asBoolean()).isTrue());
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(broker.establishedRocketNameServerConnections()).isEqualTo(baseline));
            var instrumented = doAnswer(call -> {
                allocations.incrementAndGet();
                var sdk = spy((DefaultMQProducer) call.callRealMethod());
                original.set(sdk);
                doAnswer(close -> {
                    closeAttempts.incrementAndGet();
                    if (!closeAllowed.get()) throw new IllegalStateException("controlled Rocket shutdown failure");
                    return close.callRealMethod();
                }).when(sdk).shutdown();
                return sdk;
            }).when(rocket);
            ReflectionTestUtils.invokeMethod(instrumented, "producer", new Object[]{any(ConnectionAccess.class)});
            assertSafeFailure(probe(manager, pin));
            assertThat(closeAttempts.get()).isPositive();
            assertThat(broker.establishedRocketNameServerConnections()).isEqualTo(baseline + 1);
            closeAllowed.set(true);
            await().atMost(Duration.ofSeconds(12)).untilAsserted(() -> {
                assertThat(broker.establishedRocketNameServerConnections()).isEqualTo(baseline);
                assertThat(closeAttempts.get()).isGreaterThan(1);
            });
            assertThat(allocations).hasValue(1);
            assertThat(broker.establishedRocketConnections()).isZero();
            assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message", Long.class)).isZero();
        } finally {
            closeAllowed.set(true);
            if (original.get() != null) original.get().shutdown();
        }
    }

    private void assertSafeFailure(JsonNode result) {
        assertThat(result.required("connected").asBoolean()).isFalse();
        assertThat(result.required("errorCode").asText()).isEqualTo("MESSAGING_CONNECTION_PROBE_FAILED");
        assertThat(result.toString()).doesNotContain("controlled");
    }

    private SecurityContext manager() {
        Long admin = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        var context = authentication.createSecurityContext(admin, 1L, apps.requireAppContext(1L));
        var session = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB,
                "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

    private Pin draft(SecurityContext manager, String code, BrokerConnectionSettings settings, CredentialUpdate update) {
        var owner = MetadataOwner.app(manager.appId());
        var root = connections.create(manager, owner, code, code, settings, update);
        var revision = connections.revisions(manager, owner, root.id(), 1, 1).items().getFirst();
        return new Pin(root.id(), revision.id());
    }

    private JsonNode probe(SecurityContext manager, Pin pin) throws Exception {
        var bearer = "Bearer " + tokens.issueToken(manager).accessToken();
        var response = mvc.perform(post("/api/v1/messaging/connections/{id}/test", pin.connectionId())
                        .header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"revisionId\":\"" + pin.revisionId() + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsString()).required("data");
    }

    private record Pin(Long connectionId, Long revisionId) { }
}
