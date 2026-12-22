package io.saasforge.app.metadatarelease;

import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisQueryVersionBindingRepository;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryVersionBindingMapper;
import io.saasforge.dataexchange.application.port.QueryVersionBinding;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class QueryVersionBindingPostgresTest {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    private JdbcTemplate jdbc;
    private PGSimpleDataSource source;

    @BeforeEach
    void schema() throws Exception {
        source = new PGSimpleDataSource();
        source.setURL(POSTGRES.getJdbcUrl());
        source.setUser(POSTGRES.getUsername());
        source.setPassword(POSTGRES.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(source);
        for (long app : java.util.List.of(1L, 2L)) {
            io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, app, 9L);
            long dataSource = app + 500;
            long sourceVersion = app + 300;
            long query = app * 100 + 1;
            long queryVersion = app * 100 + 11;
            jdbc.update("""
                    insert into exchange_data_source(id,data_source_code,metadata_scope,created_at,updated_at,app_id)
                    values(?,?,'APP',now(),now(),?)
                    """, dataSource, "source-" + app, app);
            jdbc.update("""
                    insert into exchange_data_source_version(id,data_source_id,version_no,source,database_type,
                        credential_mode,config_ref,tenant_isolation_mode,content_digest,status,created_by,last_edited_by,created_at)
                    values(?,?,1,'ONLINE','POSTGRESQL','CONFIG_REF','configured','DATABASE_POLICY',repeat('a',64),'DRAFT',701,701,now())
                    """, sourceVersion, dataSource);
            jdbc.update("""
                    insert into exchange_query(id,query_code,metadata_scope,created_at,updated_at,app_id)
                    values(?,?,'APP',now(),now(),?)
                    """, query, "query-" + app, app);
            jdbc.update("""
                    insert into exchange_query_version(id,query_id,version_no,source,query_sql,data_scope,data_source_id,
                        data_source_version_id,data_source_version_digest,max_rows,query_timeout_seconds,content_digest,
                        status,created_by,last_edited_by,created_at)
                    values(?,?,1,'ONLINE','select 1','PLATFORM',?,?,repeat('a',64),100,30,repeat('a',64),'DRAFT',701,701,now())
                    """, queryVersion, query, dataSource, sourceVersion);
            revision(400 + app, app, dataSource, sourceVersion);
        }
        jdbc.update("""
                insert into exchange_data_source_version(id,data_source_id,version_no,source,database_type,
                    credential_mode,config_ref,tenant_isolation_mode,content_digest,status,created_by,last_edited_by,created_at)
                values(303,501,2,'ONLINE','POSTGRESQL','CONFIG_REF','configured','DATABASE_POLICY',repeat('a',64),'DRAFT',701,701,now())
                """);
        revision(403, 1, 501, 303);

    }

    @Test
    void scopesReadsAndRejectsCrossAppOrWrongSourceBindingAndMutation() {
        Configuration config = new Configuration(new Environment("test", new JdbcTransactionFactory(), source));
        config.addMapper(QueryVersionBindingMapper.class);
        try (SqlSession session = new SqlSessionFactoryBuilder().build(config).openSession(true)) {
            QueryVersionBindingRepository repo = new MybatisQueryVersionBindingRepository(session.getMapper(QueryVersionBindingMapper.class));
            var a = binding(111L, 301L, 401L);
            var b = binding(211L, 302L, 402L);
            repo.insert(1L, a);
            repo.insert(2L, b);
            assertThat(repo.find(1L, 111L)).contains(a);
            assertThat(repo.find(2L, 111L)).isEmpty();
            assertThat(repo.find(1L, 211L)).isEmpty();
            assertThat(repo.find(2L, 211L)).contains(b);
            assertThatThrownBy(() -> repo.insert(2L, a)).hasMessage("QUERY_VERSION_BINDING_MISMATCH");
            assertThatThrownBy(() -> repo.insert(1L, binding(111L, 301L, 403L)))
                    .hasMessage("QUERY_VERSION_BINDING_MISMATCH");
            assertThatThrownBy(() -> repo.insert(1L, a)).isInstanceOf(RuntimeException.class);
        }
        assertThatThrownBy(() -> jdbc.update("update exchange_query_version_binding set binding_digest = repeat('b',64)"))
                .hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update("delete from exchange_query_version_binding"))
                .hasMessageContaining("immutable");
        assertThat(jdbc.queryForObject("select count(*) from exchange_query_version_binding", Long.class)).isEqualTo(2);
    }

    private void revision(long id, long app, long dataSource, long version) {
        jdbc.update("""
                insert into exchange_data_source_config_revision(id,app_id,data_source_id,data_source_version_id,
                    data_source_version_digest,metadata_scope,current_reference,connection_snapshot,configuration_identity_digest,
                    created_by,created_at)
                values(?,?,?,?,repeat('a',64),'APP',true,'{}',repeat('a',64),701,now())
                """, id, app, dataSource, version);
    }

    private QueryVersionBinding binding(Long query, Long sourceVersion, Long revision) {
        return new QueryVersionBinding(query, sourceVersion, revision, "a".repeat(64), 701L, Instant.EPOCH);
    }
}
