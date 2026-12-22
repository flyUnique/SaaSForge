package io.saasforge.app.fileparsing;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseRequestMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseIssueMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseIssueRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParsingEntityConverter;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseRequestRepository;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Real SQL verification of the bounded polling read; no application workers or migrations are started. */
@Testcontainers(disabledWithoutDocker = true)
class FileParseStatusPersistenceTest {
    @Test
    void statusIdsAreIntersectedWithTenantAppProfileBookAndBusinessScope() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            var dataSource = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(dataSource);
            jdbc.execute("""
                    create table file_parse_request (
                        id bigint primary key, tenant_id bigint, source_app_id bigint,
                        profile_id bigint, profile_version_id bigint, profile_code text, business_handler_code text,
                        input_file_code text, input_digest text, biz_type text, biz_id text, async_job_id bigint,
                        idempotency_key text, submission_mode text, current_stage_code text,
                        input_item_count integer, artifact_count integer, group_count integer,
                        candidate_item_count integer, blocking_issue_count integer, warning_issue_count integer,
                        status text, requested_by_type text, requested_by_id bigint, created_at timestamptz,
                        candidate_ready_at timestamptz, terminal_at timestamptz, active_checkpoint_id bigint,
                        detail_status_revealed boolean, version_no bigint
                    )
                    """);
            for (int id = 1; id <= 5; id++) {
                jdbc.update("""
                        insert into file_parse_request values (?, ?, ?, 11, 12, ?, 'handler', 'file', 'digest',
                            'DOCUMENT', ?, 13, 'idem', 'SINGLE_FILE', 'EXTRACT', 1, 0, 0, 0, 0, 0,
                            'PROCESSING', 'SYS_USER', 14, '2026-09-10T00:00:00Z', null, null, null, true, 1)
                        """, id, id == 3 ? 2 : 1, id == 2 ? 2 : 1, id == 4 ? "other" : "invoice", id == 5 ? "other-book" : "book");
            }
            jdbc.execute("""
                    create table file_parse_issue (
                        issue_id bigint primary key, tenant_id bigint, source_app_id bigint, request_id bigint,
                        stage_receipt_id bigint, group_id bigint, candidate_item_id bigint, artifact_id bigint,
                        issue_code text, severity text, blocking boolean, retryable boolean, safe_message text,
                        private_detail_ref text, raised_by_type text, raised_by_id bigint, raised_by_ref text, raised_at timestamptz
                    )
                    """);
            for (int id = 1; id <= 3; id++) {
                jdbc.update("""
                        insert into file_parse_issue values (?, 1, ?, 1, null, null, null, null,
                            'ERROR', 'BLOCKING', true, true, ?, null, 'SYS_USER', 14, null, '2026-09-10T00:00:00Z')
                        """, id, id == 3 ? 2 : 1, "safe error " + id);
            }
            var config = new MybatisConfiguration();
            config.addMapper(FileParseRequestMapper.class);
            config.addMapper(FileParseIssueMapper.class);
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(dataSource);
            factory.setConfiguration(config);
            try (var session = factory.getObject().openSession(true)) {
                var repository = new MybatisFileParseRequestRepository(session.getMapper(FileParseRequestMapper.class),
                        new FileParsingEntityConverter(new tools.jackson.databind.json.JsonMapper()));
                var issues = new MybatisFileParseIssueRepository(session.getMapper(FileParseIssueMapper.class),
                        new FileParsingEntityConverter(new tools.jackson.databind.json.JsonMapper()));
                assertThat(issues.findLatestByRequestIds(1L, 1L, List.of(1L)))
                        .singleElement().satisfies(issue -> assertThat(issue.safeMessage()).isEqualTo("safe error 2"));
                assertThat(issues.findLatestByRequestIds(1L, 2L, List.of(1L)))
                        .singleElement().satisfies(issue -> assertThat(issue.safeMessage()).isEqualTo("safe error 3"));
                assertThat(issues.findLatestByRequestIds(2L, 1L, List.of(1L))).isEmpty();
                var ids = List.of(1L, 2L, 3L, 4L, 5L, 999L);
                var scope = FileParseBusinessReadScope.only(Set.of("book"));
                assertThat(repository.findStatusSnapshots(1L, 1L, "invoice", "book", scope, ids))
                        .singleElement().satisfies(request -> {
                            assertThat(request.requestId()).isEqualTo(1L);
                            assertThat(request.currentStageCode()).isEqualTo(FileParseStageCode.EXTRACT);
                        });
                assertThat(repository.findStatusSnapshots(1L, 2L, "invoice", "book", scope, ids))
                        .extracting(FileParseRequestSnapshot::requestId).containsExactly(2L);
                assertThat(repository.findStatusSnapshots(2L, 1L, "invoice", "book", scope, ids))
                        .extracting(FileParseRequestSnapshot::requestId).containsExactly(3L);
                assertThat(repository.findStatusSnapshots(1L, 1L, "invoice", null, scope, ids))
                        .extracting(FileParseRequestSnapshot::requestId).containsExactly(1L);
                assertThat(repository.findStatusSnapshots(1L, 1L, "invoice", "other-book", scope, ids)).isEmpty();
                assertThat(repository.findStatusSnapshots(1L, 1L, "invoice", "book", scope, List.of())).isEmpty();
            }
        }
    }
}
