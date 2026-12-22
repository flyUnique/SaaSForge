package io.saasforge.app.im;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.app.im.security.PersistentImIdentitySnapshotStore;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImScope;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class ImIdentityPersistenceTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    @Test
    void capturesTrustedIdentityAndRestoresAfterRestartOnlyUnderExactAppTenantPrincipalAndSession() {
        var dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        var ids = new AtomicLong(90000000);
        var store = new PersistentImIdentitySnapshotStore(jdbc, new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build(), ids::incrementAndGet, Clock.systemUTC());
        var snapshot = new AgentRunIdentitySnapshotFactory().snapshot(ImIdentityAdapterTest.context(101L, 201L, 301L, 401L));
        String reference = store.save(snapshot);
        var restarted = new PersistentImIdentitySnapshotStore(jdbc, new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build(), ids::incrementAndGet, Clock.systemUTC());
        assertThat(restarted.load(new ImExecutionIdentity(reference, new ImScope(101L, 201L), 301L, 401L))).isEqualTo(snapshot);
        assertThat(restarted.load(new ImExecutionIdentity(reference, new ImScope(101L, 202L), 301L, 401L))).isNull();
        assertThat(restarted.load(new ImExecutionIdentity(reference, new ImScope(102L, 201L), 301L, 401L))).isNull();
        assertThat(restarted.load(new ImExecutionIdentity(reference, new ImScope(101L, 201L), 302L, 401L))).isNull();
        assertThat(restarted.load(new ImExecutionIdentity(reference, new ImScope(101L, 201L), 301L, 402L))).isNull();
        assertThat(jdbc.queryForObject("select captured_by from im_identity_snapshot where id=?", Long.class, Long.valueOf(reference)))
                .isEqualTo(301L);
    }
}
