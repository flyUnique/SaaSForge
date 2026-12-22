package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import com.sun.net.httpserver.HttpServer;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.credential.sandbox.SandboxControlRoutes;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.sandbox.adapter.crypto.SandboxCredentialCipher;
import io.saasforge.sandbox.adapter.payload.JsonSandboxProviderBindingStorage;
import io.saasforge.sandbox.adapter.payload.JsonSandboxProviderSessionStorage;
import io.saasforge.sandbox.application.ReconcileSandboxOperationCommand;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.core.runtime.SandboxOperationNotFoundException;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.e2b.E2bProviderBindingCodec;
import io.saasforge.sandbox.e2b.E2bSandboxProperties;
import io.saasforge.sandbox.e2b.E2bSessionMaterialCodec;
import io.saasforge.sandbox.e2b.protocol.E2bProtocolManifest;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxKillProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPauseProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.security.crypto.AesGcmCredentialCipher;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.command;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@Testcontainers
class LegacySandboxUnknownRecoveryPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(
            System.getProperty("saasforge.sandboxAdoption.postgresImage", "postgres:16-alpine"));
    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(71L, 11L);
    private static final String TEMPLATE = "sha256:" + "a".repeat(64);
    private static final String ROUTE = "sha256:" + "b".repeat(64);
    private static final String PROTOCOL = E2bProtocolManifest.current().protocolVersion();
    private static final String SESSION_KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final String API_KEY = "fixture-legacy-e2b-only";
    private static final ObjectMapper JSON = JsonContractSupport.strictMapper();

    @TempDir Path directory;

    @Test
    void adoptedOriginalUnknownCanReadExactPhysicalInstanceWithoutReplayingMutation() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var predecessor = Flyway.configure().dataSource(source)
                .target(CredentialAdoptionReadiness.BASELINE_SEED_VERSION).load();
        FileParseDeliveryAdoptionFixture.migrateEmpty(predecessor);
        assertThat(predecessor.info().current().getVersion().getVersion()).isEqualTo(CredentialAdoptionReadiness.BASELINE_SEED_VERSION);
        assertThat(predecessor.info().applied()).hasSize(2);
        PlatformSchemaFixture.seedScope(source, 11L, 71L);
        PlatformSchemaFixture.seedScope(source, 22L, 72L);
        var jdbc = new JdbcTemplate(source);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values (771,71,11,'ACTIVE',now(),now(),now())
                """);
        var requests = new CopyOnWriteArrayList<String>();
        var absent = new AtomicBoolean();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getRawPath();
            requests.add(exchange.getRequestMethod() + " " + path + " " + exchange.getRequestHeaders().getFirst("X-API-Key"));
            exchange.getRequestBody().readAllBytes();
            String body = "{}";
            int status = absent.get() ? 404 : 503;
            if ("/sandboxes/prior-pause".equals(path)) {
                status = 200;
                body = """
                        {"templateID":"template-v1","sandboxID":"prior-pause","clientID":"client-pause",
                         "startedAt":"2026-09-11T00:00:00Z","endAt":"%s","cpuCount":2,
                         "memoryMB":512,"diskSizeMB":1024,"metadata":{"saasforge.scope":"71.11.302"},
                         "state":"paused","envdVersion":"0.1.0"}
                        """.formatted(Instant.now().plusSeconds(600));
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (var output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        try {
            String snapshot = JSON.writeValueAsString(Map.of("controlBaseUri",
                    "http://127.0.0.1:" + server.getAddress().getPort(), "apiKeyReference", "e2b-old", "templateId", "template-v1"));
            Instant old = Instant.now().minusSeconds(3600);
            jdbc.update("""
                    insert into sandbox_provider_route(id,metadata_scope,app_id,code,route_version,provider_code,protocol_version,
                        route_digest,route_snapshot,enabled,published_at,created_at,updated_at,version_no,created_by_type,updated_by_type,
                        template_scope,template_code,template_version,template_digest)
                    values(101,'APP',11,'legacy-disabled-route',1,'e2b',?,?,cast(? as jsonb),false,?,?,?,0,'SYSTEM','SYSTEM','GLOBAL','template',1,?)
                    """, PROTOCOL, ROUTE, snapshot, Timestamp.from(old), Timestamp.from(old), Timestamp.from(old), TEMPLATE);
            seedUnknown(jdbc, snapshot, 301L, 401L, "prior-kill", "prior-kill", SandboxOperationType.SANDBOX_KILL, old, true);
            seedUnknown(jdbc, snapshot, 302L, 402L, "prior-pause", "prior-pause", SandboxOperationType.SANDBOX_PAUSE, old, true);
            seedUnknown(jdbc, snapshot, 303L, 403L, "purged-history", "purged-history", SandboxOperationType.SANDBOX_KILL,
                    old.minus(Duration.ofDays(91)), true);
            seedUnknown(jdbc, snapshot, 304L, 404L, "different-pinned", "wrong-physical", SandboxOperationType.SANDBOX_KILL, old, true);
            seedUnknown(jdbc, snapshot, 306L, 406L, "missing-effect", "missing-effect", SandboxOperationType.SANDBOX_KILL, old, false);
            jdbc.update("update sandbox_operation set provider_effect_reference_digest=null,provider_effect_phase='NOT_STARTED',"
                    + "provider_effect_version=0 where id=406");
            seedUnknown(jdbc, snapshot, 307L, 407L, "conflicting-job", "conflicting-job", SandboxOperationType.SANDBOX_KILL, old, true);
            jdbc.update("""
                    update async_job set result_payload='{"operationId":"407","operationStatus":"SUCCEEDED"}'::jsonb where job_id=907
                    """);
            var before = identities(jdbc);
            var fences = jdbc.queryForList("select fencing_token from sandbox_operation order by id", Long.class);
            var priorJobs = priorJobFacts(jdbc);
            Flyway.configure().dataSource(source).load().migrate();
            adopt(source, jdbc);
            assertThat(identities(jdbc)).isEqualTo(before);
            assertThat(jdbc.queryForList("select fencing_token from sandbox_operation order by id", Long.class)).isEqualTo(fences);
            assertThat(jdbc.queryForList("select control_dispatches::text from sandbox_operation order by id", String.class))
                    .containsExactly("[]", "[]", "[]", "[]", "[]", "[]");

            seedUnknown(jdbc, snapshot, 305L, 405L, "new-empty-claim", "new-empty-claim", SandboxOperationType.SANDBOX_KILL,
                    jdbc.queryForObject("select clock_timestamp()", OffsetDateTime.class).toInstant(), true);
            try (var context = new SpringApplicationBuilder(SaaSForgeApplication.class).web(WebApplicationType.NONE).run(
                    "--spring.datasource.url=" + DATABASE.getJdbcUrl(),
                    "--spring.datasource.username=" + DATABASE.getUsername(),
                    "--spring.datasource.password=" + DATABASE.getPassword(),
                    "--saasforge.env=test", "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                    "--saasforge.sandbox.enabled=true", "--saasforge.sandbox.maintenance.enabled=false",
                    "--saasforge.sandbox.e2b.enabled=true", "--saasforge.sandbox.e2b.allow-insecure-http-for-tests=true",
                    "--saasforge.sandbox.credentials.active-key-version=v1", "--saasforge.sandbox.credentials.keys-by-version.v1=" + SESSION_KEY,
                    "--saasforge.credential.keyring.active-version=" + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                    "--saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION
                            + "=" + FileParseDeliveryAdoptionFixture.KEYRING_KEY)) {
                var sandbox = context.getBean(SandboxGateway.class);
                purgeOldDeliveryJob(context, jdbc);
                assertThatThrownByWrongScope(sandbox);
                for (long denied : List.of(404L, 405L, 406L, 407L)) {
                    reconcile(sandbox, jdbc, denied, "UNKNOWN");
                }
                assertThat(requests).isEmpty();

                reconcile(sandbox, jdbc, 401L, "UNKNOWN");
                assertThat(requests).containsExactly("GET /sandboxes/prior-kill " + API_KEY);
                absent.set(true);
                reconcile(sandbox, jdbc, 401L, "SUCCEEDED");
                reconcile(sandbox, jdbc, 402L, "SUCCEEDED");
                reconcile(sandbox, jdbc, 403L, "SUCCEEDED");
                assertThat(requests).containsExactly("GET /sandboxes/prior-kill " + API_KEY,
                        "GET /sandboxes/prior-kill " + API_KEY, "GET /sandboxes/prior-pause " + API_KEY,
                        "GET /sandboxes/purged-history " + API_KEY);
                assertThat(identities(jdbc)).isEqualTo(before);
                assertThat(priorJobFacts(jdbc)).isEqualTo(priorJobs);
                assertThat(jdbc.queryForMap("select status,provider_session_digest from sandbox_instance where id=301"))
                        .containsEntry("status", "TERMINATED").containsEntry("provider_session_digest", null);
                assertThat(jdbc.queryForObject("select status from sandbox_instance where id=302", String.class)).isEqualTo("PAUSED");
                assertThat(jdbc.queryForList("select control_dispatches::text from sandbox_operation order by id", String.class))
                        .containsOnly("[]");
            }
        } finally {
            server.stop(0);
        }
    }

    private static void purgeOldDeliveryJob(ApplicationContext app, JdbcTemplate jdbc) {
        var retention = app.getBeansOfType(RetentionCleanupContributor.class).values().stream()
                .filter(contributor -> contributor.targetCode().equals("async-job")).findFirst().orElseThrow();
        var now = Instant.now();
        var context = new RetentionCleanupContext(SCOPE.tenantId(), SCOPE.sourceAppId(), null,
                now, now.minus(Duration.ofDays(90)), false, RetentionResourceScope.APP);
        assertThat(retention.findCandidates(context, null, 10).candidates()).extracting(RetentionCandidate::resourceId)
                .containsExactly(903L);
        assertThat(retention.apply(context, RetentionAction.DELETE, List.of(903L)).deletedCount()).isOne();
        assertThat(jdbc.queryForObject("select count(*) from async_job where job_id=903", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select status from sandbox_operation where id=403", String.class)).isEqualTo("UNKNOWN");
    }

    private static void assertThatThrownByWrongScope(SandboxGateway sandbox) {
        assertThatThrownBy(() -> sandbox.reconcile(new ReconcileSandboxOperationCommand(
                new SandboxRuntimeScope(72L, 22L), SandboxActorRef.sysUser(1L), 401L)))
                .isInstanceOf(SandboxOperationNotFoundException.class);
    }

    private void adopt(DriverManagerDataSource source, JdbcTemplate jdbc) throws Exception {
        Path references = directory.resolve("legacy-unknown-e2b.json");
        Files.writeString(references, """
                {"allowInsecureE2bForTests":true,"references":{"e2b-old":{"envVariableName":"LEGACY_E2B_FIXTURE",
                "scope":"APP","sourceAppId":11,"providerCode":"e2b","purpose":"e2b-control"}}}
                """);
        var env = Map.of(SandboxControlCredentialAdoptionFactory.REFERENCES_FILE, references.toString(),
                "LEGACY_E2B_FIXTURE", API_KEY);
        var adapter = new SandboxControlCredentialAdoptionFactory().create(env::get);
        var migration = command(source, adapter);
        var manifest = new Manifest(migration.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null)
                .inventory().stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
        assertThat(manifest.authorizations()).hasSize(1);
        var staged = FileParseDeliveryAdoptionFixture.restage(migration, manifest, proof());
        assertThat(staged.state()).as("stage code: %s", staged.code()).isEqualTo("STAGED");
        long attempt = Long.parseLong(staged.attemptId());
        assertThat(migration.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
        assertThat(migration.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
        assertThat(migration.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
    }

    private static void seedUnknown(JdbcTemplate jdbc, String routeSnapshot, Long instance, Long operation,
            String pinnedPhysical, String requestPhysical, SandboxOperationType type, Instant createdAt, boolean historicalJob) {
        var properties = new E2bSandboxProperties();
        properties.setAllowInsecureHttpForTests(true);
        var binding = new E2bProviderBindingCodec(JSON, properties).prepareCreateBinding(
                new SandboxProviderPreparationContext(SCOPE, instance, operation, ROUTE, "original-" + operation,
                        createdAt, createdAt.plusSeconds(30), routeSnapshot),
                new SandboxCreateProviderRequest(instance, TEMPLATE, TEMPLATE, Duration.ofHours(5)));
        var cipher = new SandboxCredentialCipher(new AesGcmCredentialCipher(
                Map.of("v1", Base64.getDecoder().decode(SESSION_KEY)), "v1", new SecureRandom()));
        var protectedBinding = new JsonSandboxProviderBindingStorage(cipher).protect(SCOPE, instance, ROUTE, binding);
        Instant expiresAt = createdAt.plus(Duration.ofHours(5));
        try (var update = new E2bSessionMaterialCodec(JSON).replace(requestPhysical, "e2b.test", "fixture-envd-token",
                "fixture-traffic-token", expiresAt, 1L, binding.digest(), SCOPE, instance)) {
            var session = new JsonSandboxProviderSessionStorage(cipher).protect(SCOPE, instance, binding.digest(), 7L, update.material());
            jdbc.update("""
                    insert into sandbox_instance(id,tenant_id,source_app_id,owner_type,owner_ref,template_code,template_version,
                        template_digest,profile_code,profile_version,profile_digest,provider_code,protocol_version,provider_route_digest,
                        provider_route_snapshot,provider_binding_format,provider_binding_payload,provider_binding_digest,
                        provider_binding_prepared_at,provider_scope_tag,provider_instance_reference,provider_instance_reference_digest,
                        provider_session_format,provider_session_digest,provider_session_payload,provider_session_version,
                        provider_session_fencing_token,provider_session_expires_at,status,fencing_token,expires_at,created_at,updated_at,version_no)
                    values (?,71,11,'TEST',?,'template',1,?,'profile',1,?,'e2b',?,?,cast(? as jsonb),?,?,?,?,?,?,?,?,?,?,1,7,?,?,7,?,?,?,3)
                    """, instance, "legacy-" + instance, TEMPLATE, TEMPLATE, PROTOCOL, ROUTE, routeSnapshot, binding.format(),
                    protectedBinding.payload(), binding.digest(), Timestamp.from(createdAt), binding.providerScopeTag(),
                    pinnedPhysical, digest(pinnedPhysical), session.materialFormat(), session.sessionDigest(), session.payload(),
                    Timestamp.from(expiresAt), type == SandboxOperationType.SANDBOX_PAUSE ? "PAUSING" : "TERMINATING",
                    Timestamp.from(expiresAt), Timestamp.from(createdAt), Timestamp.from(createdAt));
        }
        var reference = new SandboxProviderInstanceReference(requestPhysical);
        String request = new SandboxProviderRequestCodec(JSON).encode(type, type == SandboxOperationType.SANDBOX_PAUSE
                ? new SandboxPauseProviderRequest(reference) : new SandboxKillProviderRequest(reference));
        jdbc.update("""
                insert into sandbox_operation(id,tenant_id,source_app_id,sandbox_id,operation_type,status,idempotency_key,
                    request_json,request_digest,error_code,error_category,error_message,error_retryable,fencing_token,created_at,
                    updated_at,version_no,provider_effect_phase,provider_effect_reference_digest,provider_effect_version,
                    requested_by_type,requested_by_id,request_reason)
                values(?,71,11,?,?,'UNKNOWN',?,cast(? as jsonb),?,'SANDBOX_E2B_HTTP_503','ACCEPTANCE_UNKNOWN','fixture',false,
                       2,?,?,2,'CONTROL_PLANE_PENDING',?,1,'SYS_USER',1,?)
                """, operation, instance, type.name(), "original-" + operation, request, digest(request),
                Timestamp.from(createdAt), Timestamp.from(createdAt.plusSeconds(2)), digest(requestPhysical), type.name());
        if (historicalJob) {
            jdbc.update("""
                    insert into async_job(job_id,tenant_id,source_app_id,execution_scope,job_type,biz_type,biz_id,idempotency_key,
                        trigger_mode,status,payload,result_payload,max_attempts,attempts,next_run_at,started_at,finished_at,
                        created_at,updated_at,requested_by_type,version_no)
                    values(?,71,11,'APP','sandbox.operation.delivery','sandbox_operation',?,?,'SCHEDULED','SUCCEEDED',
                        jsonb_build_object('operationId',cast(? as text)),
                        jsonb_build_object('operationId',cast(? as text),'operationStatus','UNKNOWN'),1,1,?,?,?,?,?,'SYSTEM',2)
                    """, operation + 500, operation.toString(), "sandbox-delivery-" + operation, operation.toString(),
                    operation.toString(), Timestamp.from(createdAt), Timestamp.from(createdAt.plusSeconds(1)),
                    Timestamp.from(createdAt.plusSeconds(2)), Timestamp.from(createdAt), Timestamp.from(createdAt.plusSeconds(2)));
        }
    }

    private static void reconcile(SandboxGateway sandbox, JdbcTemplate jdbc, long id, String expectedStatus) {
        var previous = jdbc.queryForMap("select version_no,fencing_token from sandbox_operation where id=?", id);
        sandbox.reconcile(new ReconcileSandboxOperationCommand(SCOPE, SandboxActorRef.sysUser(1L), id));
        await().atMost(Duration.ofSeconds(12)).untilAsserted(() -> {
            assertThat(jdbc.queryForMap("select status,version_no,fencing_token from sandbox_operation where id=?", id))
                    .containsEntry("status", expectedStatus)
                    .containsEntry("version_no", ((Long) previous.get("version_no")) + 3)
                    .containsEntry("fencing_token", ((Long) previous.get("fencing_token")) + 3);
        });
    }

    private static List<String> identities(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                select concat_ws(':',o.id,o.tenant_id,o.source_app_id,o.sandbox_id,o.operation_type,o.idempotency_key,
                    o.request_digest,i.provider_route_digest,i.provider_instance_reference_digest)
                from sandbox_operation o join sandbox_instance i on i.id=o.sandbox_id
                where o.id<>405 order by o.id
                """, String.class);
    }

    private static List<String> priorJobFacts(JdbcTemplate jdbc) {
        return jdbc.queryForList("select to_jsonb(j)::text from async_job j where j.job_id in (901,902,904,907) order by j.job_id",
                String.class);
    }

    private static String digest(String value) {
        return SandboxContentDigests.sha256(value.getBytes(StandardCharsets.UTF_8));
    }
}
