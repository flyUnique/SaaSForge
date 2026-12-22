package io.saasforge.app.db;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.EnvironmentBindingMapper;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisEnvironmentBindingRepository;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExternalAgentServicesSchemaPostgresTest {
    private static final List<String> REMOVED_TABLES = List.of(
            "agent_draft_knowledge_binding", "agent_release_knowledge_binding",
            "agent_evaluation_case", "agent_evaluation_dataset", "agent_evaluation_execution",
            "agent_evaluation_operation", "agent_evaluation_run", "agent_evaluation_version",
            "knowledge_agent_accepted_source", "knowledge_agent_context", "knowledge_chunk",
            "knowledge_document", "knowledge_ingestion", "knowledge_ingestion_artifact",
            "knowledge_memory", "knowledge_memory_action", "knowledge_source_cleanup",
            "knowledge_source_draft", "knowledge_source_link", "knowledge_version", "knowledge_write_receipt");
    private static final List<String> RUNTIME_TABLES = List.of(
            "agent_thread", "agent_message", "agent_run", "agent_run_step", "agent_run_result",
            "agent_scope_session", "agent_scope_session_state", "agent_scope_source_dependency",
            "agent_scope_workspace_entry", "im_conversation", "im_message");

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void freshBaselineExcludesBuiltInServicesAndPreservesScopedAgentContracts(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            var current = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
            int pending = current.info().pending().length;
            assertThat(current.migrate().migrationsExecuted).isEqualTo(pending);
            current.validate();
            for (String table : REMOVED_TABLES) {
                assertThat(jdbc.queryForObject("select to_regclass(?)::text", String.class, table)).as(table).isNull();
            }
            for (String table : RUNTIME_TABLES) {
                assertThat(jdbc.queryForObject("select to_regclass(?)::text", String.class, table)).as(table).isEqualTo(table);
                assertThat(jdbc.queryForList("""
                        select column_name from information_schema.columns
                        where table_schema='public' and table_name=?
                            and column_name in ('tenant_id','source_app_id') and is_nullable='NO'
                        """, String.class, table)).as("required runtime scope in %s", table)
                        .containsExactlyInAnyOrder("tenant_id", "source_app_id");
            }
            assertThat(jdbc.queryForList("""
                    select permission_code from sys_permission
                    where resource_code in ('knowledge:document','knowledge:memory','agent:evaluation')
                    """, String.class)).isEmpty();
            assertThat(jdbc.queryForObject("select count(*) from sys_role_permission", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from sys_data_scope", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from sys_role_data_scope", Integer.class)).isZero();

            for (long app : List.of(2L, 3L)) {
                PlatformSchemaFixture.seedScope(source, app, 9L);
                jdbc.update("""
                        insert into agent_definition(id,app_id,tenant_id,agent_code,agent_name,status,
                            last_release_no,created_by,created_at,updated_at,version_no)
                        values(?,?,9,'same-agent','Agent','ACTIVE',0,31,now(),now(),0)
                        """, 100 + app, app);
                draft(jdbc, 200 + app, app, 100 + app);
            }
            assertThatThrownBy(() -> draft(jdbc, 204L, 2L, 103L)).hasMessageContaining("scope");
            assertThatThrownBy(() -> draft(jdbc, 205L, 3L, 102L)).hasMessageContaining("scope");
            assertThatThrownBy(() -> jdbc.update("update agent_draft set tenant_id=1 where id=202"))
                    .hasMessageContaining("scope");
            assertThat(jdbc.queryForList("select app_id from agent_draft order by app_id", Long.class))
                    .containsExactly(2L, 3L);

            seedEnvironmentBindings(jdbc);
            assertThatThrownBy(() -> bindingRevision(jdbc, 724L, 2L, 702L, 2L, "KNOWLEDGE"))
                    .hasMessageContaining("ck_metadata_binding_value");
            assertThatThrownBy(() -> bindingRevision(jdbc, 725L, 3L, 703L, 2L, "KNOWLEDGE"))
                    .hasMessageContaining("ck_metadata_binding_value");
            var bindingsRepository = bindingsRepository(source);
            assertThat(bindingsRepository.findCurrentBinding(2L, 722L)).isPresent();
            assertThat(bindingsRepository.findCurrentBinding(3L, 723L)).isPresent();
            assertThat(bindingsRepository.findCurrentBinding(2L, 723L)).isEmpty();
            assertThat(bindingsRepository.findCurrentBinding(3L, 722L)).isEmpty();
            assertThat(bindingsRepository.findCurrentBinding(2L, 999L)).isEmpty();
            assertThat(bindingsRepository.currentBindings(2L, 613L)).isEmpty();
            assertThat(bindingsRepository.currentBindings(3L, 612L)).isEmpty();
            assertThat(jdbc.queryForList("""
                    select value_json->>'kind' from metadata_environment_binding_revision order by id
                    """, String.class)).containsExactly("MODEL_PROFILE", "MODEL_PROFILE");
            assertThat(jdbc.queryForList("""
                    select current_revision_id from metadata_environment_binding order by app_id
                    """, Long.class)).containsExactly(722L, 723L);
            assertThatThrownBy(() -> jdbc.update("""
                    insert into metadata_environment_binding_revision(id,app_id,binding_id,revision_no,binding_digest,
                        created_by_type,created_by_id,created_at,value_json,target_config_revision,target_evidence_digest)
                    select 727,app_id,binding_id,2,binding_digest,created_by_type,created_by_id,created_at,
                        value_json-'owner',target_config_revision,target_evidence_digest
                    from metadata_environment_binding_revision where id=722
                    """)).hasMessageContaining("ck_metadata_binding_value_fields");
            for (long revision : List.of(722L, 723L)) {
                assertThatThrownBy(() -> jdbc.update("delete from metadata_environment_binding_revision where id=?", revision))
                        .hasMessageContaining("Immutable installation fact");
                assertThatThrownBy(() -> jdbc.update("""
                        update metadata_environment_binding_revision set target_config_revision='changed' where id=?
                        """, revision)).hasMessageContaining("Immutable installation fact");
            }

            var drafts = jdbc.queryForList("select row_to_json(d)::text from agent_draft d order by id", String.class);
            var runtimeColumns = runtimeColumns(jdbc);
            var bindings = jdbc.queryForList("select row_to_json(b)::text from metadata_environment_binding b order by id", String.class);
            var revisions = jdbc.queryForList("select row_to_json(r)::text from metadata_environment_binding_revision r order by id", String.class);
            assertThat(current.migrate().migrationsExecuted).isZero();
            assertThat(current.info().pending()).isEmpty();
            assertThat(runtimeColumns(jdbc)).isEqualTo(runtimeColumns);
            assertThat(jdbc.queryForList("select row_to_json(d)::text from agent_draft d order by id", String.class))
                    .isEqualTo(drafts);
            assertThat(jdbc.queryForList("select row_to_json(b)::text from metadata_environment_binding b order by id", String.class))
                    .isEqualTo(bindings);
            assertThat(jdbc.queryForList("select row_to_json(r)::text from metadata_environment_binding_revision r order by id", String.class))
                    .isEqualTo(revisions);
        }
    }

    private static MybatisEnvironmentBindingRepository bindingsRepository(DriverManagerDataSource source)
            throws Exception {
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(EnvironmentBindingMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        return new MybatisEnvironmentBindingRepository(new SqlSessionTemplate(factory.getObject())
                .getMapper(EnvironmentBindingMapper.class));
    }

    private static List<String> runtimeColumns(JdbcTemplate jdbc) {
        return RUNTIME_TABLES.stream().flatMap(table -> jdbc.queryForList("""
                select table_name || ':' || column_name || ':' || data_type || ':' || is_nullable
                from information_schema.columns where table_schema='public' and table_name=? order by ordinal_position
                """, String.class, table).stream()).toList();
    }

    private static void draft(JdbcTemplate jdbc, long id, long app, long definition) {
        jdbc.update("""
                insert into agent_draft(id,app_id,tenant_id,definition_id,content_payload,content_digest,safe_summary,
                    created_by,updated_by,created_at,updated_at,version_no)
                values(?,?,9,?,'{}',repeat('a',64),'{}',31,31,now(),now(),0)
                """, id, app, definition);
    }

    private static void seedEnvironmentBindings(JdbcTemplate jdbc) {
        for (long app : List.of(2L, 3L)) {
            jdbc.update("""
                    insert into metadata_release_bundle(id,app_id,schema_version,origin_bundle_key,bundle_digest,
                        root_count,artifact_count,payload_json,source_actor_type,source_actor_id,created_at)
                    values(?,?,2,'model-bindings',repeat('b',64),1,1,'{}','SYS_USER',31,now())
                    """, 600 + app, app);
            jdbc.update("""
                    insert into metadata_release_installation(id,app_id,bundle_id,operation_tenant_id,
                        binding_set_digest,request_key,content_digest,state,plan_revision,
                        requested_by_type,requested_by_id,created_at,updated_at,version_no)
                    values(?,?,?,9,repeat('c',64),'model-bindings',repeat('d',64),'BINDING_REQUIRED',1,
                        'SYS_USER',31,now(),now(),0)
                    """, 610 + app, app, 600 + app);
            binding(jdbc, 700 + app, app, "same-model", 1L);
            bindingRevision(jdbc, 720 + app, app, 700 + app, 1L, "MODEL_PROFILE");
            jdbc.update("update metadata_environment_binding set current_revision_id=? where id=? and app_id=?",
                    720 + app, 700 + app, app);
        }
    }

    private static void binding(JdbcTemplate jdbc, long id, long app, String key, long version) {
        jdbc.update("""
                insert into metadata_environment_binding(id,app_id,installation_id,logical_key,version_no,
                    created_at,updated_at,created_by_type,created_by_id,updated_by_type,updated_by_id)
                values(?,?,?,?,?,now(),now(),'SYS_USER',31,'SYS_USER',31)
                """, id, app, 610 + app, key, version);
    }

    private static void bindingRevision(JdbcTemplate jdbc, long id, long app, long binding, long revision,
            String kind) {
        jdbc.update("""
                insert into metadata_environment_binding_revision(id,app_id,binding_id,revision_no,binding_digest,
                    created_by_type,created_by_id,created_at,value_json,target_config_revision,target_evidence_digest)
                values(?,?,?,?,repeat('e',64),'SYS_USER',31,now(),
                    jsonb_build_object('kind',cast(? as text),'owner',jsonb_build_object(
                        'scope','APP','appId',cast(? as text),'tenantId',null),'code','provider','version','1'),
                    'revision-1',repeat('f',64))
                """, id, app, binding, revision, kind, app);
    }
}
