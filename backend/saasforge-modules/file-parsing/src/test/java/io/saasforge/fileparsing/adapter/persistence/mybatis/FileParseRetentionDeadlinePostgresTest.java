package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.adapter.retention.FileParseArtifactRetentionContributor;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionMutationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class FileParseRetentionDeadlinePostgresTest {

    private static final Long TENANT_ID = 1L;
    private static final Long SOURCE_APP_ID = 1L;
    private static final Long EXPIRED_TERMINAL_REQUEST = 919001L;
    private static final Long OPEN_REQUEST = 919002L;
    private static final Long FRESH_TERMINAL_REQUEST = 919003L;
    private static final Instant NOW = Instant.parse("2026-08-24T02:00:00Z");
    private static final Instant ARTIFACT_CUTOFF = Instant.parse("2026-08-17T02:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static JdbcTemplate jdbcTemplate;
    private static org.springframework.transaction.support.TransactionTemplate transactions;
    private static FileParseArtifactRetentionContributor artifactContributor;
    private static io.saasforge.file.application.InternalArtifactApplicationService internalArtifacts;

    @org.junit.jupiter.api.BeforeAll
    static void initialize() throws Exception {
        var source = new org.apache.ibatis.datasource.unpooled.UnpooledDataSource("org.postgresql.Driver",
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(source);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 2L, 2L);
        var configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new org.apache.ibatis.mapping.Environment("test",
                new org.mybatis.spring.transaction.SpringManagedTransactionFactory(), source));
        configuration.addMapper(FileParseRequestMapper.class);
        configuration.addMapper(FileParseCandidateItemMapper.class);
        configuration.addMapper(FileParseReviewMapper.class);
        configuration.addMapper(FileParseStageReceiptMapper.class);
        var sql = new org.mybatis.spring.SqlSessionTemplate(
                new com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder().build(configuration));
        jdbcTemplate = new JdbcTemplate(source);
        transactions = new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
        internalArtifacts = org.mockito.Mockito.mock(io.saasforge.file.application.InternalArtifactApplicationService.class);
        artifactContributor = new FileParseArtifactRetentionContributor(sql.getMapper(FileParseStageReceiptMapper.class), internalArtifacts);
    }

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.clearInvocations(internalArtifacts);
        jdbcTemplate.update("delete from file_parse_debug_source_pin");
        jdbcTemplate.update("""
                delete from file_parse_review
                where request_id in (?, ?, ?)
                """, EXPIRED_TERMINAL_REQUEST, OPEN_REQUEST, FRESH_TERMINAL_REQUEST);
        jdbcTemplate.update("""
                delete from file_parse_candidate_item
                where request_id in (?, ?, ?)
                """, EXPIRED_TERMINAL_REQUEST, OPEN_REQUEST, FRESH_TERMINAL_REQUEST);
        jdbcTemplate.update("""
                delete from file_parse_result
                where request_id in (?, ?, ?)
                """, EXPIRED_TERMINAL_REQUEST, OPEN_REQUEST, FRESH_TERMINAL_REQUEST);
        jdbcTemplate.update("""
                delete from file_parse_stage_receipt
                where request_id in (?, ?, ?)
                """, EXPIRED_TERMINAL_REQUEST, OPEN_REQUEST, FRESH_TERMINAL_REQUEST);
        jdbcTemplate.update("""
                delete from file_parse_request
                where id in (?, ?, ?)
                """, EXPIRED_TERMINAL_REQUEST, OPEN_REQUEST, FRESH_TERMINAL_REQUEST);
        jdbcTemplate.update("""
                delete from file_binding
                where file_id in (919101, 919102, 919103)
                   or id in (919201, 919202, 919203)
                """);
        jdbcTemplate.update("""
                delete from file_asset
                where id in (919101, 919102, 919103)
                   or file_code in ('FPRET-IN', 'FPRET-OCR', 'FPRET-EVD')
                """);
        jdbcTemplate.update("""
                insert into file_parse_profile (
                    id, app_id, profile_code, display_name, business_handler_code, current_version_id,
                    status, created_at, created_by_type, created_by_id, created_by_ref,
                    updated_at, updated_by_type, updated_by_id, updated_by_ref, row_version_no
                ) values (919501, ?, 'retention-test', 'Retention test', 'retention-handler', null,
                    'ACTIVE', now(), 'SYSTEM', null, 'retention-test-profile-bootstrap',
                    now(), 'SYSTEM', null, 'retention-test-profile-bootstrap', 0)
                on conflict (id) do nothing
                """, SOURCE_APP_ID);
        jdbcTemplate.update("""
                insert into file_parse_profile_version (
                    id, app_id, profile_id, version_no, business_handler_code, status,
                    input_policy, stage_config, output_schema, quality_policy, review_policy,
                    retention_policy, content_hash, created_at, created_by_type, created_by_id, created_by_ref,
                    updated_at, updated_by_type, updated_by_id, updated_by_ref, published_at, published_by_type,
                    published_by_id, published_by_ref, row_version_no, published_display_name
                ) values (919601, ?, 919501, 1, 'retention-handler', 'PUBLISHED', '{}'::jsonb,
                    '[]'::jsonb, '{}'::jsonb, '{"minQualityScore":0}'::jsonb,
                    '{"required":true}'::jsonb, '{"intermediateDays":7}'::jsonb,
                    repeat('9', 64), now(), 'SYSTEM', null, 'retention-test-profile-bootstrap',
                    now(), 'SYSTEM', null, 'retention-test-profile-bootstrap',
                    now(), 'SYSTEM', null, 'retention-test-profile-bootstrap', 0, 'Retention test')
                on conflict (id) do nothing
                """, SOURCE_APP_ID);
        jdbcTemplate.update("""
                update file_parse_profile
                set current_version_id = 919601
                where id = 919501 and current_version_id is distinct from 919601
                """);
    }

    @Test
    void debugPinProtectsOriginalReceiptAndFileClosureUntilExplicitRelease() {
        seedRequest(EXPIRED_TERMINAL_REQUEST, "ACCEPTED", ARTIFACT_CUTOFF);
        seedSensitiveReceipt(EXPIRED_TERMINAL_REQUEST);
        jdbcTemplate.update("""
                insert into file_parse_debug_source_pin(id,tenant_id,source_app_id,owner_type,owner_id,source_request_id,
                    dependency_kind,dependency_id,dependency_digest,closure_digest,bound_by_type,bound_by_id,bound_at)
                values(919801,1,1,'REVISION',919802,?,'RECEIPT',919803,repeat('a',64),repeat('b',64),'SYS_USER',1,now())
                """, EXPIRED_TERMINAL_REQUEST);
        var context = new RetentionCleanupContext(TENANT_ID, SOURCE_APP_ID, 9901L, NOW, NOW, false,
                io.saasforge.retention.core.RetentionResourceScope.APP);
        assertThat(artifactContributor.findCandidates(context, null, 10).candidates()).isEmpty();
        assertThat(artifactContributor.apply(context, RetentionAction.DELETE, List.of(EXPIRED_TERMINAL_REQUEST)))
                .isEqualTo(RetentionMutationResult.deleted(0));
        org.mockito.Mockito.verifyNoInteractions(internalArtifacts);
        assertThat(jdbcTemplate.queryForObject("select output_artifact_refs::text from file_parse_stage_receipt where request_id=?", String.class,
                EXPIRED_TERMINAL_REQUEST)).contains("OCR_RAW");
        jdbcTemplate.update("update file_parse_debug_source_pin set unbound_by_type='SYS_USER',unbound_by_id=1,unbound_at=now(),version_no=1 where id=919801");
        assertThat(artifactContributor.findCandidates(context, null, 10).candidates()).hasSize(1);
        assertThat(artifactContributor.apply(context, RetentionAction.DELETE, List.of(EXPIRED_TERMINAL_REQUEST)))
                .isEqualTo(RetentionMutationResult.deleted(1));
    }

    @Test
    void cleanupWaitingForSourceLockRechecksPinAfterCreatorCommits() throws Exception {
        seedRequest(EXPIRED_TERMINAL_REQUEST, "ACCEPTED", ARTIFACT_CUTOFF);
        seedSensitiveReceipt(EXPIRED_TERMINAL_REQUEST);
        var context = new RetentionCleanupContext(TENANT_ID, SOURCE_APP_ID, 9901L, NOW, NOW, false,
                io.saasforge.retention.core.RetentionResourceScope.APP);
        var cleanup = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<RetentionMutationResult>>();
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            transactions.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject("select id from file_parse_request where id=? and tenant_id=1 and source_app_id=1 for update",
                        Long.class, EXPIRED_TERMINAL_REQUEST);
                jdbcTemplate.update("""
                        insert into file_parse_debug_source_pin(id,tenant_id,source_app_id,owner_type,owner_id,source_request_id,
                            dependency_kind,dependency_id,dependency_digest,closure_digest,bound_by_type,bound_by_id,bound_at)
                        values(919801,1,1,'REVISION',919802,?,'RECEIPT',919803,repeat('a',64),repeat('b',64),'SYS_USER',1,now())
                        """, EXPIRED_TERMINAL_REQUEST);
                var entered = new java.util.concurrent.CountDownLatch(1);
                cleanup.set(executor.submit(() -> transactions.execute(cleanupStatus -> {
                    entered.countDown();
                    return artifactContributor.apply(context, RetentionAction.DELETE, List.of(EXPIRED_TERMINAL_REQUEST));
                })));
                try {
                    assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                    org.assertj.core.api.Assertions.assertThatThrownBy(() -> cleanup.get().get(150, java.util.concurrent.TimeUnit.MILLISECONDS))
                            .isInstanceOf(java.util.concurrent.TimeoutException.class);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted);
                }
            });
            assertThat(cleanup.get().get(5, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(RetentionMutationResult.deleted(0));
        }
        org.mockito.Mockito.verifyNoInteractions(internalArtifacts);
        assertThat(jdbcTemplate.queryForObject("select output_artifact_refs::text from file_parse_stage_receipt where request_id=?", String.class,
                EXPIRED_TERMINAL_REQUEST)).contains("OCR_RAW");
    }

    @Test
    void artifactDeadlineUsesAcceptedProfileAndRejectsCandidateReadyAndOtherScopes() {
        seedRequest(EXPIRED_TERMINAL_REQUEST, "ACCEPTED", ARTIFACT_CUTOFF);
        seedSensitiveReceipt(EXPIRED_TERMINAL_REQUEST);
        var context = new RetentionCleanupContext(TENANT_ID, SOURCE_APP_ID, 9901L, NOW, NOW, false,
                io.saasforge.retention.core.RetentionResourceScope.APP);
        assertThat(artifactContributor.findCandidates(context, null, 10).candidates())
                .extracting(RetentionCandidate::resourceId).containsExactly(EXPIRED_TERMINAL_REQUEST);
        assertThat(artifactContributor.findCandidates(new RetentionCleanupContext(TENANT_ID + 1,
                SOURCE_APP_ID, 9901L, NOW, NOW, false,
                io.saasforge.retention.core.RetentionResourceScope.APP), null, 10).candidates()).isEmpty();
        assertThat(artifactContributor.findCandidates(new RetentionCleanupContext(TENANT_ID,
                SOURCE_APP_ID + 1, 9901L, NOW, NOW, false,
                io.saasforge.retention.core.RetentionResourceScope.APP), null, 10).candidates()).isEmpty();
        jdbcTemplate.update("update file_parse_request set status = 'CANDIDATE_READY' where id = ?",
                EXPIRED_TERMINAL_REQUEST);
        assertThat(artifactContributor.findCandidates(context, null, 10).candidates()).isEmpty();
        assertThat(artifactContributor.apply(context, RetentionAction.DELETE,
                List.of(EXPIRED_TERMINAL_REQUEST))).isEqualTo(RetentionMutationResult.deleted(0));
    }

    @Test
    void artifactApplyRechecksDeadlineBeforeDeletingFiles() {
        seedRequest(FRESH_TERMINAL_REQUEST, "ACCEPTED", ARTIFACT_CUTOFF.plusSeconds(1));
        seedReceipt(FRESH_TERMINAL_REQUEST, "{\"OCR_RAW\":{\"fileCode\":\"FRESH-OCR\"}}");
        var context = new RetentionCleanupContext(TENANT_ID, SOURCE_APP_ID, 9901L, NOW, NOW, false,
                io.saasforge.retention.core.RetentionResourceScope.APP);
        assertThat(artifactContributor.apply(context, RetentionAction.DELETE, List.of(FRESH_TERMINAL_REQUEST)))
                .isEqualTo(RetentionMutationResult.deleted(0));
        org.mockito.Mockito.verifyNoInteractions(internalArtifacts);
        assertThat(jdbcTemplate.queryForObject("select output_artifact_refs::text from file_parse_stage_receipt where request_id = ?",
                String.class, FRESH_TERMINAL_REQUEST)).contains("FRESH-OCR");
    }

    @Test
    void acceptedRequestsUseTheirOwnPublishedProfileRetentionInsteadOfCurrentSelection() {
        jdbcTemplate.update("""
                insert into file_parse_profile_version (
                    id, app_id, profile_id, version_no, business_handler_code, status,
                    input_policy, stage_config, output_schema, quality_policy, review_policy,
                    retention_policy, content_hash, created_at, created_by_type, created_by_ref,
                    updated_at, updated_by_type, updated_by_ref, published_at, published_by_type,
                    published_by_ref, row_version_no, published_display_name)
                select 919602, app_id, profile_id, 2, business_handler_code, 'PUBLISHED',
                    input_policy, stage_config, output_schema, quality_policy, review_policy,
                    '{"intermediateDays":1}'::jsonb,
                    repeat('8', 64), created_at, created_by_type, created_by_ref,
                    updated_at, updated_by_type, updated_by_ref, published_at, published_by_type,
                    published_by_ref, 0, published_display_name
                from file_parse_profile_version where id = 919601
                on conflict (id) do nothing
                """);
        seedRequest(EXPIRED_TERMINAL_REQUEST, "PARTIALLY_ACCEPTED", NOW.minusSeconds(2 * 86400));
        seedRequest(FRESH_TERMINAL_REQUEST, "REJECTED", NOW.minusSeconds(2 * 86400));
        jdbcTemplate.update("update file_parse_request set profile_version_id = 919602 where id = ?",
                EXPIRED_TERMINAL_REQUEST);
        seedSensitiveReceipt(EXPIRED_TERMINAL_REQUEST);
        seedSensitiveReceipt(FRESH_TERMINAL_REQUEST);
        jdbcTemplate.update("update file_parse_stage_receipt set output_artifact_refs = '{\"OCR_RAW\":\"artifact\"}'::jsonb");
        jdbcTemplate.update("update file_parse_profile set current_version_id = 919602 where id = 919501");
        var context = new RetentionCleanupContext(TENANT_ID, SOURCE_APP_ID, 9901L, NOW, NOW, false,
                io.saasforge.retention.core.RetentionResourceScope.APP);
        assertThat(artifactContributor.findCandidates(context, null, 10).candidates())
                .extracting(RetentionCandidate::resourceId).containsExactly(EXPIRED_TERMINAL_REQUEST);
        assertThat(artifactContributor.apply(context, RetentionAction.DELETE,
                List.of(EXPIRED_TERMINAL_REQUEST, FRESH_TERMINAL_REQUEST)))
                .isEqualTo(RetentionMutationResult.deleted(1));
        assertThat(jdbcTemplate.queryForObject("select output_artifact_refs::text from file_parse_stage_receipt where request_id = ?",
                String.class, EXPIRED_TERMINAL_REQUEST)).isEqualTo("{}");
        assertThat(jdbcTemplate.queryForObject("select output_artifact_refs::text from file_parse_stage_receipt where request_id = ?",
                String.class, FRESH_TERMINAL_REQUEST)).contains("OCR_RAW");
        assertThat(jdbcTemplate.queryForObject("select count(*) from file_parse_stage_receipt where output_payload is not null and output_redacted_at is null",
                Long.class)).isEqualTo(2);
    }

    @Test
    void dueRequestsInOtherAppsAndTenantsKeepArtifactsAndPayloads() {
        jdbcTemplate.update("""
                insert into file_parse_profile (
                    id, app_id, profile_code, display_name, business_handler_code, status,
                    created_at, created_by_type, created_by_ref, updated_at, updated_by_type, updated_by_ref, row_version_no)
                select 919511, 2, profile_code, display_name, business_handler_code, status,
                    created_at, created_by_type, created_by_ref, updated_at, updated_by_type, updated_by_ref, 0
                from file_parse_profile where id = 919501 on conflict (id) do nothing
                """);
        jdbcTemplate.update("""
                insert into file_parse_profile_version (
                    id, app_id, profile_id, version_no, business_handler_code, status,
                    input_policy, stage_config, output_schema, quality_policy, review_policy,
                    retention_policy, content_hash, created_at, created_by_type, created_by_ref,
                    updated_at, updated_by_type, updated_by_ref, published_at, published_by_type,
                    published_by_ref, row_version_no, published_display_name)
                select 919611, 2, 919511, version_no, business_handler_code, status,
                    input_policy, stage_config, output_schema, quality_policy, review_policy,
                    retention_policy, content_hash, created_at, created_by_type, created_by_ref,
                    updated_at, updated_by_type, updated_by_ref, published_at, published_by_type,
                    published_by_ref, 0, published_display_name
                from file_parse_profile_version where id = 919601 on conflict (id) do nothing
                """);
        seedRequest(EXPIRED_TERMINAL_REQUEST, "ACCEPTED", ARTIFACT_CUTOFF);
        seedRequest(FRESH_TERMINAL_REQUEST, "FAILED", ARTIFACT_CUTOFF);
        seedRequest(OPEN_REQUEST, "CANCELLED", ARTIFACT_CUTOFF);
        seedSensitiveReceipt(EXPIRED_TERMINAL_REQUEST);
        seedSensitiveReceipt(FRESH_TERMINAL_REQUEST);
        seedSensitiveReceipt(OPEN_REQUEST);
        jdbcTemplate.update("update file_parse_request set tenant_id = 2 where id = ?", FRESH_TERMINAL_REQUEST);
        jdbcTemplate.update("update file_parse_stage_receipt set tenant_id = 2 where request_id = ?", FRESH_TERMINAL_REQUEST);
        jdbcTemplate.update("update file_parse_request set source_app_id = 2, profile_id = 919511, profile_version_id = 919611 where id = ?", OPEN_REQUEST);
        jdbcTemplate.update("update file_parse_stage_receipt set source_app_id = 2 where request_id = ?", OPEN_REQUEST);
        var context = new RetentionCleanupContext(TENANT_ID, SOURCE_APP_ID, 9901L, NOW, NOW, false,
                io.saasforge.retention.core.RetentionResourceScope.APP);
        assertThat(artifactContributor.findCandidates(context, null, 10).candidates())
                .extracting(RetentionCandidate::resourceId).containsExactly(EXPIRED_TERMINAL_REQUEST);
        assertThat(artifactContributor.apply(context, RetentionAction.DELETE,
                List.of(EXPIRED_TERMINAL_REQUEST, FRESH_TERMINAL_REQUEST, OPEN_REQUEST)))
                .isEqualTo(RetentionMutationResult.deleted(1));
        assertThat(jdbcTemplate.queryForObject("select count(*) from file_parse_stage_receipt where output_artifact_refs != '{}'::jsonb", Long.class))
                .isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("select count(*) from file_parse_stage_receipt where output_payload is not null and output_redacted_at is null", Long.class))
                .isEqualTo(3);
    }

    private void seedRequest(Long requestId, String status, Instant terminalAt) {
        Map<String, Object> profile = jdbcTemplate.queryForMap("""
                select version.id as profile_version_id, version.profile_id
                from file_parse_profile_version version
                where version.app_id = ? and version.id = 919601
                """, SOURCE_APP_ID);
        jdbcTemplate.update("""
                insert into file_parse_request (
                    id, tenant_id, source_app_id, profile_id, profile_version_id, profile_code,
                    business_handler_code, input_file_code, input_digest, biz_type, biz_id,
                    async_job_id, idempotency_key, status, requested_by_type, requested_by_id,
                    created_at, candidate_ready_at, terminal_at, version_no
                ) values (?, ?, ?, ?, ?, 'retention-test', 'retention-handler',
                    ?, ?, 'FILE_PARSE_REQUEST', ?, ?, ?, ?, 'SYS_USER', 1,
                    ?, ?, ?, 0)
                """,
                requestId,
                TENANT_ID,
                SOURCE_APP_ID,
                profile.get("profile_id"),
                profile.get("profile_version_id"),
                "input-" + requestId,
                "b".repeat(64),
                requestId.toString(),
                919700L + requestId,
                "idem-" + requestId,
                status,
                Timestamp.from(NOW.minusSeconds(3600)),
                terminalAt == null ? null : Timestamp.from(terminalAt),
                terminalAt == null ? null : Timestamp.from(terminalAt)
        );
    }

    private void seedSensitiveReceipt(Long requestId) {
        seedReceipt(requestId, "{\"OCR_RAW\":\"artifact\"}");
        jdbcTemplate.update("""
                update file_parse_stage_receipt
                set output_payload = '{"candidate":{"amount":1}}'::jsonb,
                    output_payload_digest = ?, output_schema_version = 'v1'
                where request_id = ?
                """, "f".repeat(64), requestId);
    }

    private void seedReceipt(Long requestId, String outputArtifactRefs) {
        jdbcTemplate.update("""
                insert into file_parse_stage_receipt (
                    id, tenant_id, source_app_id, request_id, async_job_id, stage_code, stage_order,
                    processor_code, processor_version, stage_attempt, job_attempt, stage_idempotency_key,
                    execution_target, invocation_code, status, input_digest, output_digest,
                    input_artifact_refs, output_artifact_refs, safe_metrics, error_code, retryable,
                    callback_deadline, created_at, dispatched_at, completed_at, version_no,
                    request_generation
                ) values (?, ?, ?, ?, ?, 'EXTRACT', 3, 'retention.processor', 'v1', 1, 1, ?,
                    'IN_PROCESS', ?, 'SUCCEEDED', ?, ?, '{}'::jsonb, ?::jsonb, '{}'::jsonb,
                    null, false, null, ?, ?, ?, 0, 0)
                """,
                919300L + requestId,
                TENANT_ID,
                SOURCE_APP_ID,
                requestId,
                919700L + requestId,
                "e".repeat(64),
                "inv-" + requestId,
                "b".repeat(64),
                "f".repeat(64),
                outputArtifactRefs,
                Timestamp.from(NOW.minusSeconds(2000)),
                Timestamp.from(NOW.minusSeconds(1990)),
                Timestamp.from(NOW.minusSeconds(1980))
        );
    }

}
