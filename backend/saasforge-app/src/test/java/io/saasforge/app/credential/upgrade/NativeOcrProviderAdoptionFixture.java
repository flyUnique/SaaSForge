package io.saasforge.app.credential.upgrade;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.Clock;
import java.util.Map;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;

public final class NativeOcrProviderAdoptionFixture {
    private NativeOcrProviderAdoptionFixture() { }

    public static void migrate(Flyway flyway, Map<String, String> customHttp, Map<String, String> nativeOcr) {
        HttpProviderAdoptionFixture.migrate(flyway, customHttp);
        adopt(flyway.getConfiguration().getDataSource(), nativeOcr);
    }

    public static void migrateForOperator(Flyway flyway) {
        flyway.migrate();
    }

    public static void adopt(DataSource dataSource, Map<String, String> environment) {
        var source = new NativeOcrProviderAdoptionFactory().create(new CredentialAdoptionEnvironment(environment));
        var manifest = new CredentialConsumerAdoptionCommand.Manifest(source.inventory(new JdbcTemplate(dataSource)).stream()
                .map(CredentialAdoptionSource.InventoryItem::authorization).toList());
        var command = new CredentialConsumerAdoptionCommand(dataSource, source, Map.of("controlled-ocr", FileParseDeliveryAdoptionFixture.KEYRING_KEY),
                "controlled-ocr", Clock.systemUTC(), MybatisPlusIdGenerator::nextId);
        if (manifest.authorizations().isEmpty()) return;
        var staged = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
        assertThat(staged.state()).as(staged.code()).isEqualTo("STAGED");
        Long attempt = Long.valueOf(staged.attemptId());
        assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
        assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
        assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
    }
}
