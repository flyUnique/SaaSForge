package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.fileparsing.FileParseDeliveryCutover;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.fileparsing.adapter.delivery.JdbcFileParseDeliverySubscriptions;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.command;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class FileParseDeliveryAdoptionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    @TempDir Path directory;
    private DriverManagerDataSource database;
    private JdbcTemplate jdbc;
    private CredentialAdoptionReadiness readiness;

    @BeforeEach
    void initialize() {
        database = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(database);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        readiness = new CredentialAdoptionReadiness(database);
    }

    @Test
    void requiresExplicitInventoryToRefreshTheSeededEmptyProof() throws Exception {
        Path inventory = directory.resolve("old-subscriptions.json");
        Path mapping = Files.writeString(directory.resolve("old-resolver.json"), "{}");
        Path manifest = Files.writeString(directory.resolve("authorization.json"), "{\"authorizations\":[]}");
        var environment = Map.of(FileParseDeliveryAdoptionFactory.INVENTORY, inventory.toString(),
                FileParseDeliveryAdoptionFactory.MATERIAL_MAP, mapping.toString(),
                "SAASFORGE_CREDENTIAL_UPGRADE_JDBC_URL", DATABASE.getJdbcUrl(),
                "SAASFORGE_CREDENTIAL_UPGRADE_USERNAME", DATABASE.getUsername(),
                "SAASFORGE_CREDENTIAL_UPGRADE_PASSWORD", DATABASE.getPassword());
        String[] stage = {"stage", "--batch", FileParseDeliveryCutover.BATCH, "--manifest", manifest.toString(),
                "--execution-reference", "credential-adoption:empty-cli-fixture", "--maintenance-expires-at",
                Instant.now().plusSeconds(180).toString()};
        var output = new ByteArrayOutputStream();
        assertThatThrownBy(() -> FileParseDeliveryCutover.requireReady(readiness, jdbc, new MockEnvironment()))
                .hasMessage("CREDENTIAL_ADOPTION_MISSING");
        Flyway.configure().dataSource(database).load().migrate();
        assertThat(CredentialConsumerAdoptionMain.run(stage, environment::get, new PrintStream(output))).isEqualTo(2);
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("FILE_PARSE_LEGACY_INVENTORY_UNAVAILABLE");
        Files.writeString(inventory, "[]");
        output.reset();
        assertThat(CredentialConsumerAdoptionMain.run(stage, environment::get, new PrintStream(output))).isZero();
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("VERIFIED_EMPTY");
        FileParseDeliveryCutover.requireReady(readiness, jdbc, new MockEnvironment());
        assertThatThrownBy(() -> FileParseDeliveryCutover.requireReady(readiness, jdbc, new MockEnvironment()
                .withProperty("saasforge.file-parsing.delivery.subscriptions[0].code", "legacy-source")))
                .hasMessage("CREDENTIAL_ADOPTION_LEGACY_CONFIGURED");
        assertThat(jdbc.queryForObject("select count(*) from file_parse_delivery_subscription", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Integer.class)).isZero();
    }

    @Test
    void stagesExistingSchemaDrainsOldJobsAndReentersWithSameScopedSubscriptions() throws Exception {
        Flyway.configure().dataSource(database).locations("classpath:db/migration").load().migrate();
        PlatformSchemaFixture.seedScope(database, 2L, 1L);
        PlatformSchemaFixture.seedScope(database, 1L, 2L);
        var inventory = Files.writeString(directory.resolve("old-subscriptions.json"), """
                [{"appId":1,"tenantId":1,"code":"same-code","endpoint":"http://127.0.0.1:9123/callback",
                  "credentialReference":"test:deployed","kinds":["CANDIDATE_READY"],"active":true},
                 {"appId":2,"tenantId":1,"code":"same-code","endpoint":"https://callbacks.example.com/回执?tag=中文",
                  "credentialReference":"test:deployed","kinds":["CANDIDATE_READY"],"active":true},
                 {"appId":1,"tenantId":2,"code":"same-code","endpoint":"https://callbacks.example.com/tenant",
                  "credentialReference":"test:deployed","kinds":["CANDIDATE_READY"],"active":false}]
                """);
        var mapping = Files.writeString(directory.resolve("old-resolver.json"), "{\"test:deployed\":\"FILE_PARSE_TEST_HMAC_BASE64\"}");
        byte[] key = "fixture-hmac-16!".getBytes(StandardCharsets.UTF_8);
        var adapter = FileParseDeliveryAdoptionFixture.source(inventory, mapping, key);
        var command = command(database, adapter);
        assertThat(command.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null).code()).isNotNull();
        var manifest = new Manifest(adapter.inventory(jdbc).stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
        insertLegacyJob("PENDING");
        var preflight = command.run(Phase.PREFLIGHT, manifest, null, null);
        assertThat(preflight.ready()).isTrue();
        assertThat(preflight.inventory()).hasSize(3);
        assertThat(FileParseDeliveryAdoptionFixture.restage(command, manifest, proof()).code()).isEqualTo("SOURCE_NOT_QUIESCENT");
        assertThatThrownBy(() -> FileParseDeliveryCutover.requireReady(readiness, jdbc, new MockEnvironment()))
                .hasMessage("FILE_PARSE_LEGACY_DELIVERY_NOT_DRAINED");
        jdbc.update("update async_job set status='SUCCEEDED' where job_id=70001");
        var historical = jdbc.queryForObject("select payload::text from async_job where job_id=70001", String.class);
        var stage = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
        assertThat(stage.state()).isEqualTo("STAGED");
        long attempt = Long.parseLong(stage.attemptId());
        assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
        var rows = new JdbcFileParseDeliverySubscriptions(jdbc);
        var first = rows.findByCode(1L, 1L, "same-code").orElseThrow();
        var otherApp = rows.findByCode(2L, 1L, "same-code").orElseThrow();
        var otherTenant = rows.findByCode(1L, 2L, "same-code").orElseThrow();
        assertThat(first.definition().allowLoopbackHttp()).isTrue();
        assertThat(first.importedLoopbackEndpointDigest()).isEqualTo(first.definition().endpointDigest());
        assertThat(jdbc.queryForObject("""
                select v.symmetric_signing_key_bytes from credential_binding b join credential_version v
                    on v.credential_id=b.credential_id and v.app_id=b.app_id and v.tenant_id=b.tenant_id
                where b.id=? and v.material_version=1
                """, Integer.class, first.bindingId())).isEqualTo(16);
        assertThat(otherApp.definition().endpoint().toString()).isEqualTo(
                "https://callbacks.example.com/%E5%9B%9E%E6%89%A7?tag=%E4%B8%AD%E6%96%87");
        assertThat(otherApp.definition().allowLoopbackHttp()).isFalse();
        assertThat(otherTenant.definition().active()).isFalse();
        assertThat(List.of(first.id(), otherApp.id(), otherTenant.id())).doesNotHaveDuplicates();
        assertThat(rows.page(2L, 1L, 0, 1).items()).containsExactly(otherApp);
        assertThat(rows.page(1L, 2L, 0, 1).total()).isEqualTo(1);
        assertThat(rows.page(1L, 1L, 1, 1).items()).isEmpty();
        assertThat(rows.find(2L, 1L, first.id())).isEmpty();
        assertThat(rows.find(1L, 2L, first.id())).isEmpty();
        assertThatThrownBy(() -> jdbc.update("update file_parse_delivery_subscription set tenant_id=2 where id=?", first.id()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update file_parse_delivery_subscription set active=false where id=?", first.id()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).reentry()).isTrue();
        assertThat(rows.findByCode(1L, 1L, "same-code")).contains(first);
        assertThat(jdbc.queryForMap("""
                select created_by_type, created_by_id, created_execution_reference
                from file_parse_delivery_subscription where id=?
                """, first.id())).containsEntry("created_by_type", "SYSTEM").containsEntry("created_by_id", null)
                .containsEntry("created_execution_reference", "credential-adoption:file-parse-fixture");
        assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
        assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
        assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
        FileParseDeliveryCutover.requireReady(readiness, jdbc, new MockEnvironment());
        assertThat(jdbc.queryForObject("select payload::text from async_job where job_id=70001", String.class)).isEqualTo(historical);
        jdbc.update("update async_job set status='WAITING_RETRY' where job_id=70001");
        assertThatThrownBy(() -> FileParseDeliveryCutover.requireReady(readiness, jdbc, new MockEnvironment()))
                .hasMessage("FILE_PARSE_LEGACY_DELIVERY_NOT_DRAINED");
    }

    private void insertLegacyJob(String status) {
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,job_type,biz_type,biz_id,idempotency_key,
                    trigger_mode,status,payload,max_attempts,next_run_at,created_at,updated_at,requested_by_type,execution_scope)
                values(70001,1,1,'FILE_PARSE_COMPLETION_DELIVERY','FILE_PARSE_COMPLETION_DELIVERY','3001',
                    'file-parse-delivery:event-old:same-code','SCHEDULED',?,
                    '{"eventId":"event-old","eventType":"file-parsing.candidate-ready","subscriptionCode":"same-code","canonicalBody":"{}"}',
                    5,now(),now(),now(),'SYSTEM','APP')
                """, status);
    }
}
