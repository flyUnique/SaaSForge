package io.saasforge.app.metadatarelease;


import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMcpConnectionMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentMcpBindingCandidateRepository;
import io.saasforge.agent.core.mcp.AgentMcpMemberSchemas.MemberType;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class McpBindingCandidatesPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void candidatesUseExactNativeScopeAndLatestCurrentSuccessfulDiscovery() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        PlatformSchemaFixture.seedScope(source, 2, 9);
        var jdbc = new JdbcTemplate(source);
        connection(jdbc, 101, 1, 1, "ACTIVE", 0); snapshot(jdbc, 201, 101, 1, 1, 1, "SUCCEEDED", 0);
        connection(jdbc, 102, 2, 1, "ACTIVE", 0); snapshot(jdbc, 202, 102, 2, 1, 1, "SUCCEEDED", 0);
        connection(jdbc, 103, 1, 9, "ACTIVE", 0); snapshot(jdbc, 203, 103, 1, 9, 1, "SUCCEEDED", 0);
        connection(jdbc, 104, 1, 1, "DISABLED", 0); snapshot(jdbc, 204, 104, 1, 1, 1, "SUCCEEDED", 0);
        connection(jdbc, 105, 1, 1, "ACTIVE", 1); snapshot(jdbc, 205, 105, 1, 1, 1, "SUCCEEDED", 0);
        connection(jdbc, 106, 1, 1, "ACTIVE", 0); snapshot(jdbc, 206, 106, 1, 1, 1, "SUCCEEDED", 0);
        snapshot(jdbc, 207, 106, 1, 1, 2, "FAILED", 0);
        var configuration = new Configuration(new Environment("mcp-bindings", new JdbcTransactionFactory(), source));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(AgentMcpConnectionMapper.class);
        var mapper = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(configuration)).getMapper(AgentMcpConnectionMapper.class);
        var repository = new MybatisAgentMcpBindingCandidateRepository(mapper);
        var scope = MetadataOwner.tenant(1L, 1L);
        assertThat(repository.page(scope, MemberType.TOOL, 0, 20, "lookup")).singleElement().satisfies(candidate -> {
            assertThat(candidate.connectionId()).isEqualTo(101L); assertThat(candidate.snapshotId()).isEqualTo(201L);
            assertThat(candidate.memberCode()).isEqualTo("lookup");
        });
        assertThat(repository.page(MetadataOwner.tenant(2L, 1L), MemberType.TOOL, 0, 20, ""))
                .singleElement().satisfies(candidate -> assertThat(candidate.connectionId()).isEqualTo(102L));
        assertThat(repository.page(MetadataOwner.tenant(1L, 9L), MemberType.TOOL, 0, 20, ""))
                .singleElement().satisfies(candidate -> assertThat(candidate.connectionId()).isEqualTo(103L));
        assertThat(repository.page(scope, MemberType.RESOURCE_TEMPLATE, 0, 20, ""))
                .singleElement().satisfies(candidate -> assertThat(candidate.memberCode()).isEqualTo("docs://{id}"));
        assertThat(repository.page(scope, MemberType.TOOL, 1, 20, "")).isEmpty();
        assertThat(repository.page(scope, MemberType.PROMPT, 0, 20, "")).hasSize(1);
    }

    private static void connection(JdbcTemplate jdbc, long id, long app, long tenant, String state, int version) {
        jdbc.update("""
                insert into agent_mcp_connection (id,app_id,tenant_id,connection_code,connection_name,transport,endpoint_uri,
                secret_refs,egress_policy,status,created_by_type,created_by_id,created_at,updated_at,version_no)
                values (?,?,?,?,'Target','STREAMABLE_HTTP','https://mcp.example/runtime','{}','{}',?,'SYS_USER',1,now(),now(),?)
                """, id, app, tenant, "connection-" + id, state, version);
    }
    private static void snapshot(JdbcTemplate jdbc, long id, long connection, long app, long tenant, int number, String state, int version) {
        jdbc.update("""
                insert into agent_mcp_capability_snapshot (id,app_id,tenant_id,connection_id,snapshot_no,discovery_status,
                tools_payload,resources_payload,prompts_payload,resource_templates_payload,schema_digest,failure_code,
                discovered_by_type,discovered_by_id,discovered_at,connection_version_no)
                values (?,?,?,?,?,?,'[{"name":"lookup","inputSchema":{"type":"object"}}]',
                '[{"uri":"docs://one","mimeType":"text/plain"}]','[{"name":"explain","arguments":[]}]',
                '[{"uriTemplate":"docs://{id}","mimeType":"text/plain"}]',?,?,'SYS_USER',1,now(),?)
                """, id, app, tenant, connection, number, state, "SUCCEEDED".equals(state) ? "a".repeat(64) : null,
                "FAILED".equals(state) ? "FAILED" : null, version);
    }
}
