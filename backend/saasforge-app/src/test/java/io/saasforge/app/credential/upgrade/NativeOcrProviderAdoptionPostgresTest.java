package io.saasforge.app.credential.upgrade;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.Map;
import java.util.ServiceLoader;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;

class NativeOcrProviderAdoptionPostgresTest {
    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void importsEffectiveOriginalSpringCredentialsIntoFixedNativeRevisions(String image) {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            Flyway.configure().dataSource(source).load().migrate();
            var jdbc = new JdbcTemplate(source);
            assertThat(jdbc.queryForObject("""
                    select count(*) from flyway_schema_history where success and version <= '20261117102501'
                    """, Long.class)).isEqualTo(2);
            var factory = ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream()
                    .map(ServiceLoader.Provider::get).filter(value -> value.batchCode().equals("OCR_NATIVE_PROVIDER"))
                    .findFirst().orElseThrow(() -> new AssertionError("Native OCR adoption source is not registered"));
            var adapter = factory.create(new CredentialAdoptionEnvironment(Map.of(
                    "OCR_ENABLED", "true", "OCR_ALIYUN_ACCESS_KEY_ID", "fixture-legacy-ali-id",
                    "OCR_ALIYUN_ACCESS_KEY_SECRET", "fixture-legacy-ali-secret",
                    "OCR_TENCENT_SECRET_ID", "fixture-shadowed-tc-id",
                    "OCR_TENCENT_SECRET_KEY", "fixture-shadowed-tc-secret",
                    "SPRING_APPLICATION_JSON", """
                            {"saasforge":{"ocr":{"tencent":{"secret-id":"fixture-effective-tc-id",
                              "secret-key":"fixture-effective-tc-secret","region":"ap-hongkong"}}}}
                            """)));
            Flyway.configure().dataSource(source).load().migrate();
            var manifest = new CredentialConsumerAdoptionCommand.Manifest(adapter.inventory(jdbc).stream()
                    .map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            assertThat(manifest.authorizations()).hasSize(2);
            new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(status -> {
                adapter.inventory(jdbc);
                var tencent = manifest.authorizations().stream().filter(value ->
                        value.binding().scheme().name().equals("TENCENT_ACCESS_KEY")).findFirst().orElseThrow();
                var effective = (io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey) adapter.readMaterial(jdbc, tencent);
                assertThat(effective.accessKeyId().equals("fixture-effective-tc-id")
                        && effective.secretAccessKey().equals("fixture-effective-tc-secret")).isTrue();
            });
            var partial = factory.create(new CredentialAdoptionEnvironment(Map.of("OCR_ENABLED", "true", "OCR_PROVIDER", "aliyun",
                    "OCR_ALIYUN_ACCESS_KEY_ID", "fixture-incomplete-id", "OCR_ALIYUN_ACCESS_KEY_SECRET", "fixture-incomplete-secret",
                    "OCR_ALIYUN_SESSION_TOKEN", "fixture-incomplete-token")));
            assertThat(partial.inventory(jdbc)).singleElement().satisfies(item -> assertThat(item.materialAvailable()).isFalse());
            var command = FileParseDeliveryAdoptionFixture.command(source, adapter);
            assertThat(command.run(Phase.PREFLIGHT, manifest, null, null).ready()).isTrue();
            var staged = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
            assertThat(staged.state()).as(staged.code()).isEqualTo("STAGED");
            Long attempt = Long.valueOf(staged.attemptId());
            assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
            assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
            assertThat(jdbc.queryForList("""
                    select r.cloud_vendor||':'||r.region||':'||b.authentication_scheme
                    from ocr_native_provider_registration r join credential_binding b on b.id=r.binding_id
                    where r.owner_scope='GLOBAL' and r.state='ACTIVE' and b.fixed_material_version=1
                    order by r.cloud_vendor
                    """, String.class)).containsExactly("ALIYUN:cn-hangzhou:ALIYUN_ACCESS_KEY", "TENCENT:ap-hongkong:TENCENT_ACCESS_KEY");
            assertThat(jdbc.queryForObject("select count(*) from ocr_native_provider_dispatch", Long.class)).isZero();
        }
    }
}
