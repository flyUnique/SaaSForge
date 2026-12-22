package io.saasforge.app.workflow.application;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowNodeRunMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Timestamp;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class WorkflowNextExecutionTimePostgresTest {
    @Container
    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final Instant NOW = Instant.parse("2026-09-07T01:00:00Z");
    private JdbcTemplate jdbc;
    private SqlSessionFactory sessions;

    @BeforeEach
    void schema() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop table if exists workflow_token, workflow_node_attempt, workflow_node_run, workflow_signal_subscription");
        jdbc.execute("create table workflow_node_run(id bigint primary key, workflow_instance_id bigint, tenant_id bigint, status text, node_type text, deadline_at timestamptz, ready_at timestamptz, error_payload jsonb, created_at timestamptz)");
        jdbc.execute("create table workflow_node_attempt(id bigint primary key, workflow_instance_id bigint, tenant_id bigint, node_run_id bigint, attempt_no int, status text, lease_until timestamptz, started_at timestamptz, created_at timestamptz, result_payload jsonb)");
        jdbc.execute("create table workflow_token(id bigint primary key, workflow_instance_id bigint, tenant_id bigint, status text, created_at timestamptz)");
        jdbc.execute("create table workflow_signal_subscription(tenant_id bigint, workflow_instance_id bigint, node_run_id bigint, owned boolean)");
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.addMapper(WorkflowNodeRunMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        sessions = factory.getObject();
    }

    @Test
    void eachJobReadsOnlyItsInstanceAndTenantWithReadyFallbackAndWaitFiltering() {
        node(1L, 101L, 31L, "READY", "FORM", NOW);
        node(2L, 101L, 31L, "READY", "JOIN", NOW);
        node(3L, 102L, 32L, "READY", "TOOL", NOW.minusSeconds(10));
        assertThat(next(31L, 101L)).isNull();
        node(4L, 101L, 31L, "READY", "TOOL", NOW);
        assertThat(next(31L, 101L)).isEqualTo(NOW);
        assertThat(next(32L, 101L)).isNull();
        assertThat(next(32L, 102L)).isEqualTo(NOW.minusSeconds(10));
    }

    @Test
    void pendingTokensWakeOnlyTheirOwnTenantAndInstanceWithoutReadyNodes() {
        token(1L, 101L, 31L, "PENDING", NOW);
        token(2L, 102L, 31L, "PENDING", NOW.minusSeconds(10));
        token(3L, 101L, 32L, "PENDING", NOW.minusSeconds(20));

        assertThat(next(31L, 101L)).isEqualTo(NOW);
        assertThat(next(31L, 102L)).isEqualTo(NOW.minusSeconds(10));
        assertThat(next(32L, 101L)).isEqualTo(NOW.minusSeconds(20));
        assertThat(next(32L, 102L)).isNull();
    }

    @Test
    void earliestPendingTokenWakesBeforeReadyNodesUntilConsumedOrCancelled() {
        node(1L, 101L, 31L, "READY", "TOOL", NOW.plusSeconds(30));
        token(1L, 101L, 31L, "PENDING", NOW);
        token(2L, 101L, 31L, "PENDING", NOW.minusSeconds(10));
        assertThat(next(31L, 101L)).isEqualTo(NOW.minusSeconds(10));

        jdbc.update("update workflow_token set status='CONSUMED' where id=2");
        assertThat(next(31L, 101L)).isEqualTo(NOW);
        jdbc.update("update workflow_token set status='CANCELLED' where id=1");
        assertThat(next(31L, 101L)).isEqualTo(NOW.plusSeconds(30));
        jdbc.update("update workflow_node_run set status='SUCCEEDED' where id=1");
        assertThat(next(31L, 101L)).isNull();
    }

    @Test
    void retryUsesRetryAfterAndRunningAttemptUsesItsExplicitLease() {
        node(1L, 101L, 31L, "RETRY_SCHEDULED", "TOOL", NOW.plusSeconds(60));
        jdbc.update("update workflow_node_run set error_payload=jsonb_build_object('retryAfter',?::text), deadline_at=? where id=1",
                NOW.plusSeconds(30).toString(), Timestamp.from(NOW.minusSeconds(1)));
        node(2L, 101L, 31L, "WAITING_APPROVAL", "APPROVAL", NOW.plusSeconds(60));
        assertThat(next(31L, 101L)).isEqualTo(NOW.plusSeconds(30));
        jdbc.update("update workflow_node_run set status='SUCCEEDED'");
        jdbc.update("update workflow_node_run set status='RUNNING' where id=1");
        jdbc.update("insert into workflow_node_attempt values(3,101,31,1,1,'RUNNING',?,?,?,'{}')",
                Timestamp.from(NOW.plusSeconds(90)), Timestamp.from(NOW), Timestamp.from(NOW));
        assertThat(next(31L, 101L)).isEqualTo(NOW.plusSeconds(90));
        jdbc.update("update workflow_node_attempt set status='UNKNOWN'");
        assertThat(next(31L, 101L)).isNull();
    }

    @Test
    void oldRunningAttemptCannotCreateAnEndlessRescheduleAfterNewerAttemptOrNodeSettles() {
        node(1L, 101L, 31L, "RUNNING", "TOOL", NOW);
        jdbc.update("insert into workflow_node_attempt values(3,101,31,1,1,'RUNNING',?,null,?,'{}')",
                Timestamp.from(NOW.minusSeconds(60)), Timestamp.from(NOW));
        jdbc.update("insert into workflow_node_attempt values(4,101,31,1,2,'RUNNING',?,null,?,'{}')",
                Timestamp.from(NOW.plusSeconds(60)), Timestamp.from(NOW));
        assertThat(next(31L, 101L)).isEqualTo(NOW.plusSeconds(60));
        jdbc.update("update workflow_node_attempt set status='SUCCEEDED' where id=4");
        assertThat(next(31L, 101L)).isNull();
        jdbc.update("delete from workflow_node_attempt where id=4");
        jdbc.update("update workflow_node_run set status='SUCCEEDED' where id=1");
        assertThat(next(31L, 101L)).isNull();
    }

    @Test
    void ownedWaitHasNoGraphWakeupWhileOrdinarySignalKeepsItsDeadline() {
        node(1L, 101L, 31L, "WAITING_SIGNAL", "HTTP", NOW);
        node(2L, 101L, 31L, "WAITING_SIGNAL", "EVENT_WAIT", NOW.plusSeconds(20));
        jdbc.update("insert into workflow_node_attempt values(3,101,31,1,1,'WAITING_SIGNAL',null,null,?,jsonb_build_object('signalType','owned:test'))",
                Timestamp.from(NOW));
        jdbc.update("insert into workflow_node_attempt values(4,101,31,2,1,'WAITING_SIGNAL',null,null,?,jsonb_build_object('signalType','owned:ticket'))",
                Timestamp.from(NOW));
        jdbc.update("insert into workflow_signal_subscription values(31,101,1,true),(31,101,2,false)");
        assertThat(next(31L, 101L)).isEqualTo(NOW.plusSeconds(20));
        jdbc.update("update workflow_node_run set status='SUCCEEDED' where id=2");
        assertThat(next(31L, 101L)).isNull();
    }

    private Instant next(Long tenantId, Long instanceId) {
        try (var session = sessions.openSession()) {
            return session.getMapper(WorkflowNodeRunMapper.class).selectNextWakeupAt(tenantId, instanceId);
        }
    }

    private void node(Long id, Long run, Long tenant, String status, String type, Instant at) {
        jdbc.update("insert into workflow_node_run values(?,?,?,?,?,?,null,'{}',?)", id, run, tenant,
                status, type, Timestamp.from(at), Timestamp.from(at));
    }

    private void token(Long id, Long run, Long tenant, String status, Instant at) {
        jdbc.update("insert into workflow_token values(?,?,?,?,?)", id, run, tenant, status, Timestamp.from(at));
    }
}
