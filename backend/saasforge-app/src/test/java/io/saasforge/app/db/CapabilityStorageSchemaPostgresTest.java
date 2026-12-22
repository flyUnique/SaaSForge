package io.saasforge.app.db;

import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real final Flyway catalog and immutable central action contract, on both supported PG versions. */
@Testcontainers
class CapabilityStorageSchemaPostgresTest {
    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void currentSchemaHasOnlyActiveStoresAndProtectsPermanentActions(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(source);
            assertThat(jdbc.queryForObject("""
                    select count(*) from pg_tables where schemaname='public'
                        and tablename <> 'flyway_schema_history'
                    """, Integer.class)).isEqualTo(PlatformSchemaFixture.CURRENT_PLATFORM_TABLE_COUNT);
            assertThat(jdbc.queryForObject("select count(*) from pg_views where schemaname='public'", Integer.class)).isEqualTo(1);
            for (String table : new String[]{"ai_invocation_access_log", "ocr_recognition_access_log", "verification_attempt_log",
                    "workflow_template_change_log", "agent_evaluation_action", "knowledge_action", "metadata_release_action",
                    "message_event_rule_status_action", "message_template_installation_restoration", "exchange_query_candidate_approval",
                    "agent_metadata_installation_withdrawal", "knowledge_embedding_usage", "sandbox_usage_record",
                    "sys_user_binding", "report_release_binding", "report_managed_request", "metadata_rollout_tenant",
                    "metadata_rollout_root", "metadata_rollout_revision", "metadata_rollout_policy",
                    "pdf_template", "pdf_template_mapping", "todo_event_rule", "knowledge_agent_citation",
                    "knowledge_agent_accepted_source", "knowledge_agent_context",
                    "exchange_query_seal", "report_snapshot_share", "workflow_checkpoint"}) {
                assertThat(jdbc.queryForObject("select to_regclass(?)::text", String.class, table)).isNull();
            }
            for (String table : new String[]{"document_template", "document_template_mapping", "document_template_revision",
                    "document_template_publication_action", "contract_installation_preview_request", "file_asset",
                    "contract_installation_preview_proof", "todo_item", "exchange_installation_candidate", "resource_share_link",
                    "workflow_instance", "workflow_node_run", "workflow_node_attempt", "workflow_token",
                    "workflow_signal_inbox", "sys_user_login_identifier", "im_canonical_stream_run",
                    "sys_user_external_identity", "iam_user_directory_sync_run", "iam_user_directory_sync_item", "auth_external_login_attempt"}) {
                assertThat(jdbc.queryForObject("select to_regclass(?)::text", String.class, table)).isEqualTo(table);
            }
            assertThat(jdbc.queryForObject("select to_regprocedure('prevent_exchange_query_seal_mutation()')::text", String.class)).isNull();
            jdbc.update("""
                    insert into audit_log(id,source_app_id,tenant_id,event_id,event_type,schema_version,actor_type,actor_id,
                    action,resource_type,outcome,occurred_at,payload_sensitivity,payload_persistence_policy,payload,
                    created_at,retention_class,execution_scope)
                    values(9001,1,1,'permanent-test','audit.record',1,'SYS_USER',31,'CREATED','KNOWLEDGE_DOCUMENT',
                    'SUCCESS',now(),'INTERNAL','FULL_INTERNAL','{}',now(),'REGULATED','APP')
                    """);
            assertThatThrownBy(() -> jdbc.update("update audit_log set actor_id=32 where id=9001")).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> jdbc.update("delete from audit_log where id=9001")).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> jdbc.update("update audit_log set payload_redacted_at=now() where id=9001")).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(jdbc.queryForObject("select actor_id from audit_log where id=9001", Long.class)).isEqualTo(31L);
            assertOperationalBodyRemainsImmutable(jdbc);
            assertThatThrownBy(() -> jdbc.update("""
                    insert into metadata_native_installation_action(id,resource_type,owner_scope,owner_app_id,resource_code,
                        installation_id,plan_revision,material_digest,native_version_id,action,before_projection,after_projection,
                        after_state_digest,actor_type,actor_id,entry_app_id,operation_tenant_id,occurred_at)
                    values(9876,'MESSAGE_TEMPLATE','APP',1,'forged',900,1,repeat('a',64),901,'INSTALL','{}','{}',
                        repeat('b',64),'SYS_USER',31,1,1,now())
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        }
    }

    private static void assertOperationalBodyRemainsImmutable(JdbcTemplate jdbc) {
        jdbc.update("""
                insert into audit_log(id,source_app_id,tenant_id,event_id,event_type,schema_version,actor_type,actor_id,action,
                    resource_type,outcome,occurred_at,payload_sensitivity,payload_persistence_policy,created_at,retention_class,
                    retention_until,execution_scope)
                values(101,1,1,'age-45','audit.recorded',1,'SYS_USER',31,'test','test','SUCCESS',now()-interval '45 days',
                    'INTERNAL','SUMMARY_ONLY',now()-interval '45 days','OPERATIONAL',now()+interval '300 days','APP'),
                    (102,1,1,'age-29','audit.recorded',1,'SYS_USER',31,'test','test','SUCCESS',now()-interval '29 days',
                    'INTERNAL','SUMMARY_ONLY',now()-interval '29 days','OPERATIONAL',now()+interval '300 days','APP')
                """);
        assertThatThrownBy(() -> jdbc.update("update audit_log set payload='{}',failure_reason=null,client_ip=null,user_agent=null,payload_redacted_at=now() where id=101"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("update audit_log set payload='{}',failure_reason=null,client_ip=null,user_agent=null,payload_redacted_at=now() where id=102"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
}
