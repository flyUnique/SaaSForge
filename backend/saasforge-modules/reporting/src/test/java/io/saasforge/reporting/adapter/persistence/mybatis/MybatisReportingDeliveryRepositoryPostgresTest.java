package io.saasforge.reporting.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportScheduleMapper;
import io.saasforge.reporting.domain.schedule.ReportSchedule;
import io.saasforge.reporting.domain.schedule.ReportScheduleStatus;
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
class MybatisReportingDeliveryRepositoryPostgresTest {

    private static final Instant NOW = Instant.parse("2026-08-23T04:00:00Z");
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static SqlSessionFactory sqlSessionFactory;
    private SqlSession session;
    private MybatisReportScheduleRepository schedules;

    @BeforeAll
    static void createSchema() throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    create table report_schedule (
                        id bigint primary key, tenant_id bigint not null, source_app_id bigint not null,
                        report_definition_id bigint not null, report_code varchar(128) not null, report_version_id bigint,
                        scheduled_task_schedule_id bigint not null, schedule_name varchar(128) not null,
                        timezone varchar(64) not null, cron_expression varchar(128) not null,
                        selection_mode varchar(32) not null, route_binding_id bigint,
                        parameters_json jsonb not null,
                        execution_principal_id bigint not null, notification_policy_json jsonb not null,
                        share_policy_json jsonb not null, status varchar(32) not null, last_execution_id bigint,
                        last_snapshot_id bigint, last_trigger_at timestamptz, next_trigger_at timestamptz,
                        created_by bigint not null, updated_by bigint not null, created_at timestamptz not null,
                        updated_at timestamptz not null, version_no bigint not null
                    )
                    """);
        }

        PooledDataSource dataSource = new PooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(), POSTGRES.getPassword());
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment("test", new JdbcTransactionFactory(), dataSource));
        configuration.addMapper(ReportScheduleMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void openRepositories() throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute("truncate table report_schedule");
        }
        session = sqlSessionFactory.openSession(true);
        schedules = new MybatisReportScheduleRepository(session.getMapper(ReportScheduleMapper.class));
    }

    @AfterEach
    void closeSession() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    void scheduleRepositoryPersistsJsonbAndScopesReadsByTenantAndSourceApp() throws Exception {
        schedules.insert(schedule(901L, 1L, 1L, 7788L, "email"));
        schedules.insert(schedule(902L, 2L, 2L, 7788L, "sms"));

        assertThat(schedules.findById(1L, 1L, 901L)).map(ReportSchedule::id).contains(901L);
        assertThat(schedules.findById(1L, 2L, 901L)).isEmpty();
        assertThat(schedules.page(1L, 1L, 201L, 10, 0)).extracting(ReportSchedule::id).containsExactly(901L);
        assertThat(schedules.count(1L, 1L, 201L)).isEqualTo(1L);
        assertThat(jsonValue(901L, "parameters_json", "channel")).isEqualTo("email");

        assertThat(schedules.update(schedule(901L, 1L, 1L, 7788L, "portal", 1L))).isTrue();

        assertThat(jsonValue(901L, "parameters_json", "channel")).isEqualTo("portal");
        assertThat(schedules.findById(1L, 1L, 901L).orElseThrow().versionNo()).isEqualTo(1L);
    }

    @Test
    void scheduleRepositoryCanPageAllSchedulesWithoutReportFilter() {
        schedules.insert(schedule(901L, 1L, 1L, 201L, 7788L, "email"));
        schedules.insert(schedule(902L, 1L, 1L, 202L, 7789L, "sms"));
        schedules.insert(schedule(903L, 2L, 1L, 203L, 7790L, "other-tenant"));
        schedules.insert(schedule(904L, 1L, 2L, 204L, 7791L, "other-app"));

        assertThat(schedules.page(1L, 1L, null, 10, 0)).extracting(ReportSchedule::id)
                .containsExactlyInAnyOrder(901L, 902L);
        assertThat(schedules.count(1L, 1L, null)).isEqualTo(2L);
    }

    private static ReportSchedule schedule(Long id, Long tenantId, Long sourceAppId, Long taskScheduleId, String channel) {
        return schedule(id, tenantId, sourceAppId, 201L, taskScheduleId, channel, 0L);
    }

    private static ReportSchedule schedule(
            Long id,
            Long tenantId,
            Long sourceAppId,
            Long taskScheduleId,
            String channel,
            Long versionNo
    ) {
        return schedule(id, tenantId, sourceAppId, 201L, taskScheduleId, channel, versionNo);
    }

    private static ReportSchedule schedule(
            Long id,
            Long tenantId,
            Long sourceAppId,
            Long reportDefinitionId,
            Long taskScheduleId,
            String channel
    ) {
        return schedule(id, tenantId, sourceAppId, reportDefinitionId, taskScheduleId, channel, 0L);
    }

    private static ReportSchedule schedule(
            Long id,
            Long tenantId,
            Long sourceAppId,
            Long reportDefinitionId,
            Long taskScheduleId,
            String channel,
            Long versionNo
    ) {
        return new ReportSchedule(id, tenantId, sourceAppId, reportDefinitionId, "monthly-report", 301L, ReportSchedule.SelectionMode.FIXED, 900L, taskScheduleId,
                "Monthly report", "Asia/Hong_Kong", "0 0 9 * * *",
                OBJECT_MAPPER.createObjectNode().put("channel", channel), 1001L,
                OBJECT_MAPPER.createObjectNode().put("event", "completed"), OBJECT_MAPPER.createObjectNode(),
                ReportScheduleStatus.ENABLED, null, null, null, NOW.plusSeconds(3600), 1001L, 1001L,
                NOW, NOW, versionNo);
    }

    private static String jsonValue(Long id, String column, String field) throws Exception {
        try (Connection connection = connection();
             var statement = connection.prepareStatement(
                     "select " + column + " ->> ? from report_schedule where id = ?"
             )) {
            statement.setString(1, field);
            statement.setLong(2, id);
            try (var resultSet = statement.executeQuery()) {
                assertThat(resultSet.next()).isTrue();
                return resultSet.getString(1);
            }
        }
    }

    private static Connection connection() throws Exception {
        return java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
