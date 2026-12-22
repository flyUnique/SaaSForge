package io.saasforge.app.workflow.application;

import org.flywaydb.core.Flyway;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.mybatis.spring.SqlSessionTemplate;
import io.saasforge.workflow.adapter.persistence.mybatis.template.WorkflowTemplateEntity;
import io.saasforge.workflow.adapter.persistence.mybatis.template.WorkflowTemplateMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class WorkflowTemplateActorPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static boolean migrated;

    @Test
    void actorConstraintsFreezeCreationAndRejectAuditOnlyCounterIncrements() {
        var jdbc = schema();
        assertAuditSchema(jdbc);
        insert(jdbc, 769101L, 1L, 71L);
        for (String assignment : List.of("updated_by_type='CUSTOMER'", "updated_by_id=0", "updated_by_id=null",
                "updated_by_type='SYSTEM',updated_by_id=99", "updated_execution_reference='job:spoofed-user-source'",
                "updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference=' '",
                "updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference=' job:72'",
                "updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference=E'job:\\n72'")) {
            assertThatThrownBy(() -> jdbc.update("update workflow_template set " + assignment
                    + ",flow_name='Invalid audit attempt',version_no=version_no+1 where id=769101")).as(assignment)
                    .isInstanceOf(RuntimeException.class);
        }
        assertThatThrownBy(() -> jdbc.update("update workflow_template set created_by_id=72,flow_name='False author',version_no=version_no+1 where id=769101"))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> jdbc.update("update workflow_template set updated_by_id=72,version_no=version_no+1 where id=769101"))
                .isInstanceOf(RuntimeException.class);
        jdbc.update("""
                update workflow_template set flow_name='System maintenance',updated_by_type='SYSTEM',updated_by_id=null,
                    updated_execution_reference='migration:fixture:workflow-maintenance',
                    updated_at=now(),version_no=version_no+1 where id=769101
                """);
        assertThat(jdbc.queryForMap("select created_by_id,updated_by_type,updated_by_id,version_no from workflow_template where id=769101"))
                .containsEntry("created_by_id", 71L).containsEntry("updated_by_type", "SYSTEM")
                .containsEntry("updated_by_id", null).containsEntry("version_no", 1L);
    }

    @Test
    void sameCodeInTwoAppsKeepsSeparateOwnersAndRowAudit() throws Exception {
        var jdbc = schema();
        assertAuditSchema(jdbc);
        jdbc.update("""
                insert into sys_app(id,app_code,app_name,app_type,status,config_payload,created_at,updated_at,version_no)
                values(2,'workflow-audit-app','Workflow Audit App','BUSINESS','ACTIVE','{}',now(),now(),0) on conflict do nothing
                """);
        insert(jdbc, 769201L, 1L, 71L);
        insert(jdbc, 769202L, 2L, 81L);
        var source = (DriverManagerDataSource) jdbc.getDataSource();
        var configuration = new Configuration(new Environment("workflow-audit", new JdbcTransactionFactory(), source));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(WorkflowTemplateMapper.class);
        var mapper = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(configuration)).getMapper(WorkflowTemplateMapper.class);
        var row = mapper.selectExactByVersion(1L, 1L, "fixture_actor_flow", 1);
        row.setFlowName("App one editor");
        WorkflowTemplateEntity.class.getMethod("setUpdatedById", Long.class).invoke(row, 72L);
        row.setUpdatedAt(Instant.now()); row.setVersionNo(1L);
        assertThat(update(mapper, row, 0)).isEqualTo(1);
        row.setFlowName("Stale");
        assertThat(update(mapper, row, 0)).isZero();
        var anotherApp = mapper.selectExactByVersion(2L, 1L, "fixture_actor_flow", 1);
        anotherApp.setAppId(1L); anotherApp.setFlowName("Cross App"); anotherApp.setUpdatedAt(Instant.now()); anotherApp.setVersionNo(1L);
        WorkflowTemplateEntity.class.getMethod("setUpdatedById", Long.class).invoke(anotherApp, 72L);
        assertThat(update(mapper, anotherApp, 0)).isZero();
        assertThat(jdbc.queryForMap("select created_by_id,updated_by_id,version_no from workflow_template where id=769202"))
                .containsEntry("created_by_id", 81L).containsEntry("updated_by_id", 81L).containsEntry("version_no", 0L);
    }

    private static int update(WorkflowTemplateMapper mapper, WorkflowTemplateEntity entity, long expectedCounter) {
        try {
            return (Integer) WorkflowTemplateMapper.class.getMethod("updateExactIdentity", WorkflowTemplateEntity.class, long.class)
                    .invoke(mapper, entity, expectedCounter);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Workflow authoring writes require an expected scoped storage counter", exception);
        }
    }

    private static synchronized JdbcTemplate schema() {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var jdbc = new JdbcTemplate(source);
        if (!migrated) {
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            migrated = true;
        }
        jdbc.update("delete from workflow_template where id between 769100 and 769299");
        return jdbc;
    }

    private static void assertAuditSchema(JdbcTemplate jdbc) {
        assertThat(jdbc.queryForList("""
                select column_name from information_schema.columns where table_schema='public' and table_name='workflow_template'
                    and (column_name like '%by_type' or column_name like '%by_id'
                        or column_name like '%execution_reference') order by column_name
                """, String.class)).containsExactly("created_by_id", "created_by_type",
                "created_execution_reference", "updated_by_id", "updated_by_type", "updated_execution_reference");
    }

    private static void insert(JdbcTemplate jdbc, long id, long app, long actor) {
        jdbc.update("""
                insert into workflow_template(id,app_id,tenant_id,flow_code,flow_name,flow_mode,version,status,nodes_payload,
                    config_payload,graph_payload,compiled_payload,designer_payload,created_at,updated_at,version_no,
                    created_by_type,created_by_id,created_execution_reference,
                    updated_by_type,updated_by_id,updated_execution_reference)
                values(?,?,1,'fixture_actor_flow','Workflow','GRAPH',1,'DRAFT','[]','{}','{}','{}','{}',now(),now(),0,
                    'SYS_USER',?,null,'SYS_USER',?,null)
                """, id, app, actor, actor);
    }
}
