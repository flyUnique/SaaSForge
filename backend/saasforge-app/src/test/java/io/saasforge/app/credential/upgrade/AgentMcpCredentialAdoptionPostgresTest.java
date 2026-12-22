package io.saasforge.app.credential.upgrade;

import io.saasforge.agent.core.mcp.AgentMcpAuthentication;
import io.saasforge.app.credential.mcp.AgentMcpCredentialCutover;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.command;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class AgentMcpCredentialAdoptionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void requiresExactDeployedGrantsDrainsAndCutsOverWithoutMutatingHistoricalConnectionMetadata() throws Exception {
        var database = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var jdbc = new JdbcTemplate(database);
        Flyway.configure().dataSource(database).locations("classpath:db/migration").load().migrate();
        PlatformSchemaFixture.seedScope(database, 2L, 1L);
        PlatformSchemaFixture.seedScope(database, 1L, 2L);
        var readiness = new CredentialAdoptionReadiness(database);
        var grants = List.of(
                insert(jdbc, 830L, 1L, 1L, "Authorization", "https://mcp.example.test/mcp", "FIXTURE_BEARER"),
                insert(jdbc, 831L, 2L, 1L, "Authorization", "https://mcp.example.test/mcp", "FIXTURE_API_KEY"),
                insert(jdbc, 832L, 1L, 2L, "X-Api-Key", "https://mcp.example.test/其他", "FIXTURE_OTHER"));
        var mappings = List.of(new AgentMcpLegacyGrants.Mapping(grants.get(0), AgentMcpAuthentication.Scheme.BEARER),
                new AgentMcpLegacyGrants.Mapping(grants.get(1), AgentMcpAuthentication.Scheme.API_KEY),
                new AgentMcpLegacyGrants.Mapping(grants.get(2), AgentMcpAuthentication.Scheme.API_KEY));
        var immutableFacts = facts(jdbc);
        var reads = new AtomicInteger();
        AgentMcpCredentialAdoptionFixture.withSource(grants, mappings, variable -> {
            reads.incrementAndGet();
            return "FIXTURE_BEARER".equals(variable) ? "Bearer fixture-token" : "fixture-" + variable;
        }, source -> {
            var command = command(database, source);
            var manifest = new Manifest(source.inventory(jdbc).stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            assertThat(command.run(Phase.PREFLIGHT, manifest, null, null).ready()).isTrue();
            assertThat(reads).hasValue(0);
            assertThatThrownBy(() -> AgentMcpCredentialCutover.requireReady(readiness, jdbc, new MockEnvironment()))
                    .hasMessage("MCP_CREDENTIAL_CUTOVER_INCOMPLETE");
            jdbc.update("""
                    insert into async_job(job_id,tenant_id,source_app_id,job_type,biz_type,biz_id,idempotency_key,
                        trigger_mode,status,payload,max_attempts,next_run_at,created_at,updated_at,requested_by_type,execution_scope)
                    values(902,1,1,'agent_run','AGENT_RUN','999','old-mcp-run','SCHEDULED','PENDING','{}',
                        5,now(),now(),now(),'SYSTEM','APP')
                    """);
            assertThat(FileParseDeliveryAdoptionFixture.restage(command, manifest, proof()).code()).isEqualTo("SOURCE_NOT_QUIESCENT");
            jdbc.update("update async_job set status='SUCCEEDED' where job_id=902");
            assertThat(reads).hasValue(0);
            var stage = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
            assertThat(stage.state()).isEqualTo("STAGED");
            long attempt = Long.parseLong(stage.attemptId());
            assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
            assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).reentry()).isTrue();
            assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
            assertThat(facts(jdbc)).isEqualTo(immutableFacts);
            assertThat(jdbc.queryForObject("select count(*) from agent_mcp_connection where secret_refs<>'{}'", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from agent_mcp_auth_binding", Integer.class)).isEqualTo(3);
            assertThat(jdbc.queryForList("""
                    select b.authentication_scheme from agent_mcp_auth_binding a join credential_binding b on a.binding_id=b.id
                        and a.app_id=b.app_id and a.tenant_id=b.tenant_id and a.connection_id=b.consumer_id
                    order by a.connection_id
                    """, String.class)).containsExactly("BEARER", "API_KEY", "API_KEY");
            AgentMcpCredentialCutover.requireReady(readiness, jdbc, new MockEnvironment());
            return null;
        });
    }

    private static List<java.util.Map<String, Object>> facts(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                select id, app_id, tenant_id, connection_code, connection_name, endpoint_uri, status,
                    created_by_type, created_by_id, created_at, updated_at, version_no
                from agent_mcp_connection order by id
                """);
    }

    private static AgentMcpLegacyGrants.Grant insert(JdbcTemplate jdbc, Long id, Long app, Long tenant,
            String header, String endpoint, String variable) {
        String reference = "secret://mcp-fixture";
        jdbc.update("""
                insert into agent_mcp_connection(id, app_id, tenant_id, connection_code, connection_name, transport,
                    endpoint_uri, secret_refs, egress_policy, status, created_by_type, created_by_id, created_at,
                    updated_at, version_no)
                values (?, ?, ?, 'shared', 'Old connection', 'STREAMABLE_HTTP', ?, jsonb_build_object(?::text, ?::text),
                    '{}', 'ACTIVE', 'SYS_USER', 501, now(), now(), 4)
                """, id, app, tenant, endpoint, header, reference);
        return new AgentMcpLegacyGrants.Grant(reference, app, tenant, endpoint, header, variable);
    }
}
