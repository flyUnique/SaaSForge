package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.reporting.application.management.ReportExecutionPageQuery;
import io.saasforge.reporting.application.management.ReportSnapshotPageQuery;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class ReportManagementQueryMapperPostgresTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static SqlSessionFactory sqlSessionFactory;

    private SqlSession session;
    private ReportManagementQueryMapper mapper;

    @BeforeAll
    static void createSchema() throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    create table report_definition (
                        id bigint primary key, app_id bigint not null, code varchar(128) not null,
                        name varchar(128) not null
                    )
                    """);
            statement.execute("""
                    create table report_version (
                        id bigint primary key, app_id bigint not null, revision_no integer not null,
                        status varchar(32) not null
                    )
                    """);
            statement.execute("""
                    create table sys_user (
                        id bigint primary key, username varchar(64) not null, display_name varchar(128) not null
                    )
                    """);
            statement.execute("""
                    create table report_execution (
                        id bigint primary key, source_app_id bigint not null, tenant_id bigint not null,
                        report_definition_id bigint not null, report_version_id bigint not null,
                        requested_by bigint not null, async_job_id bigint not null,
                        trigger_type varchar(32) not null, status varchar(32) not null,
                        error_code varchar(64), error_message varchar(500), created_at timestamptz not null,
                        started_at timestamptz, finished_at timestamptz, version_no bigint not null
                    )
                    """);
            statement.execute("""
                    create table report_result_snapshot (
                        id bigint primary key, source_app_id bigint not null, tenant_id bigint not null,
                        execution_id bigint not null, report_definition_id bigint not null,
                        report_version_id bigint not null, created_at timestamptz not null
                    )
                    """);
            statement.execute("""
                    create table resource_share_link (
                        id bigint primary key, app_id bigint not null, tenant_id bigint not null,
                        scenario varchar(64) not null, resource_type varchar(64) not null,
                        resource_code varchar(128) not null, status varchar(32) not null,
                        expires_at timestamptz not null
                    )
                    """);
        }

        PooledDataSource dataSource = new PooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(), POSTGRES.getPassword());
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment("test", new JdbcTransactionFactory(), dataSource));
        configuration.addMapper(ReportManagementQueryMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void openMapper() throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    truncate table resource_share_link, report_result_snapshot, report_execution,
                        report_version, report_definition, sys_user
                    """);
            statement.execute("insert into report_definition (id, app_id, code, name) values (201, 1, 'demo', '演示报表')");
            statement.execute("insert into report_version (id, app_id, revision_no, status) values (301, 1, 3, 'PUBLISHED')");
            statement.execute("insert into sys_user (id, username, display_name) values (1001, 'admin', '超级管理员')");
            statement.execute("""
                    insert into report_execution (
                        id, source_app_id, tenant_id, report_definition_id, report_version_id, requested_by,
                        async_job_id, trigger_type, status, created_at, started_at, finished_at, version_no)
                    values (
                        501, 1, 9, 201, 301, 1001, 701, 'API', 'SUCCEEDED',
                        '2026-08-23T01:00:00Z', '2026-08-23T01:00:01Z', '2026-08-23T01:00:02Z', 0)
                    """);
            statement.execute("""
                    insert into report_result_snapshot (
                        id, source_app_id, tenant_id, execution_id, report_definition_id,
                        report_version_id, created_at
                    ) values (
                        601, 1, 9, 501, 201, 301, '2026-08-23T01:00:02Z'
                    )
                    """);
            statement.execute("""
                    insert into resource_share_link (
                        id, app_id, tenant_id, scenario, resource_type, resource_code,
                        status, expires_at
                    ) values (
                        701, 1, 9, 'REPORT_SNAPSHOT_VIEW', 'REPORT_SNAPSHOT', '601',
                        'ACTIVE', '2026-09-01T00:00:00Z'
                    )
                    """);
        }
        session = sqlSessionFactory.openSession(true);
        mapper = session.getMapper(ReportManagementQueryMapper.class);
    }

    @AfterEach
    void closeSession() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    void pageExecutionsMapsRequesterColumnsBeforeTriggerType() {
        var items = mapper.pageExecutions(9L, new ReportExecutionPageQuery(
                null, null, null, null, null, null, null, 0, 20, 1L));

        assertThat(items).hasSize(1);
        assertThat(items.getFirst().requesterUsername()).isEqualTo("admin");
        assertThat(items.getFirst().requesterDisplayName()).isEqualTo("超级管理员");
        assertThat(items.getFirst().triggerType()).isEqualTo(ReportTriggerType.API);
        assertThat(items.getFirst().status()).isEqualTo(ReportExecutionStatus.SUCCEEDED);
        assertThat(items.getFirst().snapshotId()).isEqualTo(601L);
        assertThat(items.getFirst().submittedAt()).isEqualTo(Instant.parse("2026-08-23T01:00:00Z"));
    }

    @Test
    void pageSnapshotsReadsSharedFlagAndFilterFromResourceShareLink() {
        var sharedQuery = new ReportSnapshotPageQuery(null, null, true, null, null, null, 0, 20, 1L);
        var unsharedQuery = new ReportSnapshotPageQuery(null, null, false, null, null, null, 0, 20, 1L);

        var items = mapper.pageSnapshots(9L, sharedQuery);

        assertThat(items).hasSize(1);
        assertThat(items.getFirst().id()).isEqualTo(601L);
        assertThat(items.getFirst().shared()).isTrue();
        assertThat(mapper.countSnapshots(9L, sharedQuery)).isEqualTo(1L);
        assertThat(mapper.pageSnapshots(9L, unsharedQuery)).isEmpty();
        assertThat(mapper.countSnapshots(9L, unsharedQuery)).isZero();
    }

    private static Connection connection() throws Exception {
        return java.sql.DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
