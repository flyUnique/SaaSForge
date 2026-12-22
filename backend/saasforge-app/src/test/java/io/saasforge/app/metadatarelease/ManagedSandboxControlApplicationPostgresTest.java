package io.saasforge.app.metadatarelease;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.port.SandboxProviderCredentialReference;
import io.saasforge.sandbox.provider.SandboxProviderOperationIdentity;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.application.CreateSandboxCommand;
import io.saasforge.sandbox.application.PauseSandboxCommand;
import io.saasforge.sandbox.application.RenewSandboxCommand;
import io.saasforge.sandbox.application.RequestSandboxTerminateCommand;
import io.saasforge.sandbox.application.ReconcileSandboxOperationCommand;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProfileCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProviderRouteCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishTemplateCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxConfigActor;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.e2b.protocol.E2bProtocolManifest;
import io.saasforge.sandbox.opensandbox.OpenSandboxProviderBindingCodec;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

@TestPropertySource(properties = {
        "saasforge.sandbox.enabled=true",
        "saasforge.sandbox.maintenance.enabled=false",
        "saasforge.sandbox.e2b.enabled=true",
        "saasforge.sandbox.e2b.allow-insecure-http-for-tests=true",
        "saasforge.sandbox.opensandbox.enabled=true",
        "saasforge.sandbox.credentials.active-key-version=v1",
        "saasforge.sandbox.credentials.keys-by-version.v1=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "saasforge.credential.keyring.active-version=fixture",
        "saasforge.credential.keyring.keys.fixture=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
})
class ManagedSandboxControlApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired SandboxConfigurationService sandboxConfigurations;
    @Autowired SandboxGateway sandbox;
    @Autowired io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService sandboxInstallations;
    @Autowired CredentialManagementService credentials;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    SandboxProviderCredentialPort controlCredentials;

    @Test
    void e2bUsesPublishedGlobalBindingWithActualAppJobAndOriginalUnknownReadback() throws Exception {
        var manager = context(1L);
        var executor = new SandboxRuntimeScope(1L, 2L);
        var owner = CredentialScope.global();
        var key = credentials.create(manager, new CreateCredentialCommand(owner, "e2b-global-fixture", "E2B fixture",
                new CredentialMaterial.ApiKey("fixture-e2b-control-key"), null));
        var observed = new CopyOnWriteArrayList<String>();
        var metadata = new AtomicReference<tools.jackson.databind.JsonNode>();
        var json = JsonContractSupport.strictMapper();
        try (var server = new Server(exchange -> {
            String path = exchange.getRequestURI().getPath();
            String supplied = exchange.getRequestHeaders().getFirst("X-API-Key");
            observed.add(exchange.getRequestMethod() + " " + path + " " + supplied);
            if (path.equals("/sandboxes") && exchange.getRequestMethod().equals("POST")) {
                metadata.set(json.readTree(exchange.getRequestBody()).path("metadata"));
                respond(exchange, 503, "{}");
            } else if (path.equals("/v2/sandboxes") && metadata.get() != null) {
                respond(exchange, 200, """
                        [{"templateID":"template-v1","sandboxID":"sandbox-123","clientID":"client-123",
                        "startedAt":"2026-09-11T00:00:00Z","endAt":"2027-09-12T00:00:00Z","cpuCount":2,
                        "memoryMB":512,"diskSizeMB":1024,"metadata":%s,"state":"running","envdVersion":"0.1.0"}]
                        """.formatted(metadata.get()));
            } else if (path.endsWith("/connect")) {
                respond(exchange, 201, """
                        {"templateID":"template-v1","sandboxID":"sandbox-123","clientID":"client-123",
                        "envdVersion":"0.1.0","envdAccessToken":"fixture-envd-token",
                        "trafficAccessToken":"fixture-traffic-token","domain":"e2b.test"}
                        """);
            } else {
                respond(exchange, 200, "[]");
            }
        })) {
            publishTemplateAndProfile(manager, "e2b-global");
            String snapshot = json.writeValueAsString(Map.of("controlBaseUri", server.uri(),
                    "apiKeyReference", "managed-control", "templateId", "template-v1"));
            String protocol = E2bProtocolManifest.current().protocolVersion();
            assertThat(sandboxConfigurations.checkRoute(new SandboxRuntimeScope(1L, 1L), MetadataScope.GLOBAL,
                    MetadataScope.GLOBAL, "e2b-global", 1, "e2b", protocol, snapshot, true, manager, key.id(), null).healthy()).isTrue();
            var route = publish(manager, MetadataScope.GLOBAL, "e2b-global", "e2b", protocol, snapshot, key.id());
            var appKey = credentials.create(context(2L), new CreateCredentialCommand(CredentialScope.app(2L),
                    "e2b-app-fixture", "Other App key", new CredentialMaterial.ApiKey("wrong-app-key"), null));
            assertThatThrownBy(() -> publish(manager, MetadataScope.APP, "e2b-global", "e2b", protocol, snapshot, appKey.id()))
                    .hasMessageContaining("SANDBOX_CONTROL_CREDENTIAL_ACCESS_DENIED");

            var guarded = new AtomicBoolean();
            var reconnectGuarded = new AtomicBoolean();
            doAnswer(invocation -> {
                SandboxProviderRequestContext request = invocation.getArgument(0);
                SandboxProviderCredentialReference reference = invocation.getArgument(2);
                SandboxProviderCredentialPort.Target target = invocation.getArgument(4);
                SandboxProviderCredentialPort.WireRequest wire = invocation.getArgument(5);
                if (wire.method().equals("POST") && wire.uri().getPath().equals("/sandboxes") && guarded.compareAndSet(false, true)) {
                    var identity = request.operationIdentity();
                    var wrongInstance = new SandboxProviderOperationIdentity(identity.operationId(), identity.operationType(),
                            identity.sandboxId() + 1, identity.idempotencyKey(), identity.canonicalRequestDigest());
                    var otherTarget = new SandboxProviderCredentialPort.Target(URI.create(server.uri() + "/wrong"), target.selector());
                    assertNoCredential(copy(request, request.scope(), wrongInstance, request.fencingToken()), reference, target, wire);
                    assertNoCredential(copy(request, request.scope(), identity, request.fencingToken() + 1), reference, target, wire);
                    assertNoCredential(copy(request, new SandboxRuntimeScope(1L, 1L), identity, request.fencingToken()), reference, target, wire);
                    assertNoCredential(request, reference, otherTarget, wire);
                    return permitWhileAcceptanceOwnsInstance(request, invocation);
                }
                if (wire.uri().getPath().endsWith("/connect") && reconnectGuarded.compareAndSet(false, true)) {
                    var different = new SandboxProviderCredentialPort.WireRequest("POST",
                            URI.create(server.uri() + "/sandboxes/sandbox-other/connect"));
                    assertNoCredential(request, reference, target, different);
                    Object result = invocation.callRealMethod();
                    assertNoCredential(request, reference, target, wire);
                    return result;
                }
                return invocation.callRealMethod();
            }).when(controlCredentials).useControl(any(), eq("e2b"), any(), eq("e2b-control"), any(), any(), any(), any());

            var instance = sandbox.create(create(executor, "e2b-global", "lost-response"));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(operationStatus(instance.sandboxId())).isEqualTo("UNKNOWN"));
            Long operation = jdbc.queryForObject("select id from sandbox_operation where sandbox_id=?", Long.class, instance.sandboxId());
            assertThat(jdbc.queryForObject("select jsonb_array_length(control_dispatches) from sandbox_operation where id=?",
                    Integer.class, operation)).isOne();

            sandbox.reconcile(new ReconcileSandboxOperationCommand(executor, SandboxActorRef.sysUser(1L), operation));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(operationStatus(instance.sandboxId())).isEqualTo("SUCCEEDED"));
            assertThat(guarded).isTrue();
            assertThat(reconnectGuarded).isTrue();
            assertThat(observed).containsExactly(
                    "GET /v2/sandboxes fixture-e2b-control-key",
                    "POST /sandboxes fixture-e2b-control-key",
                    "GET /v2/sandboxes fixture-e2b-control-key",
                    "POST /sandboxes/sandbox-123/connect fixture-e2b-control-key");
            assertThat(jdbc.queryForObject("""
                    select count(*) from credential_use_log where consumer_id=? and execution_scope='APP'
                    and source_app_id=2 and execution_tenant_id=1 and actor_type='SYSTEM' and actor_id is null
                    """, Long.class, route.id())).isGreaterThanOrEqualTo(3);
            assertThat(jdbc.queryForObject("select count(*) from sandbox_operation where sandbox_id=?", Long.class, instance.sandboxId())).isOne();

            credentials.changeStatus(manager, owner, key.id(), key.versionNo(), CredentialStatus.REVOKED);
            var revoked = sandbox.create(create(executor, "e2b-global", "revoked"));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                    assertThat(operationStatus(revoked.sandboxId())).isIn("UNKNOWN", "FAILED"));
            assertThat(observed).hasSize(4);
        }
    }

    @Test
    void unknownE2bKillSettlesOnlyAfterExactAbsenceAndNeverResendsDelete() throws Exception {
        var manager = context(1L);
        var scope = new SandboxRuntimeScope(1L, 1L);
        var key = credentials.create(manager, new CreateCredentialCommand(CredentialScope.app(1L),
                "e2b-kill-fixture", "E2B kill fixture", new CredentialMaterial.ApiKey("fixture-e2b-kill-key"), null));
        var observed = new CopyOnWriteArrayList<String>();
        var absent = new AtomicBoolean();
        try (var server = new Server(exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            observed.add(method + " " + path);
            exchange.getRequestBody().readAllBytes();
            if (method.equals("POST")) {
                respond(exchange, 201, """
                        {"templateID":"template-v1","sandboxID":"kill-remote","clientID":"client-kill",
                        "envdVersion":"0.1.0","envdAccessToken":"fixture-envd-token",
                        "trafficAccessToken":"fixture-traffic-token","domain":"e2b.test"}
                        """);
            } else if (method.equals("DELETE")) {
                exchange.getResponseHeaders().set("Retry-After", "0");
                respond(exchange, 503, "{}");
            } else {
                respond(exchange, absent.get() ? 404 : 503, "{}");
            }
        })) {
            publishTemplateAndProfile(manager, "e2b-kill");
            String snapshot = JsonContractSupport.strictMapper().writeValueAsString(Map.of("controlBaseUri", server.uri(),
                    "apiKeyReference", "managed-control", "templateId", "template-v1"));
            publish(manager, MetadataScope.APP, "e2b-kill", "e2b", E2bProtocolManifest.current().protocolVersion(), snapshot, key.id());
            var instance = sandbox.create(create(scope, "e2b-kill", "kill-target"));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(operationStatus(instance.sandboxId())).isEqualTo("SUCCEEDED"));
            sandbox.requestTerminate(new RequestSandboxTerminateCommand(
                    scope, SandboxActorRef.sysUser(1L), instance.sandboxId(), "fixture", "kill-once"));
            Long operation = operationId(instance.sandboxId(), "SANDBOX_KILL");
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(operationStatusById(operation)).isEqualTo("UNKNOWN"));

            sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), operation));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                assertThat(observed).containsExactly("POST /sandboxes", "DELETE /sandboxes/kill-remote", "GET /sandboxes/kill-remote");
                assertThat(operationStatusById(operation)).isEqualTo("UNKNOWN");
            });

            absent.set(true);
            sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, SandboxActorRef.sysUser(1L), operation));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(operationStatusById(operation)).isEqualTo("SUCCEEDED"));
            assertThat(observed).containsExactly("POST /sandboxes", "DELETE /sandboxes/kill-remote",
                    "GET /sandboxes/kill-remote", "GET /sandboxes/kill-remote");
            assertThat(jdbc.queryForMap("select status,provider_session_digest from sandbox_instance where id=?", instance.sandboxId()))
                    .containsEntry("status", "TERMINATED").containsEntry("provider_session_digest", null);
        }
    }

    @Test
    void unknownE2bPauseAndRenewUseExactReadbackAndObservedSessionExpiry() throws Exception {
        var manager = context(1L);
        var scope = new SandboxRuntimeScope(1L, 1L);
        var actor = SandboxActorRef.sysUser(1L);
        var key = credentials.create(manager, new CreateCredentialCommand(CredentialScope.app(1L),
                "e2b-state-fixture", "E2B state fixture", new CredentialMaterial.ApiKey("fixture-e2b-state-key"), null));
        var observed = new CopyOnWriteArrayList<String>();
        var metadata = new AtomicReference<tools.jackson.databind.JsonNode>();
        var expiresAt = new AtomicReference<>(Instant.now().plusSeconds(600));
        var json = JsonContractSupport.strictMapper();
        try (var server = new Server(exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            observed.add(method + " " + path);
            if (path.equals("/sandboxes")) {
                metadata.set(json.readTree(exchange.getRequestBody()).path("metadata"));
                respond(exchange, 201, """
                        {"templateID":"template-v1","sandboxID":"state-remote","clientID":"client-state",
                        "envdVersion":"0.1.0","envdAccessToken":"fixture-envd-token",
                        "trafficAccessToken":"fixture-traffic-token","domain":"e2b.test"}
                        """);
            } else if (method.equals("POST")) {
                exchange.getRequestBody().readAllBytes();
                respond(exchange, 503, "{}");
            } else {
                respond(exchange, 200, """
                        {"templateID":"template-v1","sandboxID":"state-remote","clientID":"client-state",
                        "startedAt":"2026-09-11T00:00:00Z","endAt":"%s","cpuCount":2,
                        "memoryMB":512,"diskSizeMB":1024,"metadata":%s,"state":"paused","envdVersion":"0.1.0"}
                        """.formatted(expiresAt.get(), metadata.get()));
            }
        })) {
            publishTemplateAndProfile(manager, "e2b-state");
            String snapshot = json.writeValueAsString(Map.of("controlBaseUri", server.uri(),
                    "apiKeyReference", "managed-control", "templateId", "template-v1"));
            publish(manager, MetadataScope.APP, "e2b-state", "e2b", E2bProtocolManifest.current().protocolVersion(), snapshot, key.id());
            var instance = sandbox.create(create(scope, "e2b-state", "state-target"));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(operationStatus(instance.sandboxId())).isEqualTo("SUCCEEDED"));
            sandbox.pause(new PauseSandboxCommand(scope, actor, instance.sandboxId(), "pause-once"));
            Long pause = operationId(instance.sandboxId(), "SANDBOX_PAUSE");
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(operationStatusById(pause)).isEqualTo("UNKNOWN"));
            sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, actor, pause));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(operationStatusById(pause)).isEqualTo("SUCCEEDED"));
            assertThat(jdbc.queryForObject("select status from sandbox_instance where id=?", String.class, instance.sandboxId()))
                    .isEqualTo("PAUSED");

            Long previousSession = jdbc.queryForObject("select provider_session_version from sandbox_instance where id=?",
                    Long.class, instance.sandboxId());
            sandbox.renew(new RenewSandboxCommand(scope, actor, instance.sandboxId(), 1800, "renew-once"));
            Long renew = operationId(instance.sandboxId(), "SANDBOX_RENEW");
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(operationStatusById(renew)).isEqualTo("UNKNOWN"));
            expiresAt.set(jdbc.queryForObject("select created_at from sandbox_operation where id=?", OffsetDateTime.class, renew)
                    .toInstant().plusSeconds(1800));
            sandbox.reconcile(new ReconcileSandboxOperationCommand(scope, actor, renew));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(operationStatusById(renew)).isEqualTo("SUCCEEDED"));
            assertThat(jdbc.queryForObject("select provider_session_version from sandbox_instance where id=?", Long.class, instance.sandboxId()))
                    .isGreaterThan(previousSession);
            assertThat(jdbc.queryForObject("select provider_session_expires_at from sandbox_instance where id=?",
                    OffsetDateTime.class, instance.sandboxId()).toInstant()).isEqualTo(expiresAt.get());
            assertThat(observed).containsExactly("POST /sandboxes", "POST /sandboxes/state-remote/pause",
                    "GET /sandboxes/state-remote", "POST /sandboxes/state-remote/timeout", "GET /sandboxes/state-remote");
        }
    }

    private Long operationId(Long sandboxId, String operationType) {
        return jdbc.queryForObject("select id from sandbox_operation where sandbox_id=? and operation_type=?",
                Long.class, sandboxId, operationType);
    }

    private String operationStatusById(Long operationId) {
        return jdbc.queryForObject("select status from sandbox_operation where id=?", String.class, operationId);
    }

    private Object permitWhileAcceptanceOwnsInstance(SandboxProviderRequestContext request,
            org.mockito.invocation.InvocationOnMock invocation) throws Throwable {
        var ready = new java.util.concurrent.CompletableFuture<Void>();
        var identity = request.operationIdentity();
        var scope = request.scope();
        var holder = java.util.concurrent.CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            int pid = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
            jdbc.queryForObject("select id from sandbox_instance where tenant_id=? and source_app_id=? and id=? for update",
                    Long.class, scope.tenantId(), scope.sourceAppId(), identity.sandboxId());
            ready.complete(null);
            await().atMost(Duration.ofSeconds(5)).until(() -> Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from pg_stat_activity a where ?=any(pg_blocking_pids(a.pid)))
                    """, Boolean.class, pid)));
            jdbc.execute("set local lock_timeout='1500ms'");
            jdbc.queryForObject("select id from sandbox_operation where tenant_id=? and source_app_id=? and id=? for update",
                    Long.class, scope.tenantId(), scope.sourceAppId(), identity.operationId());
        }));
        ready.get(5, java.util.concurrent.TimeUnit.SECONDS);
        try {
            return invocation.callRealMethod();
        } finally {
            holder.get(7, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    @Test
    void openSandboxOfficialSdkProbesExactPathAndRefusesRedirectWithOrWithoutCredential() throws Exception {
        var manager = context(1L);
        var key = credentials.create(manager, new CreateCredentialCommand(CredentialScope.app(1L), "opensandbox-fixture",
                "OpenSandbox fixture", new CredentialMaterial.ApiKey("fixture-opensandbox-control-key"), null));
        publishTemplateAndProfile(manager, "opensandbox-fixture");
        var observed = new CopyOnWriteArrayList<String>();
        var lostCreateBody = new AtomicReference<String>();
        try (var other = new Server(exchange -> {
            observed.add("escaped");
            respond(exchange, 200, "{}");
        }); var server = new Server(exchange -> {
            String path = exchange.getRequestURI().getPath();
            observed.add(exchange.getRequestMethod() + " " + path + " " + exchange.getRequestHeaders().getFirst("OPEN-SANDBOX-API-KEY"));
            if (path.startsWith("/lost/") && exchange.getRequestMethod().equals("POST")) {
                lostCreateBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                exchange.getResponseHeaders().add("Retry-After", "0");
                respond(exchange, 503, "{}");
            } else if (path.startsWith("/redirect/")) {
                exchange.getResponseHeaders().add("Location", other.uri() + "/captured");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            } else if (path.startsWith("/retry/")) {
                exchange.getResponseHeaders().add("Retry-After", "0");
                respond(exchange, 503, "{}");
            } else {
                respond(exchange, 200, """
                        {"items":[],"pagination":{"page":1,"pageSize":100,"totalItems":0,"totalPages":0,"hasNextPage":false}}
                        """);
            }
        })) {
            assertThat(openSandboxProbe(manager, server.uri().replace("http:", "HTTP:") + "/tenant:ops", "API_KEY", key.id())).isTrue();
            assertThat(openSandboxProbe(manager, server.uri().replace("http:", "HTTP:") + "/tenant:ops", "NONE", null)).isTrue();
            assertThat(openSandboxProbe(manager, server.uri() + "/redirect", "API_KEY", key.id())).isFalse();
            assertThat(openSandboxProbe(manager, server.uri() + "/redirect", "NONE", null)).isFalse();
            assertThat(openSandboxProbe(manager, server.uri() + "/retry", "API_KEY", key.id())).isFalse();
            assertThat(observed).containsExactly("GET /tenant:ops/v1/sandboxes fixture-opensandbox-control-key", "GET /tenant:ops/v1/sandboxes null",
                    "GET /redirect/v1/sandboxes fixture-opensandbox-control-key", "GET /redirect/v1/sandboxes null",
                    "GET /retry/v1/sandboxes fixture-opensandbox-control-key");

            String snapshot = openSandboxRoute(server.uri() + "/lost", "API_KEY", key.id());
            var published = publish(manager, MetadataScope.APP, "opensandbox-fixture", OpenSandboxProviderBindingCodec.PROVIDER_CODE,
                    OpenSandboxProviderBindingCodec.PROTOCOL_VERSION, snapshot, key.id());
            var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(MetadataScope.APP, 1L, null);
            var portable = new io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService.ProviderRoute(
                    "opensandbox-fixture-installed", 1, MetadataScope.GLOBAL, "opensandbox-fixture", 1,
                    OpenSandboxProviderBindingCodec.PROVIDER_CODE, OpenSandboxProviderBindingCodec.PROTOCOL_VERSION, snapshot, true);
            var installationReference = new io.saasforge.metadata.installation.NativeInstallationReference(
                    io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), 1, "a".repeat(64));
            var prepared = sandboxInstallations.prepare(manager, owner, installationReference, portable, published.id());
            var installed = transactions.execute(status -> sandboxInstallations.publish(manager, prepared,
                    sandboxInstallations.inspect(manager, owner, portable)));
            assertThat(jdbc.queryForObject("""
                    select count(distinct binding_id) from sandbox_provider_credential
                    where app_id=1 and credential_id=? and id in (?,?)
                    """, Long.class, key.id(), published.id(), installed.after().id())).isEqualTo(2);
            var execution = new SandboxRuntimeScope(1L, 1L);
            var instance = sandbox.create(create(execution, "opensandbox-fixture", "opensandbox-lost"));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(operationStatus(instance.sandboxId())).isEqualTo("UNKNOWN"));
            Long operation = jdbc.queryForObject("select id from sandbox_operation where sandbox_id=?", Long.class, instance.sandboxId());
            sandbox.reconcile(new ReconcileSandboxOperationCommand(execution, SandboxActorRef.sysUser(1L), operation));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                assertThat(observed.subList(5, observed.size())).containsExactly("POST /lost/v1/sandboxes fixture-opensandbox-control-key",
                        "GET /lost/v1/sandboxes fixture-opensandbox-control-key");
                assertThat(operationStatus(instance.sandboxId())).isEqualTo("UNKNOWN");
            });
            assertThat(lostCreateBody.get()).contains("SANDBOX_RUNTIME_TOKEN", "saasforge.scope")
                    .doesNotContain("fixture-opensandbox-control-key");

            credentials.changeStatus(manager, CredentialScope.app(1L), key.id(), key.versionNo(), CredentialStatus.REVOKED);
            var forWithdrawal = sandboxInstallations.prepare(manager, owner, installationReference, portable, published.id());
            var installedId = installed.after().id();
            var desired = sandboxInstallations.installationBeforeProjection(manager, forWithdrawal, installedId);
            var withdrawn = transactions.execute(status -> sandboxInstallations.restore(manager, forWithdrawal,
                    installedId, installed.after(), desired));
            assertThat(withdrawn.withdrawn()).isTrue();
            assertThatThrownBy(() -> sandboxConfigurations.publishProviderRoute(new PublishProviderRouteCommand(
                    manager.appId(), MetadataScope.APP, portable.code(), portable.version(), MetadataScope.GLOBAL,
                    portable.templateCode(), portable.templateVersion(), portable.providerCode(), portable.protocolVersion(),
                    portable.routeSnapshot(), true, withdrawn.counter(), new SandboxConfigActor(
                            manager.actor().actorType(), manager.actor().actorId()), manager, null)))
                    .isInstanceOf(CredentialException.class);
            assertThat(sandboxInstallations.inspect(manager, owner, portable)).isEqualTo(withdrawn);
        }
    }

    private void assertNoCredential(SandboxProviderRequestContext request, SandboxProviderCredentialReference reference,
            SandboxProviderCredentialPort.Target target, SandboxProviderCredentialPort.WireRequest wire) {
        assertThatThrownBy(() -> controlCredentials.useControl(request, "e2b", reference, "e2b-control", target, wire,
                request.deadline(), bytes -> { throw new AssertionError("Unauthorised material reached the SDK"); }))
                .isInstanceOf(CredentialException.class);
    }

    private static SandboxProviderRequestContext copy(SandboxProviderRequestContext original, SandboxRuntimeScope scope,
            SandboxProviderOperationIdentity identity, long fence) {
        return new SandboxProviderRequestContext(scope, identity, original.templateDigest(), original.profileDigest(),
                original.preparedBinding(), original.effectRecorder(), original.sessionMaterial(), original.traceParent(),
                original.leaseId(), fence, original.issuedAt(), original.deadline(), original.jobProof());
    }

    private Boolean openSandboxProbe(SecurityContext manager, String endpoint, String mode, Long credentialId) {
        return sandboxConfigurations.checkRoute(new SandboxRuntimeScope(1L, 1L), MetadataScope.APP, MetadataScope.GLOBAL,
                "opensandbox-fixture", 1, OpenSandboxProviderBindingCodec.PROVIDER_CODE, OpenSandboxProviderBindingCodec.PROTOCOL_VERSION,
                openSandboxRoute(endpoint, mode, credentialId), true, manager, credentialId, null).healthy();
    }

    private static String openSandboxRoute(String endpoint, String mode, Long credentialId) {
        var fields = new java.util.LinkedHashMap<String, String>(Map.of("apiBaseUri", endpoint, "authMode", mode,
                "runtimeProfile", "fixture", "runtimeImageDigest", "sha256:" + "a".repeat(64),
                "runtimePort", "8080", "namespace", "fixture"));
        if (credentialId != null) fields.put("credentialRef", "managed-control");
        return JsonContractSupport.strictMapper().writeValueAsString(fields);
    }

    private void publishTemplateAndProfile(SecurityContext manager, String code) {
        var actor = new SandboxConfigActor(manager.actor().actorType(), manager.actor().actorId());
        sandboxConfigurations.publishTemplate(new PublishTemplateCommand(manager.appId(), MetadataScope.GLOBAL, code, 1,
                SandboxOwnedApplicationPostgresTest.TEMPLATE, true, 0L, actor));
        sandboxConfigurations.publishProfile(new PublishProfileCommand(manager.appId(), MetadataScope.GLOBAL, code, 1,
                600L, false, false, true, 0L, actor));
    }

    private SandboxConfigurationService.SandboxProviderRouteConfigView publish(SecurityContext manager, MetadataScope scope,
            String code, String provider, String protocol, String snapshot, Long credential) {
        return sandboxConfigurations.publishProviderRoute(new PublishProviderRouteCommand(manager.appId(), scope, code, 1,
                MetadataScope.GLOBAL, code, 1, provider, protocol, snapshot, true, 0L,
                new SandboxConfigActor(manager.actor().actorType(), manager.actor().actorId()), manager, credential));
    }

    private static CreateSandboxCommand create(SandboxRuntimeScope scope, String code, String key) {
        return new CreateSandboxCommand(scope, SandboxActorRef.sysUser(1L), "TEST", key, code, 1, code, 1, code, 1, key);
    }

    private String operationStatus(Long sandboxId) {
        return jdbc.queryForObject("select status from sandbox_operation where sandbox_id=?", String.class, sandboxId);
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var body = exchange.getResponseBody()) {
            body.write(bytes);
        }
    }

    private record Server(HttpServer server) implements AutoCloseable {
        Server(com.sun.net.httpserver.HttpHandler handler) throws IOException {
            this(HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0));
            server.createContext("/", handler);
            server.start();
        }

        String uri() { return "http://127.0.0.1:" + server.getAddress().getPort(); }

        @Override public void close() { server.stop(0); }
    }
}
