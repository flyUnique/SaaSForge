package io.saasforge.app.fileparsing;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseCandidateItemMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParsingEntityConverter;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseCandidateCursorRepository;
import io.saasforge.fileparsing.port.FileParseCandidateSummaryPredicate;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class FileParseCandidateCursorPersistenceTest {

    @Test
    void genericSummaryPredicateFiltersBusinessFieldsWithoutEmbeddingThemInSaaSForgeSql() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            var dataSource = new DriverManagerDataSource(
                    database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(dataSource);
            createTables(jdbc);
            insertRequest(jdbc, 101L, 7L, 2L);
            insertRequest(jdbc, 102L, 7L, 3L);
            insertResult(jdbc, 301L, 101L, 7L, 2L,
                    "{\"input\":{\"originalName\":\"invoice.pdf\"}}");
            insertCandidate(jdbc, 201L, 101L, 7L, 2L,
                    "{\"business\":{\"invoiceDate\":\"2026-09-01\",\"cashFlowType\":\"income\"}}",
                    "2026-09-17T03:00:00Z");
            insertCandidate(jdbc, 202L, 101L, 7L, 2L,
                    "{\"business\":{\"invoiceDate\":\"2026-08-31\",\"cashFlowType\":\"EXPENSE\"}}",
                    "2026-09-17T02:00:00Z");
            insertCandidate(jdbc, 203L, 101L, 7L, 2L,
                    "{\"business\":{\"invoiceNumber\":\"INV-3\"}}",
                    "2026-09-17T01:00:00Z");
            insertCandidate(jdbc, 204L, 102L, 7L, 3L,
                    "{\"business\":{\"invoiceDate\":\"2026-09-01\",\"cashFlowType\":\"INCOME\"}}",
                    "2026-09-17T04:00:00Z");

            MybatisConfiguration configuration = new MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.addMapper(FileParseCandidateItemMapper.class);
            MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(dataSource);
            factory.setConfiguration(configuration);
            try (var session = factory.getObject().openSession(true)) {
                var repository = new MybatisFileParseCandidateCursorRepository(
                        session.getMapper(FileParseCandidateItemMapper.class),
                        new FileParsingEntityConverter(new tools.jackson.databind.json.JsonMapper()));
                var dateRange = new FileParseCandidateSummaryPredicate.CoalescedTextRange(
                        List.of("business.invoiceDate", "business.statementDate", "business.periodStart"),
                        "2026-09-01", null, true);
                var income = new FileParseCandidateSummaryPredicate.TextEquality(
                        "business.cashFlowType", "INCOME", true);

                var incomeCandidates = repository.findReadyAfter(
                        7L, 2L, "app-b.invoice.v1", "ACCOUNTING_SOURCE", "41",
                        new FileParseCandidateSummaryPredicate(List.of(dateRange), List.of(income)),
                        null, null, 10
                );
                assertThat(incomeCandidates).extracting(item -> item.candidateItemId()).containsExactly(201L);
                assertThat(incomeCandidates.getFirst().requestSafeSummary())
                        .containsEntry("input", java.util.Map.of("originalName", "invoice.pdf"));

                assertThat(repository.findReadyAfter(
                        7L, 2L, "app-b.invoice.v1", "ACCOUNTING_SOURCE", "41",
                        new FileParseCandidateSummaryPredicate(List.of(dateRange), List.of()),
                        null, null, 10
                )).extracting(item -> item.candidateItemId()).containsExactly(201L, 203L);
            }
        }
    }

    private static void createTables(JdbcTemplate jdbc) {
        jdbc.execute("""
                create table file_parse_request (
                    id bigint primary key, tenant_id bigint not null, source_app_id bigint not null,
                    profile_code varchar(128) not null, biz_type varchar(128) not null, biz_id varchar(200) not null,
                    input_file_code varchar(128) not null, status varchar(32) not null
                )
                """);
        jdbc.execute("""
                create table file_parse_result (
                    id bigint primary key, tenant_id bigint not null, source_app_id bigint not null,
                    request_id bigint not null, safe_summary jsonb not null,
                    constraint uk_file_parse_result_request unique (tenant_id, request_id)
                )
                """);
        jdbc.execute("""
                create table file_parse_candidate_item (
                    candidate_item_id bigint primary key, tenant_id bigint not null, source_app_id bigint not null,
                    request_id bigint not null, state varchar(32) not null, candidate_digest char(64) not null,
                    quality_score integer, issue_count integer not null, blocking_issue_count integer not null,
                    safe_summary jsonb not null, version_no bigint not null, redacted_at timestamptz,
                    created_at timestamptz not null, updated_at timestamptz not null
                )
                """);
    }

    private static void insertRequest(JdbcTemplate jdbc, long id, long tenantId, long appId) {
        jdbc.update("""
                insert into file_parse_request (
                    id, tenant_id, source_app_id, profile_code, biz_type, biz_id,
                    input_file_code, status
                ) values (?, ?, ?, 'app-b.invoice.v1', 'ACCOUNTING_SOURCE', '41',
                    'FILE-' || ?, 'CANDIDATE_READY')
                """, id, tenantId, appId, id);
    }

    private static void insertResult(
            JdbcTemplate jdbc,
            long id,
            long requestId,
            long tenantId,
            long appId,
            String safeSummary
    ) {
        jdbc.update("""
                insert into file_parse_result (
                    id, tenant_id, source_app_id, request_id, safe_summary
                ) values (?, ?, ?, ?, cast(? as jsonb))
                """, id, tenantId, appId, requestId, safeSummary);
    }

    private static void insertCandidate(
            JdbcTemplate jdbc,
            long candidateId,
            long requestId,
            long tenantId,
            long appId,
            String safeSummary,
            String createdAt
    ) {
        jdbc.update("""
                insert into file_parse_candidate_item (
                    candidate_item_id, tenant_id, source_app_id, request_id, state, candidate_digest,
                    quality_score, issue_count, blocking_issue_count, safe_summary, version_no,
                    redacted_at, created_at, updated_at
                ) values (?, ?, ?, ?, 'READY', repeat('a', 64), 90, 0, 0,
                    cast(? as jsonb), 1, null, cast(? as timestamptz), cast(? as timestamptz))
                """, candidateId, tenantId, appId, requestId, safeSummary, createdAt, createdAt);
    }
}
