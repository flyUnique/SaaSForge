package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.smtp.SmtpCredentialCutover;
import io.saasforge.notification.adapter.channel.email.EmailChannelProperties;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class SmtpCredentialAdoptionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    @TempDir Path files;

    @Test
    void verifiesApprovedDeploymentMaterialAndPreservesPendingAndTerminalHistory() throws Exception {
        var database = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var jdbc = new JdbcTemplate(database);
        Flyway.configure().dataSource(database).locations("classpath:db/migration").load().migrate();
        var factory = ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream().map(ServiceLoader.Provider::get)
                .filter(f -> f.batchCode().equals(SmtpCredentialCutover.BATCH)).findFirst().orElseThrow();
        var readiness = new CredentialAdoptionReadiness(database);
        var properties = new EmailChannelProperties();
        SmtpCredentialCutover.requireReady(readiness, properties, new MockEnvironment(), jdbc);
        jdbc.update("""
                insert into message_request(id,tenant_id,source_app_id,request_source,message_type,biz_type,biz_id,idempotency_key,
                    status,created_by_type,execution_reference,created_at,updated_at)
                values(881,1,1,'SYSTEM','OPERATIONS','fixture','1','fixture','CREATED','SYSTEM','smtp-fixture',now(),now())
                """);
        jdbc.update("""
                insert into message_delivery(id,tenant_id,request_id,channel,template_id,template_code,template_version,
                    recipient_type,recipient_id,subject_snapshot,body_snapshot,status,provider_code,provider_message_id,created_at,updated_at)
                values(882,1,881,'EMAIL',884,'legacy-mail',1,'EMAIL_ADDRESS','smtp-test@example.com','queued subject',
                    'original queued body','PENDING',null,null,now(),now()),
                    (883,1,881,'EMAIL',884,'legacy-mail',1,'EMAIL_ADDRESS','smtp-test@example.com','sent subject',
                    'original sent body','SENT','fixture-mail','saasforge-email-883',now(),now())
                """);
        var disabled = factory.create(Map.of("NOTIFICATION_EMAIL_ENABLED", "false")::get);
        assertThat(FileParseDeliveryAdoptionFixture.command(database, disabled)
                .run(Phase.PREFLIGHT, new Manifest(List.of()), null, null).code())
                .isEqualTo("SMTP_LEGACY_ELIGIBLE_CONNECTION_MISSING");

        Path inventory = files.resolve("legacy.json");
        Path password = files.resolve("password");
        Files.writeString(password, "fixture-file-password\n");
        Files.writeString(inventory, new JsonMapper().writeValueAsString(new SmtpCredentialAdoptionFactory.LegacyDeployment(
                true, "fixture-mail", "smtp.example.com", 465, true, false, true,
                new SmtpCredentialAdoptionFactory.Reference("SMTP_TEST_USER", null),
                new SmtpCredentialAdoptionFactory.Reference(null, password.toString()))));
        var source = factory.create(Map.of(SmtpCredentialCutover.INVENTORY, inventory.toString(),
                "SMTP_TEST_USER", "fixture-env-user")::get);
        var command = FileParseDeliveryAdoptionFixture.command(database, source);
        var manifest = new Manifest(source.inventory(jdbc).stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
        var original = deliveries(jdbc);
        assertThat(command.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null).code()).isEqualTo("MANIFEST_MISMATCH");
        assertThat(command.run(Phase.PREFLIGHT, manifest, null, null).ready()).isTrue();
        var stage = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
        assertThat(stage.state()).isEqualTo("STAGED");
        Long attempt = Long.valueOf(stage.attemptId());
        assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
        assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).reentry()).isTrue();
        Files.writeString(password, "fixture-drifted-value\n");
        assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).code()).isEqualTo("MATERIAL_CHANGED");
        Files.writeString(password, "fixture-file-password\n");
        assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
        assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
        assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
        assertThat(deliveries(jdbc)).isEqualTo(original);
        assertThat(jdbc.queryForObject("select smtp_connection_revision from message_delivery where id=882", Long.class))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("select smtp_connection_revision from message_delivery where id=883", Long.class)).isNull();
        assertThat(jdbc.queryForMap("""
                select s.owner_scope,s.app_id,s.connection_revision,b.authentication_scheme,b.fixed_material_version
                from notification_smtp_credential_binding s join credential_binding b on b.id=s.binding_id
                """)).containsEntry("owner_scope", "GLOBAL").containsEntry("app_id", null)
                .containsEntry("connection_revision", 1L).containsEntry("authentication_scheme", "USERNAME_PASSWORD")
                .containsEntry("fixed_material_version", 1L);
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
        var passwordOnly = factory.create(Map.of("NOTIFICATION_EMAIL_ENABLED", "true",
                "NOTIFICATION_EMAIL_PROVIDER_CODE", "fixture-mail", "NOTIFICATION_EMAIL_PASSWORD", "fixture-password")::get);
        org.junit.jupiter.api.Assertions.assertAll(
                () -> assertThat(passwordOnly.inventory(jdbc)).singleElement().satisfies(item ->
                        assertThat(item.materialAvailable()).as("the old application YAML supplied the SMTP username").isTrue()),
                () -> assertThatThrownBy(() -> SmtpCredentialCutover.requireReady(readiness, properties, new MockEnvironment(), jdbc))
                        .hasMessage("SMTP_PINNED_CONNECTION_UNAVAILABLE")
        );
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(database));
        transaction.executeWithoutResult(status -> {
            var grant = passwordOnly.inventory(jdbc).getFirst().authorization();
            assertThat(passwordOnly.readMaterial(jdbc, grant)).isInstanceOfSatisfying(
                    io.saasforge.credential.core.model.CredentialMaterial.UsernamePassword.class,
                    material -> assertThat(material.username()).isEqualTo("notification@saasforge.example"));
        });
        properties.setEnabled(true);
        properties.setConnectionId(2026110917000001L);
        properties.setOwnerScope(io.saasforge.metadata.MetadataScope.GLOBAL);
        properties.setHost("smtp.example.com");
        properties.setProviderCode("fixture-mail");
        properties.setPort(465);
        SmtpCredentialCutover.requireReady(readiness, properties, new MockEnvironment(), jdbc);
        properties.setHost("different.example.com");
        assertThatThrownBy(() -> SmtpCredentialCutover.requireReady(readiness, properties, new MockEnvironment(), jdbc))
                .hasMessage("SMTP_PINNED_CONNECTION_UNAVAILABLE");
        properties.setHost("smtp.example.com");
        properties.setSslEnabled(false);
        properties.setStartTlsEnabled(true);
        assertThatThrownBy(() -> SmtpCredentialCutover.requireReady(readiness, properties, new MockEnvironment(), jdbc))
                .hasMessage("SMTP_PINNED_CONNECTION_UNAVAILABLE");
        properties.setSslEnabled(true);
        properties.setStartTlsEnabled(false);
        properties.setConnectionRevision(2L);
        assertThatThrownBy(() -> SmtpCredentialCutover.requireReady(readiness, properties, new MockEnvironment(), jdbc))
                .hasMessage("SMTP_PINNED_CONNECTION_UNAVAILABLE");
        properties.setConnectionRevision(1L);
        properties.setOwnerScope(io.saasforge.metadata.MetadataScope.APP);
        properties.setOwnerAppId(1L);
        assertThatThrownBy(() -> SmtpCredentialCutover.requireReady(readiness, properties, new MockEnvironment(), jdbc))
                .hasMessage("SMTP_PINNED_CONNECTION_UNAVAILABLE");
        properties.setOwnerScope(io.saasforge.metadata.MetadataScope.GLOBAL);
        properties.setOwnerAppId(null);

        // Fenced DATA is recoverable without a live provider. Terminal history also remains readable.
        jdbc.update("""
                update message_delivery set status='SENDING',smtp_data_version=0,
                    smtp_data_reference='async-job:12:attempt:1',smtp_data_at=now() where id=882
                """);
        properties.setEnabled(false);
        SmtpCredentialCutover.requireReady(readiness, properties, new MockEnvironment(), jdbc);
        assertThatThrownBy(() -> SmtpCredentialCutover.requireReady(readiness, properties,
                new MockEnvironment().withProperty("NOTIFICATION_EMAIL_PASSWORD_FILE", password.toString()), jdbc))
                .hasMessage("CREDENTIAL_ADOPTION_LEGACY_CONFIGURED");
        assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
        assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).code()).isEqualTo("PHASE_INVALID");
    }

    private static List<Map<String, Object>> deliveries(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                select id,tenant_id,request_id,subject_snapshot,body_snapshot,status,provider_code,provider_message_id,version_no
                from message_delivery order by id
                """);
    }
}
