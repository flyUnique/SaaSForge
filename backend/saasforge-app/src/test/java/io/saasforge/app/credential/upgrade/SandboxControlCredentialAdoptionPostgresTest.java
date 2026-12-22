package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.sandbox.SandboxControlRoutes;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.command;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class SandboxControlCredentialAdoptionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(
            System.getProperty("saasforge.sandboxAdoption.postgresImage", "postgres:16-alpine"));
    private static final String TEMPLATE = "sha256:" + "a".repeat(64);
    private static final String E2B = """
            {"controlBaseUri":"https://api.e2b.app","apiKeyReference":"e2b-app","templateId":"template-v1"}
            """;
    private static final String OPEN = """
            {"apiBaseUri":"HTTPS://sandbox.invalid/tenant:ops/v1","authMode":"API_KEY","credentialRef":"open-platform",
             "runtimeProfile":"fixture","runtimeImageDigest":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
             "runtimePort":"8080","namespace":"fixture"}
            """;

    @TempDir Path directory;

    @Test
    void importsLivePinnedDisabledVersionAndPreservesUnknownWhileExcludingUnusedHistory() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var flyway = Flyway.configure().dataSource(source).load();
        int pending = flyway.info().pending().length;
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(pending);
        PlatformSchemaFixture.seedScope(source, 11L, 71L);
        PlatformSchemaFixture.seedScope(source, 22L, 72L);
        var jdbc = new JdbcTemplate(source);
        var values = seedLegacySources(jdbc, directory);
        var routeFacts = jdbc.queryForList("select to_jsonb(r)::text from sandbox_provider_route r order by id", String.class);
        var before = jdbc.queryForObject("select to_jsonb(o)::text from sandbox_operation o where id=401", String.class);

        var factory = ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream().map(ServiceLoader.Provider::get)
                .filter(item -> item.batchCode().equals(SandboxControlRoutes.TYPE)).findFirst().orElseThrow();
        var missing = factory.create(name -> name.equals("OPEN_TEST_ONLY") ? null : values.get(name));
        var adapter = factory.create(values::get);
        var preflight = command(source, adapter).run(Phase.PREFLIGHT, new Manifest(List.of()), null, null);
        assertThat(preflight.inventory()).extracting(item -> item.authorization().source().resourceId())
                .containsExactly(101L, 102L, 201L);
        assertThat(missing.inventory(jdbc)).filteredOn(item -> !item.materialAvailable())
                .extracting(item -> item.authorization().source().resourceId()).containsExactly(201L);
        var manifest = new Manifest(preflight.inventory().stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
        var migration = command(source, adapter);
        var staged = FileParseDeliveryAdoptionFixture.restage(migration, manifest, proof());
        assertThat(staged.state()).as("stage code: %s", staged.code()).isEqualTo("STAGED");
        var readiness = new CredentialAdoptionReadiness(source);
        assertThatThrownBy(() -> readiness.requireReady(SandboxControlRoutes.TYPE, SandboxControlRoutes.STAGE, false))
                .hasMessage("CREDENTIAL_ADOPTION_UNVERIFIED");
        long attempt = Long.parseLong(staged.attemptId());
        assertThat(migration.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
        assertThat(migration.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
        var cutover = migration.run(Phase.CUTOVER, manifest, proof(), attempt);
        assertThat(cutover.state()).as("cutover result %s", cutover.code()).isEqualTo("CUTOVER");
        assertThat(migration.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
        readiness.requireReady(SandboxControlRoutes.TYPE, SandboxControlRoutes.STAGE, false);
        new SandboxControlRoutes(jdbc, false).requireComplete();
        assertThat(jdbc.queryForList("""
                select concat(s.id,':',s.scope,':',b.fixed_material_version)
                from sandbox_provider_credential s join credential_binding b on b.id=s.binding_id order by s.id
                """, String.class)).containsExactly("101:APP:1", "102:APP:1", "201:GLOBAL:1");
        assertThat(jdbc.queryForList("select to_jsonb(r)::text from sandbox_provider_route r order by id", String.class)).isEqualTo(routeFacts);
        assertThat(jdbc.queryForObject("select to_jsonb(o)::text from sandbox_operation o where id=401", String.class)).isEqualTo(before);
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where connamespace=current_schema()::regnamespace and contype='f'",
                Long.class)).isZero();
    }

    static Map<String, String> seedLegacySources(JdbcTemplate jdbc, Path directory) throws Exception {
        route(jdbc, 101, 11L, true, "e2b", E2B);
        route(jdbc, 102, 11L, false, "e2b", E2B);
        route(jdbc, 103, 11L, false, "e2b", E2B);
        route(jdbc, 201, null, true, "opensandbox", OPEN);
        route(jdbc, 202, null, true, "opensandbox",
                OPEN.replace("\"API_KEY\",\"credentialRef\":\"open-platform\"", "\"NONE\"")
                        .replace("HTTPS://sandbox.invalid/tenant:ops/v1", "http://127.0.0.1:19003/native"));
        jdbc.update("""
                insert into sandbox_instance(id,tenant_id,source_app_id,owner_type,owner_ref,template_code,template_version,
                    template_digest,profile_code,profile_version,profile_digest,provider_code,protocol_version,provider_route_digest,
                    provider_route_snapshot,provider_session_version,status,fencing_token,expires_at,created_at,updated_at,version_no)
                select 301,71,11,'TEST','legacy-unknown','template',1,template_digest,'profile',1,template_digest,provider_code,
                    protocol_version,route_digest,route_snapshot || '{"executionPolicy":{"networkAllowed":false,"backgroundProcessAllowed":false}}'::jsonb,
                    0,'TERMINATED',3,now(),now(),now(),0 from sandbox_provider_route where id=102
                """);
        jdbc.update("""
                insert into sandbox_operation(id,tenant_id,source_app_id,sandbox_id,operation_type,status,idempotency_key,request_json,
                    request_digest,fencing_token,created_at,updated_at,version_no,provider_effect_phase,provider_effect_reference_digest,provider_effect_version)
                values(401,71,11,301,'SANDBOX_KILL','UNKNOWN','original-unknown','{}',?,2,now(),now(),0,'RECONCILING',?,1)
                """, TEMPLATE, TEMPLATE);
        var path = directory.resolve("legacy-sandbox-references.json");
        Files.writeString(path, """
                {"references":{"e2b-app":{"envVariableName":"E2B_TEST_ONLY","scope":"APP","sourceAppId":11,
                "providerCode":"e2b","purpose":"e2b-control"},"open-platform":{"envVariableName":"OPEN_TEST_ONLY",
                "scope":"GLOBAL","providerCode":"opensandbox","purpose":"opensandbox-control"}}}
                """);
        return Map.of(SandboxControlCredentialAdoptionFactory.REFERENCES_FILE, path.toString(),
                "E2B_TEST_ONLY", "fixture-e2b-old-only", "OPEN_TEST_ONLY", "fixture-open-old-only");
    }

    private static void route(JdbcTemplate jdbc, int id, Long app, boolean enabled, String provider, String snapshot) {
        jdbc.update("""
                insert into sandbox_provider_route(id,metadata_scope,app_id,code,route_version,provider_code,protocol_version,
                    route_digest,route_snapshot,enabled,published_at,created_at,updated_at,version_no,created_by_type,updated_by_type,
                    template_scope,template_code,template_version,template_digest)
                values(?,?,?,?,1,?,'fixture-v1',?,cast(? as jsonb),?,now(),now(),now(),0,'SYSTEM','SYSTEM','GLOBAL','template',1,?)
                """, id, app == null ? "GLOBAL" : "APP", app, "legacy-" + id, provider, "sha256:%064x".formatted(id),
                snapshot, enabled, TEMPLATE);
    }
}
