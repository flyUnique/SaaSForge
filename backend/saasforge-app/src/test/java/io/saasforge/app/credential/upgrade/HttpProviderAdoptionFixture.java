package io.saasforge.app.credential.upgrade;

import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;

public final class HttpProviderAdoptionFixture {
    public static final String AI_ID = "49040101";
    public static final String AGENT_ID = "49040103";
    public static final String OCR_ID = "49040102";

    private HttpProviderAdoptionFixture() { }

    public static void migrate(Flyway flyway, Map<String, String> environment) {
        flyway.migrate();
        adopt(flyway.getConfiguration().getDataSource(), environment);
    }

    static void adopt(DataSource source, Map<String, String> environment) {
        if (environment.isEmpty()) return;
        var adapter = new HttpProviderCredentialAdoptionFactory().create(environment::get);
        var command = FileParseDeliveryAdoptionFixture.command(source, adapter);
        var jdbc = new JdbcTemplate(source);
        var authorizations = adapter.inventory(jdbc).stream()
                .map(CredentialAdoptionSource.InventoryItem::authorization).toList();
        var manifest = new Manifest(authorizations);
        assertThat(command.run(Phase.PREFLIGHT, manifest, null, null).ready()).isTrue();
        if (authorizations.isEmpty()) return;
        var existing = new CredentialAdoptionFacts(jdbc, adapter.batchCode()).batch(false);
        if (existing != null && existing.state() == CredentialAdoptionFacts.State.CUTOVER) {
            var resumed = command.run(Phase.CUTOVER, manifest, proof(), existing.id());
            assertThat(resumed.state()).as("provider adoption reentry: %s", resumed.code()).isEqualTo("CUTOVER");
            assertThat(resumed.reentry()).isTrue();
            return;
        }
        var staged = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
        assertThat(command.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null).code()).isEqualTo("MANIFEST_MISMATCH");
        assertThat(staged.state()).as("provider adoption stage: %s", staged.code()).isEqualTo("STAGED");
        long id = Long.parseLong(staged.attemptId());
        assertThat(command.run(Phase.IMPORT, manifest, proof(), id).state()).isEqualTo("IMPORTED");
        assertThat(command.run(Phase.IMPORT, manifest, proof(), id).reentry()).isTrue();
        assertThat(command.run(Phase.VERIFY, manifest, proof(), id).state()).isEqualTo("VERIFIED");
        assertThat(command.run(Phase.CUTOVER, manifest, proof(), id).state()).isEqualTo("CUTOVER");
        assertThat(command.run(Phase.CUTOVER, manifest, proof(), id).reentry()).isTrue();
    }
}
