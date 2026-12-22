package io.saasforge.app.metadatarelease;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProfileCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProviderRouteCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishTemplateCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxConfigActor;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.provider.SandboxFilesystemProvider;
import io.saasforge.sandbox.provider.SandboxLifecycleProvider;
import io.saasforge.sandbox.provider.SandboxNetworkProvider;
import io.saasforge.sandbox.provider.SandboxProcessProvider;
import io.saasforge.sandbox.provider.SandboxProvider;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderConformanceDeclaration;
import io.saasforge.sandbox.provider.SandboxProviderHealth;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxUsageReadRequest;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxSnapshotProvider;
import io.saasforge.security.PrincipalType;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/** Real metadata and HTTP connection gate; no sandbox process or external deployment is executed. */
@Testcontainers
class TwoEnvironmentSandboxNativeAcceptanceTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");
    private static final String SNAPSHOT = "{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"PYTHON\"}";

    @Test void ordinarySandboxDefinitionsProbeApplyAndRestoreInTwoAppsAndExplicitGlobalScope() {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET,
                List.of(SandboxConnectionConfiguration.class), Map.of("saasforge.sandbox.enabled", "true",
                        "saasforge.sandbox.credentials.active-key-version", "v1",
                        "saasforge.sandbox.credentials.keys-by-version.v1", java.util.Base64.getEncoder().encodeToString(new byte[32])))) {
            var source = fixture.source;
            var target = fixture.target;
            var sourceRepository = source.bean(SandboxConfigurationRepository.class);
            var targetRepository = target.bean(SandboxConfigurationRepository.class);
            for (int variant : List.of(0, 1, 2)) {
                long sourceApp = variant == 1 ? source.otherAppId : source.appId;
                long targetApp = variant == 1 ? target.otherAppId : target.appId;
                var caller = source.caller(sourceApp, 1L);
                var scope = variant == 2 ? MetadataScope.GLOBAL : MetadataScope.APP;
                Long sourceOwner = scope == MetadataScope.APP ? sourceApp : null;
                Long targetOwner = scope == MetadataScope.APP ? targetApp : null;
                var actor = new SandboxConfigActor(caller.actor().actorType(), caller.actor().actorId());
                assertThat(actor.actorType()).isEqualTo(PrincipalType.SYS_USER);
                var authors = source.bean(SandboxConfigurationService.class);
                var template = authors.publishTemplate(new PublishTemplateCommand(sourceOwner, scope,
                        "native_sandbox_template", 1, SNAPSHOT, true, 0L, actor));
                var profile = authors.publishProfile(new PublishProfileCommand(sourceOwner, scope,
                        "native_sandbox_profile", 1, 300, false, false, true, 0L, actor));
                var route = authors.publishProviderRoute(new PublishProviderRouteCommand(sourceApp, scope,
                        "native_sandbox_route", 1, scope, template.code(), 1,
                        "native-http", "v1", "{}", true, 0L, actor));
                var beforeTemplate = sourceRepository.findTemplate(scope, sourceOwner, template.code(), 1).orElseThrow();
                var beforeProfile = sourceRepository.findProfile(scope, sourceOwner, profile.code(), 1).orElseThrow();
                var beforeRoute = sourceRepository.findProviderRoute(scope, sourceOwner, route.code(), 1).orElseThrow();
                var targetCaller = target.caller(targetApp, 1L);
                var targetActor = new SandboxConfigActor(targetCaller.actor().actorType(), targetCaller.actor().actorId());
                var targetAuthors = target.bean(SandboxConfigurationService.class);
                var carrier = targetAuthors.publishTemplate(new PublishTemplateCommand(targetOwner, scope,
                        "target_environment_template", 1, SNAPSHOT, true, 0L, targetActor));
                var carrierRoute = targetAuthors.publishProviderRoute(new PublishProviderRouteCommand(targetApp, scope,
                        "target_environment_route", 1, scope, carrier.code(), 1, "native-http", "v1", "{}", true, 0L, targetActor));
                String appCode = scope == MetadataScope.APP ? caller.appCode() : null;
                var promoted = fixture.promote(List.of(
                        new ExportRequest(new ArtifactKey("SANDBOX_TEMPLATE", scope.name(), appCode, null, template.code()), template.id(), "sandbox"),
                        new ExportRequest(new ArtifactKey("SANDBOX_PROFILE", scope.name(), appCode, null, profile.code()), profile.id(), "sandbox"),
                        new ExportRequest(new ArtifactKey("SANDBOX_PROVIDER_ROUTE", scope.name(), appCode, null, route.code()), route.id(), "sandbox")),
                        "sandbox-native:" + variant, sourceApp, targetApp);
                Long installation = fixture.bindAll(promoted, sourceApp, targetApp);
                assertTypedBindingProtection(target);
                int probes = target.bean(ConnectionEndpoint.class).requests.get();
                assertThat(target.prepare(installation, targetApp)).isEqualTo(InstallationState.READY);
                assertThat(target.bean(ConnectionEndpoint.class).requests.get()).isGreaterThan(probes);
                var receipt = target.apply(installation, "sandbox-native-apply:" + variant, targetApp);
                assertThat(targetRepository.findTemplate(scope, targetOwner, template.code(), 1).orElseThrow().templateSnapshot()).isEqualTo(template.templateSnapshot());
                assertThat(targetRepository.findProfile(scope, targetOwner, profile.code(), 1).orElseThrow().ttlSeconds()).isEqualTo(300);
                assertThat(targetRepository.findProviderRoute(scope, targetOwner, route.code(), 1).orElseThrow().enabled()).isTrue();
                assertThat(targetRepository.findProviderRoute(scope, targetOwner, route.code(), 1).orElseThrow().templateCode()).isEqualTo(carrier.code());
                if (scope == MetadataScope.APP) {
                    long otherApp = variant == 1 ? target.appId : target.otherAppId;
                    if (variant == 0) assertThat(targetRepository.findProviderRoute(scope, otherApp, route.code(), 1)).isEmpty();
                    else assertThat(targetRepository.findProviderRoute(scope, otherApp, route.code(), 1).orElseThrow().enabled()).isFalse();
                }
                target.restore(receipt, "sandbox-native-restore:" + variant, targetApp);
                assertThat(targetRepository.findTemplate(scope, targetOwner, template.code(), 1).orElseThrow().enabled()).isFalse();
                assertThat(targetRepository.findProfile(scope, targetOwner, profile.code(), 1).orElseThrow().enabled()).isFalse();
                assertThat(targetRepository.findProviderRoute(scope, targetOwner, route.code(), 1).orElseThrow().enabled()).isFalse();
                assertThat(targetRepository.findProviderRoute(scope, targetOwner, carrierRoute.code(), 1).orElseThrow().enabled()).isTrue();
                assertThat(sourceRepository.findTemplate(scope, sourceOwner, template.code(), 1)).contains(beforeTemplate);
                assertThat(sourceRepository.findProfile(scope, sourceOwner, profile.code(), 1)).contains(beforeProfile);
                assertThat(sourceRepository.findProviderRoute(scope, sourceOwner, route.code(), 1)).contains(beforeRoute);
                assertThat(target.bean(ConnectionEndpoint.class).executionCalls.get()).isZero();
            }
        }
    }

    private static void assertTypedBindingProtection(TwoEnvironmentMetadataReleaseFixture.Environment target) {
        var row = target.jdbc.queryForMap("select id,value_json::text as value from metadata_environment_binding_revision where value_json->>'kind'='SANDBOX_ROUTE' order by id desc limit 1");
        var json = target.bean(tools.jackson.databind.ObjectMapper.class);
        try {
            var valid = (tools.jackson.databind.node.ObjectNode) json.readTree((String) row.get("value"));
            for (var invalid : List.of(valid.deepCopy().put("kind", "UNKNOWN_KIND"), valid.deepCopy().put("token", "fixture-only"),
                    valid.deepCopy().set("owner", json.createObjectNode().put("scope", "APP").putNull("appId").putNull("tenantId")))) {
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> target.jdbc.update("""
                        insert into metadata_environment_binding_revision(id,app_id,binding_id,revision_no,value_json,
                            target_config_revision,target_evidence_digest,binding_digest,created_by_type,created_by_id,execution_reference,created_at)
                        select ?,app_id,binding_id,revision_no+100,cast(? as jsonb),target_config_revision,target_evidence_digest,binding_digest,
                            created_by_type,created_by_id,execution_reference,created_at
                        from metadata_environment_binding_revision where id=?
                        """, io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), invalid.toString(), row.get("id")))
                        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                        .hasMessageContaining("ck_metadata_binding_value");
            }
        } catch (tools.jackson.core.JacksonException failure) { throw new AssertionError(failure); }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SandboxConnectionConfiguration {
        @Bean(destroyMethod = "close") ConnectionEndpoint sandboxConnectionEndpoint() throws IOException { return new ConnectionEndpoint(); }
        @Bean SandboxProviderBinding nativeHttpSandboxBinding(ConnectionEndpoint endpoint) {
            SandboxProvider provider = new SandboxProvider() {
                public String providerCode() { return "native-http"; }
                public String protocolVersion() { return "v1"; }
                public SandboxProviderConformanceDeclaration conformanceDeclaration() { return SandboxProviderConformanceDeclaration.completeBaseline(); }
                public SandboxProviderHealth testConnection(SandboxRuntimeScope scope, String snapshot) {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    try (var http = HttpClient.newHttpClient()) {
                        var response = http.send(HttpRequest.newBuilder(endpoint.uri()).timeout(Duration.ofSeconds(3)).GET().build(), HttpResponse.BodyHandlers.ofString());
                        return new SandboxProviderHealth(response.statusCode() == 200 && response.body().equals("ready"), "Native fixture readiness");
                    } catch (Exception exception) { throw new IllegalStateException(exception); }
                }
                public SandboxPreparedProviderBinding prepareCreateBinding(SandboxProviderPreparationContext context, SandboxCreateProviderRequest request) { throw endpoint.executionDenied(); }
                public SandboxProviderHealth health(SandboxProviderRequestContext context) { throw endpoint.executionDenied(); }
                public SandboxProviderOperationResult usage(SandboxProviderRequestContext context, SandboxUsageReadRequest request) { throw endpoint.executionDenied(); }
            };
            return new SandboxProviderBinding("native-http", "v1", provider,
                    denied(SandboxLifecycleProvider.class, endpoint), denied(SandboxProcessProvider.class, endpoint),
                    denied(SandboxFilesystemProvider.class, endpoint), denied(SandboxNetworkProvider.class, endpoint), denied(SandboxSnapshotProvider.class, endpoint));
        }
        private static <T> T denied(Class<T> port, ConnectionEndpoint endpoint) {
            return port.cast(Proxy.newProxyInstance(port.getClassLoader(), new Class<?>[]{port}, (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) return switch (method.getName()) {
                    case "toString" -> port.getSimpleName(); case "hashCode" -> System.identityHashCode(proxy); case "equals" -> proxy == args[0];
                    default -> throw new IllegalStateException(method.getName());
                };
                throw endpoint.executionDenied();
            }));
        }
    }
    static final class ConnectionEndpoint implements AutoCloseable {
        final AtomicInteger requests = new AtomicInteger();
        final AtomicInteger executionCalls = new AtomicInteger();
        final HttpServer server;
        ConnectionEndpoint() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/ready", exchange -> {
                requests.incrementAndGet(); byte[] bytes = "ready".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                try (var body = exchange.getResponseBody()) { body.write(bytes); }
            });
            server.start();
        }
        URI uri() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/ready"); }
        IllegalStateException executionDenied() { executionCalls.incrementAndGet(); return new IllegalStateException("Sandbox execution is outside metadata acceptance"); }
        public void close() { server.stop(0); }
    }
}
