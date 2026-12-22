package io.saasforge.app.retention;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.contract.adapter.retention.ContractTemplatePreviewFileRetentionContributor;
import io.saasforge.file.application.CreateFileAccessUrlCommand;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.retention.application.RetentionCleanupCoordinator;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionRunRequest;
import io.saasforge.retention.core.RetentionRunSummary;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import io.micrometer.core.instrument.MeterRegistry;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "saasforge.data-retention.batch-size=2",
                "saasforge.data-retention.tenant-page-size=1"
        }
)
@Testcontainers(disabledWithoutDocker = true)
@Import(ContractTemplatePreviewFileRetentionIntegrationTest.StorageConfiguration.class)
class ContractTemplatePreviewFileRetentionIntegrationTest {

    private static final Long TENANT_ID = 1L;
    private static final Long ASSET_ONE = 996001L;
    private static final Long ASSET_TWO = 996002L;
    private static final Long ASSET_THREE = 996003L;
    private static final Long ASSET_FOUR = 996004L;
    private static final Long ASSET_SOLE = 996011L;
    private static final Long ASSET_SHARED = 996012L;
    private static final Long ASSET_ASYNC = 996021L;
    private static final Long BINDING_ONE = 996101L;
    private static final Long BINDING_TWO = 996102L;
    private static final Long BINDING_THREE = 996103L;
    private static final Long BINDING_FRESH = 996104L;
    private static final Long BINDING_GENERATED_ONLY = 996105L;
    private static final Long BINDING_SIGNED_ONLY = 996106L;
    private static final Long BINDING_SOLE = 996111L;
    private static final Long BINDING_SHARED_PREVIEW = 996112L;
    private static final Long BINDING_SHARED_GENERATED = 996113L;
    private static final Long BINDING_SHARED_SIGNED = 996114L;
    private static final Long BINDING_ASYNC = 996121L;
    private static final Long ASYNC_JOB = 996201L;
    private static final String PREVIEW_ID_ONE = "ctpa-" + "1".repeat(64);
    private static final String PREVIEW_ID_TWO = "ctpa-" + "2".repeat(64);
    private static final String PREVIEW_ID_THREE = "ctpa-" + "3".repeat(64);
    private static final String PREVIEW_ID_FRESH = "ctpa-" + "4".repeat(64);
    private static final String PREVIEW_ID_SOLE = "ctpa-" + "5".repeat(64);
    private static final String PREVIEW_ID_SHARED = "ctpa-" + "6".repeat(64);
    private static final String PREVIEW_ID_ASYNC = "ctpa-" + "7".repeat(64);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private Long currentJobId;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ContractTemplatePreviewFileRetentionContributor contributor;

    @Autowired
    private RetentionCleanupCoordinator coordinator;

    @Autowired
    private Clock clock;

    @Autowired
    private FileApplicationService fileService;

    @Autowired
    private RecordingObjectStorage storage;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void setUp() {
        storage.clear();
        jdbcTemplate.update("""
                delete from file_binding
                where id in (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                   or file_id in (?, ?, ?, ?, ?, ?, ?)
                """,
                BINDING_ONE,
                BINDING_TWO,
                BINDING_THREE,
                BINDING_FRESH,
                BINDING_GENERATED_ONLY,
                BINDING_SIGNED_ONLY,
                BINDING_SOLE,
                BINDING_SHARED_PREVIEW,
                BINDING_SHARED_GENERATED,
                BINDING_SHARED_SIGNED,
                BINDING_ASYNC,
                996199L,
                ASSET_ONE,
                ASSET_TWO,
                ASSET_THREE,
                ASSET_FOUR,
                ASSET_SOLE,
                ASSET_SHARED,
                ASSET_ASYNC
        );
        jdbcTemplate.update("""
                delete from file_asset
                where id in (?, ?, ?, ?, ?, ?, ?)
                   or file_code like 'T11-%'
                """,
                ASSET_ONE,
                ASSET_TWO,
                ASSET_THREE,
                ASSET_FOUR,
                ASSET_SOLE,
                ASSET_SHARED,
                ASSET_ASYNC
        );
        jdbcTemplate.update("delete from async_job where job_id = ?", ASYNC_JOB);
        currentJobId = RetentionJobFixture.running(jdbcTemplate, clock,
                io.saasforge.security.ExecutionScope.APP, 1L);
    }

    @Test
    void contributorScansPreviewBindingsWithStableCursorAndUsesThePartialRetentionIndex() {
        Instant cutoff = Instant.parse("2026-08-10T08:00:00Z");
        Instant sameBoundAt = cutoff.minusSeconds(60);
        seedAsset(ASSET_ONE, "T11-SCAN-1", "object-scan-1", sameBoundAt);
        seedAsset(ASSET_TWO, "T11-SCAN-2", "object-scan-2", sameBoundAt);
        seedAsset(ASSET_THREE, "T11-SCAN-3", "object-scan-3", cutoff);
        seedAsset(ASSET_FOUR, "T11-SCAN-FRESH", "object-scan-fresh",
                cutoff.plus(1, ChronoUnit.MICROS));
        seedBinding(BINDING_ONE, ASSET_ONE, "CONTRACT_TEMPLATE_PREVIEW", PREVIEW_ID_ONE,
                "CONTRACT_TEMPLATE_PREVIEW", sameBoundAt);
        seedBinding(BINDING_TWO, ASSET_TWO, "CONTRACT_TEMPLATE_PREVIEW", PREVIEW_ID_TWO,
                "CONTRACT_TEMPLATE_PREVIEW", sameBoundAt);
        seedBinding(BINDING_THREE, ASSET_THREE, "CONTRACT_TEMPLATE_PREVIEW", PREVIEW_ID_THREE,
                "CONTRACT_TEMPLATE_PREVIEW", cutoff);
        seedBinding(BINDING_FRESH, ASSET_FOUR, "CONTRACT_TEMPLATE_PREVIEW", PREVIEW_ID_FRESH,
                "CONTRACT_TEMPLATE_PREVIEW", cutoff.plus(1, ChronoUnit.MICROS));
        seedBinding(BINDING_GENERATED_ONLY, ASSET_ONE, "CONTRACT_INSTANCE", "5001",
                "CONTRACT_GENERATED_FILE", sameBoundAt);
        seedBinding(BINDING_SIGNED_ONLY, ASSET_TWO, "CONTRACT_INSTANCE", "5001",
                "ESIGN_SIGNED_FILE", sameBoundAt);

        RetentionCandidateBatch first = contributor.findCandidates(
                context(cutoff.plusSeconds(1), cutoff),
                null,
                2
        );
        RetentionCandidateBatch second = contributor.findCandidates(
                context(cutoff.plusSeconds(1), cutoff),
                first.nextCursor(),
                2
        );

        assertThat(first.candidates()).containsExactly(
                new RetentionCandidate(BINDING_ONE, RetentionAction.DELETE, sameBoundAt),
                new RetentionCandidate(BINDING_TWO, RetentionAction.DELETE, sameBoundAt)
        );
        assertThat(first.nextCursor()).isEqualTo(new RetentionCursor(sameBoundAt, BINDING_TWO));
        assertThat(first.hasMore()).isTrue();
        assertThat(second.candidates()).containsExactly(
                new RetentionCandidate(BINDING_THREE, RetentionAction.DELETE, cutoff)
        );
        assertThat(second.hasMore()).isFalse();

        String plan = explainPreviewRetentionQuery(cutoff);
        assertThat(plan).contains("idx_file_binding_contract_template_preview_retention");
    }

    @Test
    void coordinatorDryRunAndApplyExpirePreviewBindingsWhilePreservingSharedFormalFiles() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant expired = now.minus(25, ChronoUnit.HOURS);
        seedAsset(ASSET_SOLE, "T11-SOLE", "object-sole", expired);
        seedAsset(ASSET_SHARED, "T11-SHARED", "object-shared", expired);
        seedBinding(BINDING_SOLE, ASSET_SOLE, "CONTRACT_TEMPLATE_PREVIEW", PREVIEW_ID_SOLE,
                "CONTRACT_TEMPLATE_PREVIEW", expired);
        seedBinding(BINDING_SHARED_PREVIEW, ASSET_SHARED, "CONTRACT_TEMPLATE_PREVIEW", PREVIEW_ID_SHARED,
                "CONTRACT_TEMPLATE_PREVIEW", expired);
        seedBinding(BINDING_SHARED_GENERATED, ASSET_SHARED, "CONTRACT_INSTANCE", "5001",
                "CONTRACT_GENERATED_FILE", expired);
        seedBinding(BINDING_SHARED_SIGNED, ASSET_SHARED, "CONTRACT_INSTANCE", "5001",
                "ESIGN_SIGNED_FILE", expired);
        double dryRowsBefore = rowMetric("dry_run");
        double appliedRowsBefore = rowMetric("applied");

        RetentionRunSummary dryRun = coordinator.run(new RetentionRunRequest(true, Set.of("contract-template-preview-file")), io.saasforge.security.ExecutionScope.APP, 1L, currentJobId);

        assertThat(dryRun.candidateCount()).isEqualTo(2);
        assertThat(dryRun.deletedCount()).isZero();
        assertThat(activeBindingCount(BINDING_SOLE)).isOne();
        assertThat(activeBindingCount(BINDING_SHARED_PREVIEW)).isOne();
        assertThat(assetStatus(ASSET_SOLE)).isEqualTo("AVAILABLE");
        assertThat(storage.deletedObjectKeys).isEmpty();
        assertThat(rowMetric("dry_run") - dryRowsBefore).isEqualTo(2.0);

        RetentionRunSummary applied = coordinator.run(new RetentionRunRequest(false, Set.of("contract-template-preview-file")), io.saasforge.security.ExecutionScope.APP, 1L, currentJobId);

        assertThat(applied.candidateCount()).isEqualTo(2);
        assertThat(applied.deletedCount()).isEqualTo(2);
        assertThat(activeBindingCount(BINDING_SOLE)).isZero();
        assertThat(assetStatus(ASSET_SOLE)).isEqualTo("DELETED");
        assertThat(activeBindingCount(BINDING_SHARED_PREVIEW)).isZero();
        assertThat(assetStatus(ASSET_SHARED)).isEqualTo("AVAILABLE");
        assertThat(activeBindingCount(BINDING_SHARED_GENERATED)).isOne();
        assertThat(activeBindingCount(BINDING_SHARED_SIGNED)).isOne();
        assertThat(storage.deletedObjectKeys).containsExactly("object-sole");
        assertThat(rowMetric("applied") - appliedRowsBefore).isEqualTo(2.0);

        assertThatThrownBy(() -> fileService.createAccessUrl(new CreateFileAccessUrlCommand(
                superAdminContext(),
                "T11-SHARED",
                FileAccessAction.PREVIEW,
                "CONTRACT_TEMPLATE_PREVIEW",
                PREVIEW_ID_SHARED
        ))).isInstanceOf(FileAccessDeniedException.class);
        assertThat(storage.accessRequests).isEmpty();
    }

    @Test
    void previewFileCleanupDoesNotShortenContractPreviewAsyncJobRetention() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant expired = now.minus(25, ChronoUnit.HOURS);
        seedAsset(ASSET_ASYNC, "T11-ASYNC", "object-async", expired);
        seedBinding(BINDING_ASYNC, ASSET_ASYNC, "CONTRACT_TEMPLATE_PREVIEW", PREVIEW_ID_ASYNC,
                "CONTRACT_TEMPLATE_PREVIEW", expired);
        seedContractPreviewAsyncJob(expired);

        RetentionRunSummary summary = coordinator.run(new RetentionRunRequest(false, Set.of(
                        "contract-template-preview-file",
                        "async-job"
                )), io.saasforge.security.ExecutionScope.APP, 1L, currentJobId);

        assertThat(summary.deletedCount()).isEqualTo(1);
        assertThat(activeBindingCount(BINDING_ASYNC)).isZero();
        assertThat(assetStatus(ASSET_ASYNC)).isEqualTo("DELETED");
        assertThat(existingAsyncJobCount()).isOne();
        assertThat(asyncPayload()).contains("sampleData");
        assertThat(asyncResultPayload()).contains(PREVIEW_ID_ASYNC);
    }

    private RetentionCleanupContext context(Instant now, Instant cutoff) {
        return new RetentionCleanupContext(TENANT_ID, 1L, currentJobId, now, cutoff, false, io.saasforge.retention.core.RetentionResourceScope.APP);
    }

    private String explainPreviewRetentionQuery(Instant cutoff) {
        String plan = new TransactionTemplate(transactionManager).execute(status -> {
            jdbcTemplate.execute("set local enable_seqscan = off");
            return String.join("\n", jdbcTemplate.queryForList("""
                    explain select id as binding_id, bound_at
                    from file_binding
                    where tenant_id = 1
                      and biz_type = 'CONTRACT_TEMPLATE_PREVIEW'
                      and biz_role = 'CONTRACT_TEMPLATE_PREVIEW'
                      and unbound_at is null
                      and bound_at <= ?
                    order by bound_at asc, id asc
                    limit 2
                    """, String.class, Timestamp.from(cutoff)));
        });
        return plan == null ? "" : plan;
    }

    private void seedAsset(Long id, String fileCode, String objectKey, Instant at) {
        jdbcTemplate.update("""
                insert into file_asset (
                    id, tenant_id, file_code, original_filename, content_type, extension,
                    size_bytes, checksum_sha256, storage_provider, storage_bucket, object_key,
                    upload_mode, idempotency_key, status, sensitivity_level,
                    created_by_type, created_by_id, created_at, updated_at, version_no
                ) values (?, 1, ?, ?, 'application/pdf', 'pdf',
                    4, ?, 'test', 'bucket', ?, 'DIRECT', ?, 'AVAILABLE',
                    'INTERNAL', 'SYSTEM', null, ?, ?, 0)
                """,
                id,
                fileCode,
                fileCode + ".pdf",
                "a".repeat(64),
                objectKey,
                "t11:" + fileCode,
                Timestamp.from(at),
                Timestamp.from(at)
        );
    }

    private void seedBinding(
            Long id,
            Long fileId,
            String bizType,
            String bizId,
            String bizRole,
            Instant boundAt
    ) {
        jdbcTemplate.update("""
                insert into file_binding (
                    id, tenant_id, source_app_id, file_id, biz_type, biz_id, biz_role, visibility,
                    sort_order, bound_by_type, bound_by_id, bound_execution_reference, bound_at
                ) values (?, 1, 1, ?, ?, ?, ?, 'INTERNAL', 0, 'SYSTEM', null, ?, ?)
                """,
                id,
                fileId,
                bizType,
                bizId,
                bizRole,
                "contract-artifact:" + bizType + ":" + bizId,
                Timestamp.from(boundAt)
        );
    }

    private void seedContractPreviewAsyncJob(Instant finishedAt) {
        jdbcTemplate.update("""
                insert into async_job (
                    job_id, tenant_id, source_app_id, execution_scope, requested_by_type, job_type, biz_type, biz_id,
                    idempotency_key, trigger_mode, status, payload, result_payload, steps_payload,
                    max_attempts, attempts, progress_percent, progress_description,
                    next_run_at, finished_at, created_at, updated_at
                ) values (?, 1, 1, 'APP', 'SYSTEM', 'contract_template_preview', 'CONTRACT_TEMPLATE_PREVIEW', ?,
                    ?, 'MANUAL', 'SUCCEEDED', '{"sampleData":{"customer":"Acme"}}'::jsonb,
                    ?::jsonb, '[]'::jsonb, 3, 1, 100, 'completed', ?, ?, ?, ?)
                """,
                ASYNC_JOB,
                "ctpr-" + "8".repeat(64),
                PREVIEW_ID_ASYNC,
                "{\"previewId\":\"" + PREVIEW_ID_ASYNC + "\",\"fileCode\":\"T11-ASYNC\"}",
                Timestamp.from(finishedAt),
                Timestamp.from(finishedAt),
                Timestamp.from(finishedAt),
                Timestamp.from(finishedAt)
        );
    }

    private int activeBindingCount(Long bindingId) {
        return jdbcTemplate.queryForObject(
                "select count(*) from file_binding where id = ? and unbound_at is null",
                Integer.class,
                bindingId
        );
    }

    private String assetStatus(Long assetId) {
        return jdbcTemplate.queryForObject(
                "select status from file_asset where id = ?",
                String.class,
                assetId
        );
    }

    private int existingAsyncJobCount() {
        return jdbcTemplate.queryForObject(
                "select count(*) from async_job where job_id = ?",
                Integer.class,
                ASYNC_JOB
        );
    }

    private String asyncPayload() {
        return jdbcTemplate.queryForObject(
                "select payload::text from async_job where job_id = ?",
                String.class,
                ASYNC_JOB
        );
    }

    private String asyncResultPayload() {
        return jdbcTemplate.queryForObject(
                "select result_payload::text from async_job where job_id = ?",
                String.class,
                ASYNC_JOB
        );
    }

    private double rowMetric(String outcome) {
        return meterRegistry.counter(
                "saasforge.data.retention.rows",
                "target", "contract-template-preview-file",
                "action", "delete",
                "outcome", outcome
        ).count();
    }

    private static SecurityContext superAdminContext() {
        return new SecurityContext(
                new TenantContext(1L, "platform-default", "PLATFORM", "Default Platform", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1L, "Retention Integration", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(),
                List.of(),
                "trace-retention"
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
        private final List<PresignedAccessRequest> accessRequests = new ArrayList<>();

        @Override
        public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void putObject(PutObjectRequest request) {
        }

        @Override
        public GetObjectResponse getObject(String objectKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ObjectMetadata getObjectMetadata(String objectKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request) {
            accessRequests.add(request);
            return new PresignedAccessResponse(
                    URI.create("https://storage.test/access/" + request.fileCode()),
                    "GET",
                    Map.of(),
                    request.expiresAt()
            );
        }

        @Override
        public void deleteObject(String objectKey) {
            deletedObjectKeys.add(objectKey);
        }

        private void clear() {
            deletedObjectKeys.clear();
            accessRequests.clear();
        }
    }
}
