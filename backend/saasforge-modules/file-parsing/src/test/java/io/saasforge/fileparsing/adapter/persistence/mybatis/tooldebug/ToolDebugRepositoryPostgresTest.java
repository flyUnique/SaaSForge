package io.saasforge.fileparsing.adapter.persistence.mybatis.tooldebug;

import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Session;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugScope;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class ToolDebugRepositoryPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    static JdbcToolDebugRepository repository;
    static JdbcTemplate jdbc;
    @BeforeAll static void database() throws java.sql.SQLException {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);
        jdbc=new JdbcTemplate(source);repository = new JdbcToolDebugRepository(jdbc, new JsonMapper());
    }
    @Test void originalSessionRequesterCannotBeRewrittenByAStorageUpdate() {
        var now=Instant.parse("2026-11-06T00:00:00Z");repository.insertSession(new Session(101L,new ToolDebugScope(7L,10L,9L),"pdf.inspect","2","a".repeat(64),now,now.plusSeconds(60)));
        org.assertj.core.api.Assertions.assertThatThrownBy(()->jdbc.update("update file_parse_tool_debug_session set requested_by=11 where id=101")).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void ownerLookupRequiresAppTenantAndRequester() {
        var now = Instant.parse("2026-11-06T00:00:00Z");
        var scope = new ToolDebugScope(7L, 10L, 9L);
        repository.insertSession(new Session(100L, scope, "pdf.inspect", "2", "a".repeat(64), now, now.plusSeconds(60)));
        assertThat(repository.session(scope, 100L, false)).isPresent();
        assertThat(repository.session(new ToolDebugScope(7L, 20L, 9L), 100L, false)).isEmpty();
        assertThat(repository.session(new ToolDebugScope(8L, 10L, 9L), 100L, false)).isEmpty();
        assertThat(repository.session(new ToolDebugScope(7L, 10L, 8L), 100L, false)).isEmpty();
    }
}
