package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialCutover;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialCutover.LEGACY_PREFIX;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class WrappedSmsCredentialAdoptionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void importsTheExactSharedLegacySourceIntoSeparateRoutesWithoutChangingQueuedOrHistoricalRows() {
        var database = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var jdbc = new JdbcTemplate(database);
        var flyway = Flyway.configure().dataSource(database).locations("classpath:db/migration").load();
        flyway.migrate();
        var readiness = new CredentialAdoptionReadiness(database);
        assertThat(readiness.status(WrappedSmsCredentialCutover.BATCH, WrappedSmsCredentialCutover.STAGE, false))
                .isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);
        var factory = ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream().map(ServiceLoader.Provider::get)
                .filter(candidate -> candidate.batchCode().equals(WrappedSmsCredentialCutover.BATCH)).findFirst().orElseThrow();
        var legacy = new HashMap<>(Map.of(LEGACY_PREFIX + "ENABLED", "true", LEGACY_PREFIX + "GLOBAL_ENABLED", "true",
                LEGACY_PREFIX + "ENDPOINT", "https://sms.example.invalid/sendSyncSms", LEGACY_PREFIX + "API_CODE", "TEST_API_CODE",
                LEGACY_PREFIX + "GLOBAL_ENDPOINT", "https://sms.example.invalid/sendBatchMessageToGlobe",
                LEGACY_PREFIX + "GLOBAL_API_CODE", "TEST_GLOBAL_API_CODE", LEGACY_PREFIX + "GLOBAL_FROM", "Fixture",
                LEGACY_PREFIX + "TOKEN", "synthetic-legacy-wrapper-key"));
        var adapter = factory.create(legacy::get);
        var manifest = new Manifest(adapter.inventory(jdbc).stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
        assertThat(manifest.authorizations()).hasSize(2)
                .extracting(item -> item.binding().policy().securityConfigurationDigest()).doesNotHaveDuplicates();
        assertThat(manifest.authorizations()).extracting(item -> item.binding().policy().target().identity())
                .containsOnly("https://sms.example.invalid:443");
        var command = FileParseDeliveryAdoptionFixture.command(database, adapter);
        assertThat(command.run(Phase.PREFLIGHT, manifest, null, null).ready()).isTrue();
        assertThat(command.run(Phase.VERIFY, manifest, proof(), 1L).code()).isEqualTo("PHASE_INVALID");
        jdbc.update("""
                insert into message_request(id,tenant_id,source_app_id,request_source,message_type,biz_type,biz_id,idempotency_key,
                    status,created_by_type,execution_reference,created_at,updated_at)
                values(881,1,1,'SYSTEM','OPERATIONS','fixture','1','fixture','CREATED','SYSTEM','sms-fixture',now(),now())
                """);
        jdbc.update("""
                insert into message_delivery(id,tenant_id,request_id,channel,template_id,template_code,template_version,
                    recipient_type,recipient_id,body_snapshot,status,provider_code,provider_status,created_at,updated_at)
                values(882,1,881,'SMS',884,'legacy-sms',1,'PHONE_NUMBER','fixture','queued','SENDING',null,null,now(),now()),
                    (883,1,881,'SMS',884,'legacy-sms',1,'PHONE_NUMBER','fixture','sent','SENT','aliyun-global-sms','200',now(),now())
                """);
        assertThat(FileParseDeliveryAdoptionFixture.restage(command, manifest, proof()).code()).isEqualTo("SOURCE_NOT_QUIESCENT");
        jdbc.update("update message_delivery set status='PENDING' where id=882");
        var original = deliveries(jdbc);
        assertThat(command.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null).code()).isEqualTo("MANIFEST_MISMATCH");
        var stage = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
        assertThat(stage.state()).isEqualTo("STAGED");
        Long attempt = Long.valueOf(stage.attemptId());
        assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
        assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).reentry()).isTrue();
        legacy.put(LEGACY_PREFIX + "TOKEN", "synthetic-drifted-wrapper-key");
        assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).code()).isEqualTo("MATERIAL_CHANGED");
        legacy.put(LEGACY_PREFIX + "TOKEN", "synthetic-legacy-wrapper-key");
        assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
        assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
        legacy.remove(LEGACY_PREFIX + "TOKEN");
        assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
        assertThat(deliveries(jdbc)).isEqualTo(original);
        assertThat(readiness.status(WrappedSmsCredentialCutover.BATCH, WrappedSmsCredentialCutover.STAGE, false))
                .isEqualTo(CredentialAdoptionReadiness.Status.CUTOVER);
        assertThat(jdbc.queryForList("""
                select s.provider_id,s.owner_scope,s.app_id,b.authentication_scheme,b.fixed_material_version,b.credential_id
                from notification_wrapped_sms_credential_binding s join credential_binding b on b.id=s.binding_id
                order by s.provider_id
                """)).hasSize(2).allSatisfy(row -> assertThat(row)
                        .containsEntry("owner_scope", "GLOBAL").containsEntry("app_id", null)
                        .containsEntry("authentication_scheme", "API_KEY").containsEntry("fixed_material_version", null))
                .extracting(row -> row.get("credential_id")).doesNotHaveDuplicates();
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
    }

    private static List<Map<String, Object>> deliveries(JdbcTemplate jdbc) {
        return jdbc.queryForList("select * from message_delivery order by id");
    }
}
