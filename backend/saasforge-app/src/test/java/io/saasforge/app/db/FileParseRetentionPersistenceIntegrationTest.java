package io.saasforge.app.db;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.retention.RetentionJobFixture;
import io.saasforge.file.adapter.retention.FileObjectDeletionRetentionContributor;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.fileparsing.adapter.retention.FileParseArtifactRetentionContributor;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionMutationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "saasforge.redis.enabled=false",
                "saasforge.messaging.enabled=false"
        }
)
@Testcontainers(disabledWithoutDocker = true)
@Import(FileParseRetentionPersistenceIntegrationTest.StorageConfiguration.class)
class FileParseRetentionPersistenceIntegrationTest {

    private static final Long TENANT_ID = 1L;
    private static final Long SOURCE_APP_ID = 1L;
    private static final Long EXPIRED_TERMINAL_REQUEST = 919001L;
    private static final Long OPEN_REQUEST = 919002L;
    private static final Long FRESH_TERMINAL_REQUEST = 919003L;
    private static final Instant NOW = Instant.parse("2026-08-24T02:00:00Z");
    private static final Instant CANDIDATE_CUTOFF = Instant.parse("2026-07-25T02:00:00Z");
    private static final Instant ARTIFACT_CUTOFF = Instant.parse("2026-08-17T02:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private FileParseArtifactRetentionContributor artifactContributor;

    @Autowired
    private RecordingObjectStorage storage;

    @Autowired
    private FileObjectDeletionRetentionContributor objectDeletion;

    @Autowired
    private Clock clock;

    @Autowired
    private io.saasforge.fileparsing.port.FileParseStageReceiptRepository stageReceipts;

    @Autowired
    private io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec payloadJson;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactions;

    @Test
    void durableStageOutputIsScopedAndAtomicWithReceiptCompletion() {
        seedRequest(OPEN_REQUEST, "PROCESSING", null);
        seedReceipt(OPEN_REQUEST, "{}");
        long receiptId = 919300L + OPEN_REQUEST;
        jdbcTemplate.update("update file_parse_stage_receipt set status = 'PREPARED' where id = ?", receiptId);
        var boundary = new io.saasforge.fileparsing.application.pipeline.FileParseStageOutputService(stageReceipts, payloadJson,
                new tools.jackson.databind.json.JsonMapper());
        var stageOutput = boundary.snapshot(
                TENANT_ID,
                SOURCE_APP_ID,
                OPEN_REQUEST,
                receiptId,
                919601L,
                io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,
                0L,
                1,
                Map.of("candidate", Map.of("name", "Private Name"))
        );
        var template = new org.springframework.transaction.support.TransactionTemplate(transactions);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> template.execute(status -> {
            boundary.save(TENANT_ID, SOURCE_APP_ID, receiptId, 0L, stageOutput);
            stageReceipts.completePrepared(TENANT_ID, SOURCE_APP_ID, receiptId, 0,
                    io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus.SUCCEEDED, "digest",
                    Map.of(), Map.of(), null, false, NOW);
            throw new IllegalStateException("rollback completion");
        })).hasMessage("rollback completion");
        assertThat(stageReceipts.findById(TENANT_ID, SOURCE_APP_ID, receiptId).orElseThrow().stageOutput()).isNull();
        boundary.save(TENANT_ID, SOURCE_APP_ID, receiptId, 0L, stageOutput);
        var storedReceipt = stageReceipts.findById(TENANT_ID, SOURCE_APP_ID, receiptId).orElseThrow();
        assertThat(jdbcTemplate.queryForObject(
                "select jsonb_typeof(output_payload) from file_parse_stage_receipt where id = ?", String.class, receiptId))
                .isEqualTo("object");
        assertThat(jdbcTemplate.queryForObject(
                "select output_payload #>> '{payload,candidate,name}' from file_parse_stage_receipt where id = ?",
                String.class, receiptId)).isEqualTo("Private Name");
        assertThat(boundary.restore(storedReceipt, Map.of(),
                org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseArtifactPort.class)).toString())
                .contains("Private Name");
        assertThat(stageReceipts.findById(TENANT_ID + 1, SOURCE_APP_ID, receiptId)).isEmpty();
        assertThat(stageReceipts.findById(TENANT_ID, SOURCE_APP_ID + 1, receiptId)).isEmpty();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> boundary.save(TENANT_ID, SOURCE_APP_ID + 1,
                receiptId, 0L, stageOutput)).isInstanceOf(IllegalStateException.class);
        assertThat(stageReceipts.findById(TENANT_ID, SOURCE_APP_ID, receiptId).orElseThrow().safeMetrics()).isEmpty();
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void setUp() {
        storage.deletedObjectKeys.clear();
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
    void deletingDerivedFilesKeepsCandidateReviewAndReceiptBodiesIntact() {
        seedRequest(EXPIRED_TERMINAL_REQUEST, "ACCEPTED", CANDIDATE_CUTOFF.minusSeconds(1));
        seedResult(919011L, EXPIRED_TERMINAL_REQUEST);
        seedCandidate(919031L, EXPIRED_TERMINAL_REQUEST);
        seedReview(919021L, EXPIRED_TERMINAL_REQUEST, 919031L);
        seedSensitiveReceipt(EXPIRED_TERMINAL_REQUEST);
        jdbcTemplate.update("update file_parse_stage_receipt set output_artifact_refs = "
                + "'{\"OCR_RAW\":{\"fileCode\":\"FPRET-OCR\"}}'::jsonb where request_id=?", EXPIRED_TERMINAL_REQUEST);
        seedAsset(919102L, "FPRET-OCR", "object-ocr", "AVAILABLE");
        seedBinding(919202L, 919102L, "OCR_RAW");
        String candidate = jdbcTemplate.queryForObject(
                "select to_jsonb(c)::text from file_parse_candidate_item c where request_id=?", String.class, EXPIRED_TERMINAL_REQUEST);
        String review = jdbcTemplate.queryForObject(
                "select to_jsonb(r)::text from file_parse_review r where request_id=?", String.class, EXPIRED_TERMINAL_REQUEST);
        String output = jdbcTemplate.queryForObject(
                "select output_payload::text from file_parse_stage_receipt where request_id=?", String.class, EXPIRED_TERMINAL_REQUEST);

        var result = artifactContributor.apply(new RetentionCleanupContext(TENANT_ID, SOURCE_APP_ID, 9901L, NOW, NOW,
                false, io.saasforge.retention.core.RetentionResourceScope.APP), RetentionAction.DELETE,
                List.of(EXPIRED_TERMINAL_REQUEST));

        assertThat(result).isEqualTo(RetentionMutationResult.deleted(1));
        assertCommittedArtifactDeletion(919102L, 919202L);
        completePhysicalDeletion(919102L, "object-ocr");
        assertThat(jdbcTemplate.queryForObject(
                "select to_jsonb(c)::text from file_parse_candidate_item c where request_id=?", String.class, EXPIRED_TERMINAL_REQUEST))
                .isEqualTo(candidate);
        assertThat(jdbcTemplate.queryForObject(
                "select to_jsonb(r)::text from file_parse_review r where request_id=?", String.class, EXPIRED_TERMINAL_REQUEST))
                .isEqualTo(review);
        assertThat(jdbcTemplate.queryForObject(
                "select output_payload::text from file_parse_stage_receipt where request_id=?", String.class, EXPIRED_TERMINAL_REQUEST))
                .isEqualTo(output);
        assertThat(jdbcTemplate.queryForObject(
                "select output_redacted_at from file_parse_stage_receipt where request_id=?", Timestamp.class, EXPIRED_TERMINAL_REQUEST))
                .isNull();
    }

    @Test
    void artifactRetentionDeletesOnlyDerivedInternalArtifactsAndClearsOutputRefsForExpiredTerminalRequests() {
        seedRequest(EXPIRED_TERMINAL_REQUEST, "ACCEPTED", ARTIFACT_CUTOFF.minusSeconds(1));
        seedRequest(OPEN_REQUEST, "CREATED", null);
        seedRequest(FRESH_TERMINAL_REQUEST, "ACCEPTED", ARTIFACT_CUTOFF.plusSeconds(1));
        seedReceipt(EXPIRED_TERMINAL_REQUEST, "{\"EXTRACTED\":{\"fileCode\":\"FPRET-OCR\"}}");
        seedReceipt(OPEN_REQUEST, "{\"EXTRACTED\":{\"fileCode\":\"OPEN-OCR\"}}");
        seedReceipt(FRESH_TERMINAL_REQUEST, "{\"EXTRACTED\":{\"fileCode\":\"FRESH-OCR\"}}");
        seedAsset(919101L, "FPRET-IN", "object-input", "AVAILABLE");
        seedAsset(919102L, "FPRET-OCR", "object-ocr", "AVAILABLE");
        seedBinding(919201L, 919101L, "INPUT");
        seedBinding(919202L, 919102L, "OCR_RAW");

        RetentionCandidateBatch batch = artifactContributor.findCandidates(
                new RetentionCleanupContext(TENANT_ID, 1L, 9901L, NOW, NOW, false, io.saasforge.retention.core.RetentionResourceScope.APP),
                null,
                10
        );

        assertThat(batch.candidates()).containsExactly(new RetentionCandidate(
                EXPIRED_TERMINAL_REQUEST,
                RetentionAction.DELETE,
                ARTIFACT_CUTOFF.minusSeconds(1)
        ));

        RetentionMutationResult result = artifactContributor.apply(
                new RetentionCleanupContext(TENANT_ID, 1L, 9901L, NOW, NOW, false, io.saasforge.retention.core.RetentionResourceScope.APP),
                RetentionAction.DELETE,
                List.of(EXPIRED_TERMINAL_REQUEST)
        );

        assertThat(result).isEqualTo(RetentionMutationResult.deleted(1));
        assertCommittedArtifactDeletion(919102L, 919202L);
        completePhysicalDeletion(919102L, "object-ocr");
        assertThat(jdbcTemplate.queryForObject(
                "select status from file_asset where id = ?",
                String.class,
                919101L
        )).isEqualTo("AVAILABLE");
        assertThat(jdbcTemplate.queryForObject(
                "select status from file_asset where id = ?",
                String.class,
                919102L
        )).isEqualTo("DELETED");
        assertThat(jdbcTemplate.queryForObject(
                "select output_artifact_refs::text from file_parse_stage_receipt where request_id = ?",
                String.class,
                EXPIRED_TERMINAL_REQUEST
        )).isEqualTo("{}");
        assertThat(jdbcTemplate.queryForObject(
                "select output_artifact_refs::text from file_parse_stage_receipt where request_id = ?",
                String.class,
                OPEN_REQUEST
        )).isEqualTo("{\"EXTRACTED\": {\"fileCode\": \"OPEN-OCR\"}}");
    }

    @Test
    void artifactDeadlineRejectsCandidateReadyAndOtherScopes() {
        seedRequest(EXPIRED_TERMINAL_REQUEST, "ACCEPTED", ARTIFACT_CUTOFF);
        seedSensitiveReceipt(EXPIRED_TERMINAL_REQUEST);
        jdbcTemplate.update("update file_parse_stage_receipt set output_artifact_refs='{\"OCR_RAW\":\"artifact\"}'::jsonb");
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
        assertThat(storage.deletedObjectKeys).isEmpty();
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
        assertThat(jdbcTemplate.queryForObject("select output_payload::text from file_parse_stage_receipt where request_id = ?",
                String.class, FRESH_TERMINAL_REQUEST)).isNotNull();
    }

    private void assertCommittedArtifactDeletion(Long fileId, Long bindingId) {
        assertThat(jdbcTemplate.queryForObject("select status from file_asset where id=?", String.class, fileId))
                .isEqualTo("DELETED");
        assertThat(jdbcTemplate.queryForObject("select deleted_at from file_asset where id=?", Timestamp.class, fileId))
                .isNotNull();
        assertThat(jdbcTemplate.queryForObject("select object_deletion_source_app_id from file_asset where id=?", Long.class, fileId))
                .isEqualTo(SOURCE_APP_ID);
        assertThat(jdbcTemplate.queryForObject("select object_deleted_at from file_asset where id=?", Timestamp.class, fileId))
                .isNull();
        assertThat(jdbcTemplate.queryForObject("select object_deletion_job_id from file_asset where id=?", Long.class, fileId))
                .isNull();
        assertThat(jdbcTemplate.queryForObject("select unbound_at from file_binding where id=?", Timestamp.class, bindingId))
                .isNotNull();
        assertThat(jdbcTemplate.queryForObject("select unbound_by_type from file_binding where id=?", String.class, bindingId))
                .isEqualTo("SYSTEM");
        assertThat(jdbcTemplate.queryForObject("select unbound_by_id from file_binding where id=?", Long.class, bindingId))
                .isNull();
        assertThat(jdbcTemplate.queryForObject("select unbound_execution_reference from file_binding where id=?", String.class, bindingId))
                .isEqualTo("file-parse-retention:" + EXPIRED_TERMINAL_REQUEST);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from file_binding where tenant_id=? and file_id=? and unbound_at is null",
                Integer.class, TENANT_ID, fileId)).isZero();
        assertThat(storage.deletedObjectKeys).isEmpty();
    }

    private void completePhysicalDeletion(Long fileId, String objectKey) {
        Long jobId = RetentionJobFixture.running(jdbcTemplate, clock,
                io.saasforge.security.ExecutionScope.APP, SOURCE_APP_ID);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var context = new RetentionCleanupContext(TENANT_ID, SOURCE_APP_ID, jobId, now, now, false,
                io.saasforge.retention.core.RetentionResourceScope.APP);
        assertThat(objectDeletion.findCandidates(context, null, 10).candidates())
                .extracting(RetentionCandidate::resourceId).containsExactly(fileId);
        assertThat(objectDeletion.apply(context, RetentionAction.DELETE, List.of(fileId)))
                .isEqualTo(RetentionMutationResult.deleted(1));
        assertThat(storage.deletedObjectKeys).containsExactly(objectKey);
        assertThat(jdbcTemplate.queryForObject("select object_deleted_at from file_asset where id=?", Timestamp.class, fileId))
                .isEqualTo(Timestamp.from(now));
        assertThat(jdbcTemplate.queryForObject("select object_deletion_job_id from file_asset where id=?", Long.class, fileId))
                .isEqualTo(jobId);
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from file_asset asset
                join async_job job on job.job_id=asset.object_deletion_job_id
                where asset.id=? and job.tenant_id=asset.tenant_id
                    and job.source_app_id=asset.object_deletion_source_app_id
                    and job.job_type='data_retention_cleanup' and job.status='RUNNING'
                    and job.requested_by_type='SYSTEM' and job.requested_by_id is null
                """, Integer.class, fileId)).isEqualTo(1);
        assertThat(objectDeletion.findCandidates(context, null, 10).candidates()).isEmpty();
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

    private void seedResult(Long resultId, Long requestId) {
        jdbcTemplate.update("""
                insert into file_parse_result (
                    id, tenant_id, source_app_id, request_id, profile_version_id, schema_version,
                    candidate_digest, quality_score, candidate_count, issue_count, blocking_issue_count,
                    safe_summary, created_at
                ) values (?, ?, ?, ?, 919601, 'v1', ?, 92, 2, 0, 0,
                    '{"qualityScore":92}'::jsonb, ?)
                """,
                resultId,
                TENANT_ID,
                SOURCE_APP_ID,
                requestId,
                "c".repeat(64),
                Timestamp.from(NOW.minusSeconds(3000))
        );
    }

    private void seedReview(Long reviewId, Long requestId, Long candidateItemId) {
        jdbcTemplate.update("""
                insert into file_parse_review (
                    id, tenant_id, source_app_id, request_id, candidate_item_id, profile_version_id,
                    decision, reviewer_id, reviewed_candidate, reviewed_candidate_digest,
                    changed_field_names, reason_code, reason, business_result_type,
                    business_result_id, business_result_code, reviewed_at, redacted_at
                ) values (?, ?, ?, ?, ?, 919601, 'ACCEPTED', 1, '{"amount":1}'::jsonb, ?,
                    '["amount"]'::jsonb, 'MANUAL_CORRECTION', 'reason text',
                    'RETENTION_TEST', 'biz-1', 'BR-1', ?, null)
                """,
                reviewId,
                TENANT_ID,
                SOURCE_APP_ID,
                requestId,
                candidateItemId,
                "d".repeat(64),
                Timestamp.from(NOW.minusSeconds(1000))
        );
    }

    private void seedCandidate(Long candidateItemId, Long requestId) {
        jdbcTemplate.update("""
                insert into file_parse_candidate_item (
                    candidate_item_id, tenant_id, source_app_id, request_id, profile_version_id,
                    result_id, group_id, item_code, schema_version, candidate_payload,
                    candidate_digest, quality_score,
                    issue_count, blocking_issue_count, state, safe_summary, version_no,
                    created_by_type, created_by_id, created_by_ref, created_at,
                    updated_by_type, updated_by_id, updated_by_ref, updated_at, redacted_at
                ) select ?, ?, ?, ?, request.profile_version_id, null, null,
                    'candidate-retention', 'v1', '{"amount":1}'::jsonb,
                    ?, 92, 0, 0, 'ACCEPTED',
                    '{"qualityScore":92}'::jsonb, 0, 'SYSTEM', null, 'retention-test', ?,
                    'SYSTEM', null, 'retention-test', ?, null
                from file_parse_request request where request.id = ?
                """,
                candidateItemId,
                TENANT_ID,
                SOURCE_APP_ID,
                requestId,
                "e".repeat(64),
                Timestamp.from(NOW.minusSeconds(1500)),
                Timestamp.from(NOW.minusSeconds(1000)),
                requestId
        );
    }

    private void seedSensitiveReceipt(Long requestId) {
        seedReceipt(requestId, "{}");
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

    private void seedAsset(Long assetId, String fileCode, String objectKey, String status) {
        jdbcTemplate.update("""
                insert into file_asset (
                    id, tenant_id, file_code, original_filename, content_type, extension, size_bytes,
                    checksum_sha256, storage_provider, storage_bucket, object_key, object_version,
                    upload_mode, upload_expires_at, idempotency_key, status, sensitivity_level,
                    created_by_type, created_by_id, created_at, updated_at,
                    deleted_at, version_no
                ) values (?, ?, ?, ?, 'application/json', 'json', 32, ?, 'test',
                    'bucket', ?, null, 'DIRECT', null, ?, ?, 'INTERNAL',
                    'SYSTEM', null, ?, ?, null, 0)
                """,
                assetId,
                TENANT_ID,
                fileCode,
                fileCode + ".json",
                "a".repeat(64),
                objectKey,
                "file-asset-" + fileCode,
                status,
                Timestamp.from(NOW.minusSeconds(4000)),
                Timestamp.from(NOW.minusSeconds(3000))
        );
    }

    private void seedBinding(Long bindingId, Long fileId, String bizRole) {
        jdbcTemplate.update("""
                insert into file_binding (
                    id, tenant_id, source_app_id, file_id, biz_type, biz_id, biz_role, visibility, sort_order,
                    bound_by_type, bound_by_id, bound_execution_reference, bound_at, unbound_at
                ) values (?, ?, ?, ?, 'FILE_PARSE_REQUEST', ?, ?, 'INTERNAL', 0, 'SYSTEM', null, ?, ?, null)
                """,
                bindingId,
                TENANT_ID,
                SOURCE_APP_ID,
                fileId,
                EXPIRED_TERMINAL_REQUEST.toString(),
                bizRole,
                "file-parse-request:" + EXPIRED_TERMINAL_REQUEST,
                Timestamp.from(NOW.minusSeconds(2500))
        );
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StorageConfiguration {

        @Bean
        @Primary
        RecordingObjectStorage recordingObjectStorage() {
            return new RecordingObjectStorage();
        }
    }

    static final class RecordingObjectStorage implements ObjectStoragePort {

        private final List<String> deletedObjectKeys = new ArrayList<>();

        @Override
        public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) {
            return new PresignedUploadResponse(
                    URI.create("https://storage.example.test/upload"),
                    "PUT",
                    Map.of(),
                    request.expiresAt()
            );
        }

        @Override
        public void putObject(PutObjectRequest request) {
            // Not needed by this persistence test.
        }

        @Override
        public GetObjectResponse getObject(String objectKey) {
            return new GetObjectResponse(objectKey, "application/octet-stream", 0L, null, new byte[0]);
        }

        @Override
        public ObjectMetadata getObjectMetadata(String objectKey) {
            return new ObjectMetadata(objectKey, "application/octet-stream", 0L, null);
        }

        @Override
        public PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request) {
            return new PresignedAccessResponse(
                    URI.create("https://storage.example.test/access"),
                    "GET",
                    Map.of(),
                    request.expiresAt()
            );
        }

        @Override
        public void deleteObject(String objectKey) {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            deletedObjectKeys.add(objectKey);
        }
    }
}
