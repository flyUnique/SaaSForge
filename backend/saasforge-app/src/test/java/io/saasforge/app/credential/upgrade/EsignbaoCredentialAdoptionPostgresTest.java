package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget;
import io.saasforge.app.credential.esignbao.ManagedEsignbaoConfiguration;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.command;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;

class EsignbaoCredentialAdoptionPostgresTest {
    @TempDir Path directory;

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void oneEffectiveLegacyKeyCreatesSeparatePurposeBindingsAndExactOldFlowPin(String image) throws Exception {
        try (var postgres = new PostgreSQLContainer(image)) {
            postgres.start();
            var database = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            var jdbc = new JdbcTemplate(database);
            var factory = ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream().map(ServiceLoader.Provider::get)
                    .filter(source -> source.batchCode().equals(ManagedEsignbaoConfiguration.BATCH)).findFirst().orElseThrow();
            Path config = directory.resolve("effective-" + image.substring(9, 11) + ".json");
            Path secret = directory.resolve("key-" + image.substring(9, 11));
            Files.writeString(secret, "synthetic-predecessor-secret\n");
            var adapter = factory.create(Map.of(EsignbaoCredentialAdoptionFactory.EFFECTIVE_CONFIG, config.toString())::get);
            Flyway.configure().dataSource(database).load().migrate();
            insertFlow(jdbc, 991L, "COMPLETED_PENDING_ARCHIVE", "original-provider-flow", "original-provider-file");
            insertFlow(jdbc, 992L, "COMPLETED", "historical-terminal-flow", "terminal-provider-file");
            var original = jdbc.queryForList("select * from esign_flow order by id");
            var oldHistory = jdbc.queryForList("select * from flyway_schema_history order by installed_rank");
            var flow = new EsignbaoCredentialAdoptionFactory.FlowProof(1L, 1L, 991L, 7L,
                    "original-provider-flow", "original-provider-file");
            var settings = new EsignbaoCredentialTarget.Configuration(5000, 60_000, 5000, 4096, Set.of(), Set.of(), true);
            var deployment = new EsignbaoCredentialAdoptionFactory.EffectiveDeployment("esignbao", "fixture-vendor",
                    "https://esignbao.example.test", "https://saasforge.example.test/api/v1/esign/providers/esignbao/callback",
                    1L, settings, new EsignbaoCredentialAdoptionFactory.Reference(null, secret.toString()),
                    null, List.of(1L), List.of(flow));
            Files.writeString(config, new JsonMapper().writeValueAsString(deployment));
            var command = command(database, adapter);
            var preflight = command.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null);
            assertThat(preflight.code()).isEqualTo("MANIFEST_MISMATCH");
            assertThat(preflight.inventory()).hasSize(2).allMatch(CredentialAdoptionSource.InventoryItem::materialAvailable);
            assertThat(preflight.toString()).doesNotContain("synthetic-predecessor-secret", secret.toString());
            assertThat(jdbc.queryForList("select * from flyway_schema_history order by installed_rank")).isEqualTo(oldHistory);
            var manifest = new Manifest(preflight.inventory().stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            var staged = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
            assertThat(staged.state()).as(staged.code()).isEqualTo("STAGED");
            Long attempt = Long.valueOf(staged.attemptId());
            var imported = command.run(Phase.IMPORT, manifest, proof(), attempt);
            assertThat(imported.state()).as(imported.code()).isEqualTo("IMPORTED");
            assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).reentry()).isTrue();
            Files.writeString(secret, "synthetic-source-drift\n");
            assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).code()).isEqualTo("MATERIAL_CHANGED");
            Files.writeString(secret, "synthetic-predecessor-secret\n");
            assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
            jdbc.update("update esign_flow set version_no=8 where id=991");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).code()).isEqualTo("ESIGNBAO_LEGACY_FLOWS_CHANGED");
            assertThat(jdbc.queryForObject("select count(*) from esignbao_provider_selection", Long.class)).isZero();
            jdbc.update("update esign_flow set version_no=7 where id=991");
            var cutover = command.run(Phase.CUTOVER, manifest, proof(), attempt);
            assertThat(cutover.state()).as(cutover.code()).isEqualTo("CUTOVER");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
            assertThat(new CredentialAdoptionReadiness(database)
                    .status(adapter.batchCode(), adapter.stageVersion(), false)).isEqualTo(CredentialAdoptionReadiness.Status.CUTOVER);
            assertThat(jdbc.queryForList("""
                    select use_purpose from credential_binding where consumer_type='ESIGNBAO_PROVIDER' order by use_purpose
                    """, String.class)).containsExactly("ESIGNBAO_CALLBACK_HMAC", "ESIGNBAO_OUTBOUND_HMAC");
            assertThat(jdbc.queryForObject("""
                    select count(distinct credential_id) from credential_binding where consumer_type='ESIGNBAO_PROVIDER'
                    """, Long.class)).isEqualTo(2L);
            assertThat(jdbc.queryForMap("""
                    select p.owner_id,p.source_app_id,p.tenant_id,b.use_purpose from esignbao_execution_pin p
                    join credential_binding b on b.id=p.binding_id
                    """)).containsEntry("owner_id", 991L).containsEntry("source_app_id", 1L).containsEntry("tenant_id", 1L)
                    .containsEntry("use_purpose", "ESIGNBAO_OUTBOUND_HMAC");
            assertThat(jdbc.queryForList("select * from esign_flow order by id")).isEqualTo(original);
            assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
            assertThat(jdbc.queryForList("select * from flyway_schema_history order by installed_rank limit ?",
                    oldHistory.size())).isEqualTo(oldHistory);
        }
    }

    private static void insertFlow(JdbcTemplate jdbc, long id, String status, String providerFlow, String providerFile) {
        jdbc.update("""
                insert into esign_flow(id,tenant_id,source_app_id,provider,flow_no,biz_type,biz_id,source_file_code,
                    status,idempotency_key,provider_flow_id,provider_file_id,created_at,updated_at,version_no)
                values(?,1,1,'ESIGNBAO',?,'fixture',?,'original-source',?,?,?,?,clock_timestamp(),clock_timestamp(),7)
                """, id, "ESIGN-" + id, Long.toString(id), status, "original-" + id, providerFlow, providerFile);
    }
}
