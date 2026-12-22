package io.saasforge.app.retention;

import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper;
import io.saasforge.security.AppContext;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.retention.application.DataRetentionException;
import io.saasforge.retention.application.DataRetentionProperties;
import io.saasforge.retention.application.RetentionCleanupCoordinator;
import io.saasforge.retention.application.RetentionExecutionLock;
import io.saasforge.retention.application.RetentionPolicyRegistry;
import io.saasforge.retention.application.RetentionScanProgressStore;
import io.saasforge.retention.adapter.metrics.DataRetentionMetrics;
import io.saasforge.retention.port.RetentionAppProvider;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.retention.port.RetentionReferenceGuard;
import io.saasforge.retention.port.RetentionTenantProvider;
import io.saasforge.retention.application.RetentionHoldService;
import io.saasforge.retention.core.RetentionRunRequest;
import io.saasforge.retention.core.RetentionRunSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"saasforge.data-retention.tenant-page-size=1", "saasforge.bootstrap.admin.enabled=true",
                "saasforge.bootstrap.admin.username=admin", "saasforge.bootstrap.admin.execution-id=retention-mq-fixture"}
)
@Testcontainers(disabledWithoutDocker = true)
class DataRetentionPersistenceIntegrationTest {

    private static final String MQ_ADMIN_PASSWORD = "Aa9!" + java.util.UUID.randomUUID();
    private static final Long TENANT_ONE = 1L;
    private static final Long TENANT_TWO = 992002L;
    private static final Long OUTBOX_DUE_TENANT_ONE = 995010L;
    private static final Long OUTBOX_NON_TERMINAL = 995011L;
    private static final Long OUTBOX_DUE_TENANT_TWO = 995012L;
    private static final Long HELD_ASYNC_JOB = 995021L;
    private static final Long REFERENCED_ASYNC_JOB = 995022L;
    private static final Long ACCEPTED_SUBMISSION_JOB = 995023L;
    private static final Long DETACHABLE_SUBMISSION_JOB = 995024L;
    private static final Long AI_INVOCATION = 995030L;
    private static final Long AI_RETAINED_INVOCATION = 995031L;
    private static final String AI_RESPONSE_PAYLOAD = "{\"message\":\"response-body\"}";
    private static final String AI_RESPONSE_DIGEST = "7397e6b98ecb11370680ab7f994d848d5cb34a77d7957f2c3b5b8966a164f2d9";
    private static final Long RETENTION_HOLD = 995040L;
    private static final Long REDACTED_NOTIFICATION_REQUEST = 995050L;
    private static final Long REDACTED_ASYNC_JOB = 995051L;
    private static final Long RACING_NOTIFICATION_REQUEST = 995052L;
    private static final Long RACING_NOTIFICATION_DELIVERY = 995053L;

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RetentionCleanupCoordinator coordinator;

    @Autowired
    private RetentionHoldService holdService;

    @Autowired
    private MessageRequestMapper messageRequestMapper;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private Clock clock;

    @Autowired
    private CredentialManagementService credentials;

    @Test
    void destroysDueTenantMaterialInsidePlatformRetentionJob() {
        var operator = new SecurityContext(
                new TenantContext(1L, "platform", "PLATFORM", "Platform", 0L),
                new AppContext(1L, "saasforge", "SaaSForge", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 1001L, "Credential operator", "INTERNAL"),
                Set.of(), Set.of("credential:record:write", "credential:record:rotate"), List.of(),
                "credential-retention-probe").withSessionId(889021L);
        var scope = new CredentialScope(1L, 1L);
        var credential = credentials.create(operator, new CreateCredentialCommand(scope, "retention-probe",
                "Retention probe", new CredentialMaterial.ApiKey("synthetic-first"), null));
        credentials.rotate(operator, new RotateCredentialCommand(scope, credential.id(), credential.versionNo(),
                new CredentialMaterial.ApiKey("synthetic-second"), null));
        int due = jdbcTemplate.update("""
                update credential_secret set destroy_after=?
                where credential_id=? and material_version=1
                """, Timestamp.from(clock.instant().minusSeconds(60)), credential.id());
        assertThat(due).isEqualTo(1);

        Long job = RetentionJobFixture.running(jdbcTemplate, clock, ExecutionScope.PLATFORM, null);
        RetentionRunSummary summary = coordinator.run(new RetentionRunRequest(false, Set.of("credential-secret-material")),
                ExecutionScope.PLATFORM, null, job);

        assertThat(summary.failedTargetCount()).as("cleanup summary %s", summary).isZero();
        assertThat(summary.deletedCount()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                select material_state from credential_secret where credential_id=? and material_version=1
                """, String.class, credential.id())).isEqualTo("DESTROYED");
    }

    @Test
    void scansSharedCredentialsInOnePlatformShardAndResumesWithAnExactOwner() throws Exception {
        long secondApp = 992072L;
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbcTemplate.getDataSource(), secondApp, 1L);
        var first = dueSharedMaterial(CredentialScope.app(1L), 1L, 120);
        var second = dueSharedMaterial(CredentialScope.app(secondApp), secondApp, 90);
        var global = dueSharedMaterial(CredentialScope.global(), 1L, 60);
        jdbcTemplate.update("update sys_app set status='DISABLED' where id=?", secondApp);
        String appTarget = "credential-app-secret-material";
        String platformTarget = "credential-platform-secret-material";
        var appRequest = new RetentionRunRequest(false, Set.of(appTarget));

        var skipped = coordinator.run(new RetentionRunRequest(false, Set.of(appTarget, platformTarget)),
                ExecutionScope.APP, 1L, RetentionJobFixture.running(jdbcTemplate, clock, ExecutionScope.APP, 1L));
        assertThat(skipped.deletedCount()).isZero();
        assertThat(oldMaterialState(first)).isEqualTo("AVAILABLE");
        assertThat(oldMaterialState(second)).isEqualTo("AVAILABLE");
        assertThat(oldMaterialState(global)).isEqualTo("AVAILABLE");
        for (String target : List.of("credential-secret-material", appTarget, platformTarget)) {
            assertThatThrownBy(() -> holdService.create(holdOperator(1L, 1001L, true),
                    new io.saasforge.retention.application.CreateRetentionHoldCommand(1L, 1L, target, first, "test", null)))
                    .isInstanceOfSatisfying(DataRetentionException.class,
                            error -> assertThat(error.errorCode()).isEqualTo("DATA_RETENTION_HOLD_UNSUPPORTED"));
        }
        Long job = RetentionJobFixture.running(jdbcTemplate, clock, ExecutionScope.PLATFORM, null);
        var oneRow = oneRowCoordinator();
        var jobs = application.getBean(AsyncJobRepository.class);
        jdbcTemplate.execute("""
                alter table async_job add constraint test_shared_retention_checkpoint
                    check (job_id<>%s or steps_payload='[]'::jsonb)
                """.formatted(job));
        try {
            var failed = oneRow.run(appRequest, ExecutionScope.PLATFORM, null, job);
            assertThat(failed.failedTargetCount()).isEqualTo(1);
            assertThat(failed.deletedCount()).isZero();
            assertThat(oldMaterialState(first)).isEqualTo("AVAILABLE");
            assertThat(jobs.findPlatformById(job).orElseThrow().steps()).isEmpty();
        } finally {
            jdbcTemplate.execute("alter table async_job drop constraint test_shared_retention_checkpoint");
        }

        var chunk = oneRow.run(appRequest, ExecutionScope.PLATFORM, null, job);
        assertThat(chunk.failedTargetCount()).isZero();
        assertThat(chunk.truncated()).isTrue();
        assertThat(chunk.deletedCount()).isEqualTo(1);
        assertThat(chunk.tenantCount()).isEqualTo(1);
        var persisted = jobs.findPlatformById(job).orElseThrow();
        assertThat(persisted.steps()).singleElement().satisfies(step -> {
            assertThat(step.stepName()).isEqualTo("retention-scan-" + appTarget);
            assertThat(step.resultPayload()).containsEntry("tenantId", persisted.tenantId().toString())
                    .containsEntry("cursorResourceId", first.toString()).doesNotContainKeys("sourceAppId", "afterTenantId");
        });
        assertThat(oldMaterialState(first)).isEqualTo("DESTROYED");
        assertThat(oldMaterialState(second)).isEqualTo("AVAILABLE");
        assertThat(oldMaterialState(global)).isEqualTo("AVAILABLE");

        var progress = application.getBean(AsyncJobProgressService.class);
        var step = persisted.steps().getFirst();
        var validCheckpoint = Map.copyOf(step.resultPayload());
        var wrongCheckpoint = new LinkedHashMap<>(validCheckpoint);
        wrongCheckpoint.remove("tenantId");
        wrongCheckpoint.put("sourceAppId", String.valueOf(secondApp));
        progress.updateStepResult(persisted, step.stepName(), step.status(), wrongCheckpoint, null);
        var invalid = coordinator.run(appRequest, ExecutionScope.PLATFORM, null, job);
        assertThat(invalid.failedTargetCount()).isEqualTo(1);
        assertThat(oldMaterialState(second)).isEqualTo("AVAILABLE");
        progress.updateStepResult(jobs.findPlatformById(job).orElseThrow(), step.stepName(), step.status(), validCheckpoint, null);

        var resumed = coordinator.run(appRequest, ExecutionScope.PLATFORM, null, job);
        assertThat(resumed.failedTargetCount()).isZero();
        assertThat(resumed.truncated()).isFalse();
        assertThat(resumed.deletedCount()).isEqualTo(2);
        assertThat(resumed.candidateCount()).isEqualTo(2);
        assertThat(resumed.tenantCount()).isEqualTo(1);
        assertThat(oldMaterialState(second)).isEqualTo("DESTROYED");
        assertThat(oldMaterialState(global)).isEqualTo("AVAILABLE");

        var platform = coordinator.run(new RetentionRunRequest(false, Set.of(platformTarget)),
                ExecutionScope.PLATFORM, null, RetentionJobFixture.running(jdbcTemplate, clock, ExecutionScope.PLATFORM, null));
        assertThat(platform.failedTargetCount()).isZero();
        assertThat(platform.deletedCount()).isEqualTo(1);
        assertThat(platform.tenantCount()).isEqualTo(1);
        assertThat(oldMaterialState(global)).isEqualTo("DESTROYED");
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from credential_secret
                where credential_id in (?,?,?) and material_version=1 and ciphertext is null and write_execution_reference like 'data-retention-job:%'
                """, Long.class, first, second, global)).isEqualTo(3L);
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from credential_secret
                where credential_id in (?,?,?) and material_version=2 and ciphertext is not null and material_state='AVAILABLE'
                """, Long.class, first, second, global)).isEqualTo(3L);
    }

    private Long dueSharedMaterial(CredentialScope scope, long appId, long age) {
        var operator = new SecurityContext(new TenantContext(1L, "admin", "ADMIN", "Admin", 1L),
                new AppContext(appId, "credential-retention-app", "Credential retention App", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 1001L, "Credential operator", "INTERNAL"),
                Set.of(io.saasforge.security.SecurityRoles.SUPER_ADMIN), Set.of(), List.of(), "credential-retention")
                .withSessionId(889021L);
        var record = credentials.create(operator, new CreateCredentialCommand(scope, "shared-retention",
                "Shared retention", new CredentialMaterial.ApiKey("synthetic-first"), null));
        credentials.rotate(operator, new RotateCredentialCommand(scope, record.id(), record.versionNo(),
                new CredentialMaterial.ApiKey("synthetic-second"), null));
        assertThat(jdbcTemplate.update("""
                update credential_secret set destroy_after=?
                where credential_id=? and material_version=1 and ciphertext is not null
                """, Timestamp.from(clock.instant().minusSeconds(age)), record.id())).isEqualTo(1);
        return record.id();
    }

    private String oldMaterialState(Long id) {
        return jdbcTemplate.queryForObject("select material_state from credential_secret where credential_id=? and material_version=1",
                String.class, id);
    }

    private RetentionCleanupCoordinator oneRowCoordinator() {
        var budget = new DataRetentionProperties();
        budget.setMaxRowsPerRun(1);
        return new RetentionCleanupCoordinator(application.getBean(RetentionPolicyRegistry.class),
                application.getBean(RetentionTenantProvider.class), application.getBean(RetentionAppProvider.class),
                application.getBean(RetentionHoldLookup.class),
                application.getBeanProvider(RetentionReferenceGuard.class).orderedStream().toList(), budget, clock, transactionManager,
                application.getBean(DataRetentionMetrics.class), application.getBean(RetentionExecutionLock.class),
                application.getBean(RetentionScanProgressStore.class));
    }

    @Test
    void independentResourceHoldsProtectAllStagesUntilEachIsReleasedInTwoApps() throws Exception {
        for (long app : new long[]{1, 992071}) {
            io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbcTemplate.getDataSource(), app, 1);
            long id = app + 99110000;
            jdbcTemplate.update("""
                    insert into audit_log(id,source_app_id,tenant_id,event_id,event_type,schema_version,actor_type,actor_id,
                    action,resource_type,outcome,occurred_at,payload_sensitivity,payload_persistence_policy,payload,
                    created_at,retention_class,retention_until,execution_scope)
                    values(?,?,1,?,'audit.recorded',1,'SYS_USER',31,'test.action','test.resource','SUCCESS',
                    '2020-01-01Z','INTERNAL','SUMMARY_ONLY','{"status":"OK"}','2020-01-01Z','SECURITY','2022-01-01Z','APP')
                    """,id,app,"hold-shared-"+app);
            var actor = holdOperator(app, 1001L, true);
            var hold = holdService.create(actor, new io.saasforge.retention.application.CreateRetentionHoldCommand(
                    app,1L,"audit-log",id,"original hold",null));
            var secondHold = holdService.create(actor, new io.saasforge.retention.application.CreateRetentionHoldCommand(
                    app,1L,"audit-log",id,"independent hold",null));
            var held = coordinator.run(new RetentionRunRequest(false,Set.of("audit-log")),
                    io.saasforge.security.ExecutionScope.APP,app,RetentionJobFixture.running(jdbcTemplate,clock,io.saasforge.security.ExecutionScope.APP,app));
            assertThat(held.heldCount()).isEqualTo(1);
            assertThat(held.deletedCount()).isZero();
            assertThat(jdbcTemplate.queryForObject("select payload_redacted_at is null from audit_log where id=?",Boolean.class,id)).isTrue();
            holdService.release(actor,hold.id());
            var stillHeld = coordinator.run(new RetentionRunRequest(false,Set.of("audit-log")),
                    io.saasforge.security.ExecutionScope.APP,app,RetentionJobFixture.running(jdbcTemplate,clock,io.saasforge.security.ExecutionScope.APP,app));
            assertThat(stillHeld.heldCount()).isEqualTo(1);
            assertThat(stillHeld.deletedCount()).isZero();
            holdService.release(actor,secondHold.id());
            var released = coordinator.run(new RetentionRunRequest(false,Set.of("audit-log")),
                    io.saasforge.security.ExecutionScope.APP,app,RetentionJobFixture.running(jdbcTemplate,clock,io.saasforge.security.ExecutionScope.APP,app));
            assertThat(released.deletedCount()).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject("select count(*) from audit_log where id=?",Integer.class,id)).isZero();
        }
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("saasforge.bootstrap.admin.password", () -> MQ_ADMIN_PASSWORD);
        registry.add("saasforge.credential.keyring.active-version", () -> "v1");
        registry.add("saasforge.credential.keyring.keys.v1",
                () -> java.util.Base64.getEncoder().encodeToString(new byte[32]));
    }

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("delete from file_parse_submission_item where id in (?, ?, ?, ?)",
                HELD_ASYNC_JOB, REFERENCED_ASYNC_JOB, ACCEPTED_SUBMISSION_JOB, DETACHABLE_SUBMISSION_JOB);
        jdbcTemplate.update("delete from file_parse_submission_batch where id in (?, ?, ?, ?)",
                HELD_ASYNC_JOB, REFERENCED_ASYNC_JOB, ACCEPTED_SUBMISSION_JOB, DETACHABLE_SUBMISSION_JOB);
        jdbcTemplate.update("delete from async_job where job_id in (?, ?)", ACCEPTED_SUBMISSION_JOB, DETACHABLE_SUBMISSION_JOB);
        jdbcTemplate.update("delete from message_delivery where id = ?", RACING_NOTIFICATION_DELIVERY);
        jdbcTemplate.update("delete from message_request where id = ?", RACING_NOTIFICATION_REQUEST);
        jdbcTemplate.update("delete from message_request where id = ?", REDACTED_NOTIFICATION_REQUEST);
        jdbcTemplate.update("delete from ai_invocation where id = ?", AI_RETAINED_INVOCATION);
        jdbcTemplate.update("delete from ai_invocation where id = ?", AI_INVOCATION);
        jdbcTemplate.update("delete from data_retention_hold where id = ?", RETENTION_HOLD);
        jdbcTemplate.update(
                "delete from async_job where job_id in (?, ?, ?)",
                HELD_ASYNC_JOB,
                REFERENCED_ASYNC_JOB,
                REDACTED_ASYNC_JOB
        );
        jdbcTemplate.update(
                "delete from messaging_outbox_message where outbox_id in (?, ?, ?)",
                OUTBOX_DUE_TENANT_ONE,
                OUTBOX_NON_TERMINAL,
                OUTBOX_DUE_TENANT_TWO
        );
        jdbcTemplate.update("""
                insert into sys_tenant (
                    id, tenant_code, tenant_name, tenant_type, status, isolation_mode, created_at, updated_at
                ) values (?, 'retention-integration-two', 'Retention Integration Tenant Two', 'PLATFORM',
                    'ACTIVE', 'SHARED_SCHEMA', now(), now())
                on conflict (id) do nothing
                """, TENANT_TWO);
    }

    @Test
    void deletesOnlyDueTerminalOutboxRowsAcrossTenantPages() {
        Instant old = clock.instant().minus(31, ChronoUnit.DAYS);
        insertOutbox(OUTBOX_DUE_TENANT_ONE, TENANT_ONE, "SENT", old);
        insertOutbox(OUTBOX_NON_TERMINAL, TENANT_ONE, "PENDING", old);
        insertOutbox(OUTBOX_DUE_TENANT_TWO, TENANT_TWO, "SENT", old);

        RetentionRunSummary summary = coordinator.run(new RetentionRunRequest(false, Set.of("messaging-outbox")), io.saasforge.security.ExecutionScope.APP, 1L, RetentionJobFixture.running(jdbcTemplate,clock,io.saasforge.security.ExecutionScope.APP,1L));

        assertThat(existingOutboxCount(OUTBOX_DUE_TENANT_ONE)).isZero();
        assertThat(existingOutboxCount(OUTBOX_DUE_TENANT_TWO)).isZero();
        assertThat(existingOutboxCount(OUTBOX_NON_TERMINAL)).isOne();
        assertThat(summary.tenantCount()).isGreaterThanOrEqualTo(2);
        assertThat(summary.candidateCount()).isEqualTo(2);
        assertThat(summary.deletedCount()).isEqualTo(2);
        assertThat(summary.failedTargetCount()).isZero();
    }

    @Test
    void legalHoldAndAiReferenceBothPreventAsyncJobDeletion() {
        Instant now = clock.instant();
        Instant old = now.minus(91, ChronoUnit.DAYS);
        insertAsyncJob(HELD_ASYNC_JOB, old);
        insertAsyncJob(REFERENCED_ASYNC_JOB, old);
        jdbcTemplate.update("update async_job set payload='{\"input\":\"synthetic\"}'::jsonb where job_id in (?,?)",
                HELD_ASYNC_JOB, REFERENCED_ASYNC_JOB);
        insertRetentionHold(now);
        insertAiInvocation(now);
        insertSubmissionItem(HELD_ASYNC_JOB, false);
        insertSubmissionItem(REFERENCED_ASYNC_JOB, false);

        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from pg_constraint c
                join pg_namespace n on n.oid = c.connamespace
                where n.nspname = current_schema() and c.contype = 'f'
                """, Long.class)).isZero();

        RetentionRunSummary summary = coordinator.run(new RetentionRunRequest(false, Set.of("async-job")), io.saasforge.security.ExecutionScope.APP, 1L, RetentionJobFixture.running(jdbcTemplate,clock,io.saasforge.security.ExecutionScope.APP,1L));

        assertThat(existingAsyncJobCount(HELD_ASYNC_JOB)).isOne();
        assertThat(existingAsyncJobCount(REFERENCED_ASYNC_JOB)).isOne();
        assertThat(jdbcTemplate.queryForObject("select payload->>'input' from async_job where job_id=?", String.class, HELD_ASYNC_JOB))
                .isEqualTo("synthetic");
        assertThat(jdbcTemplate.queryForObject("select payload->>'input' from async_job where job_id=?", String.class, REFERENCED_ASYNC_JOB))
                .isEqualTo("synthetic");
        assertThat(jdbcTemplate.queryForList("select async_job_id from file_parse_submission_item order by id", Long.class))
                .containsExactly(HELD_ASYNC_JOB, REFERENCED_ASYNC_JOB);
        assertThat(summary.candidateCount()).isEqualTo(2);
        assertThat(summary.heldCount()).isEqualTo(1);
        assertThat(summary.blockedCount()).isEqualTo(1);
        assertThat(summary.deletedCount()).isZero();
        assertThat(summary.failedTargetCount()).isZero();
    }

    @Test
    void acceptedSubmissionBlocksCleanupWhileNullableSubmissionReferenceIsDetached() {
        Instant old = clock.instant().minus(91, ChronoUnit.DAYS);
        insertAsyncJob(ACCEPTED_SUBMISSION_JOB, old);
        insertAsyncJob(DETACHABLE_SUBMISSION_JOB, old);
        insertSubmissionItem(ACCEPTED_SUBMISSION_JOB, true);
        insertSubmissionItem(DETACHABLE_SUBMISSION_JOB, false);

        var summary = coordinator.run(new RetentionRunRequest(false, Set.of("async-job")),
                io.saasforge.security.ExecutionScope.APP, 1L,
                RetentionJobFixture.running(jdbcTemplate, clock, io.saasforge.security.ExecutionScope.APP, 1L));

        assertThat(summary.candidateCount()).isEqualTo(2);
        assertThat(summary.blockedCount()).isEqualTo(1);
        assertThat(summary.deletedCount()).isEqualTo(1);
        assertThat(summary.failedTargetCount()).isZero();
        assertThat(existingAsyncJobCount(ACCEPTED_SUBMISSION_JOB)).isOne();
        assertThat(existingAsyncJobCount(DETACHABLE_SUBMISSION_JOB)).isZero();
        assertThat(jdbcTemplate.queryForObject("select async_job_id from file_parse_submission_item where id=?",
                Long.class, ACCEPTED_SUBMISSION_JOB)).isEqualTo(ACCEPTED_SUBMISSION_JOB);
        assertThat(jdbcTemplate.queryForObject("select async_job_id from file_parse_submission_item where id=?",
                Long.class, DETACHABLE_SUBMISSION_JOB)).isNull();
    }

    private void insertSubmissionItem(Long id, boolean accepted) {
        jdbcTemplate.update("""
                insert into file_parse_submission_batch(id,tenant_id,source_app_id,profile_code,biz_type,biz_id,
                    idempotency_key,request_digest,status,expected_item_count,requested_by_type,requested_by_id,created_at,updated_at)
                values (?,1,1,'retention-test','TEST',?,?,?,'PARTIAL',1,'SYS_USER',1,now(),now())
                """, id, id.toString(), "retention-" + id, "a".repeat(64));
        jdbcTemplate.update("""
                insert into file_parse_submission_item(id,batch_id,tenant_id,source_app_id,item_order,source_item_order,
                    source_file_code,safe_filename,content_type,size_bytes,checksum_sha256,biz_role,request_group_key,
                    status,file_code,request_id,async_job_id,error_code,created_at,updated_at)
                values (?,?,1,1,0,0,'retained-input','input.pdf','application/pdf',1,?,'INPUT','main',?,
                    'retained-result',?,?, 'SUBMISSION_FAILED',now(),now())
                """, id, id, "b".repeat(64), accepted ? "ACCEPTED" : "FAILED", id, id);
    }

    @Test
    void everyRegisteredTargetCanScanTheMigratedPostgresSchema() {
        RetentionRunSummary summary = coordinator.run(new RetentionRunRequest(true, Set.of()), io.saasforge.security.ExecutionScope.APP, 1L, RetentionJobFixture.running(jdbcTemplate,clock,io.saasforge.security.ExecutionScope.APP,1L));

        assertThat(summary.targets()).hasSize(29);
        assertThat(summary.targets()).containsKeys("bi-dashboard-export", "report-runtime", "file-parse-request", "file-parse-flow", "data-exchange-job");
        assertThat(summary.targets()).doesNotContainKeys("ai-access-log", "ocr-access-log", "verification-attempt",
                "verification", "ai-invocation", "ocr-recognition", "agent-scope-session",
                "agent-message", "agent-tool-call", "agent-approval");
        assertThat(summary.targets()).containsKeys("sandbox-instance", "credential-secret-material", "esignbao-provider-receipt");
        assertThat(summary.targets()).containsKeys("file-internal-upload", "file-parse-debug-staging", "file-parse-debug-run", "file-parse-debug-expected",
                "file-parse-tool-debug-run", "file-parse-tool-debug-staging");
        assertThat(summary.targets()).containsKey("contract-template-preview-file");
        assertThat(summary.failedTargetCount()).isZero();
    }

    @Test
    void holdsAndCleanupSummariesRemainAvailableAcrossTwoAppsWhenCentralWritesAreRejected() throws Exception {
        long before = jdbcTemplate.queryForObject("select count(*) from audit_log", Long.class);
        jdbcTemplate.execute("alter table audit_log add constraint retention_test_no_central_write check(false) not valid");
        try {
            for (long app : new long[]{1, 992073}) {
                io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbcTemplate.getDataSource(), app, 1L);
                var created = holdService.create(holdOperator(app, 1001L, true),
                        new io.saasforge.retention.application.CreateRetentionHoldCommand(app, 1L,
                                "messaging-outbox", app + 99120000, "native hold provenance", null));
                try {
                    var preview = coordinator.run(new RetentionRunRequest(true, Set.of("messaging-outbox")),
                            io.saasforge.security.ExecutionScope.APP, app, RetentionJobFixture.running(jdbcTemplate,clock,io.saasforge.security.ExecutionScope.APP,app));
                    assertThat(preview.dryRun()).isTrue();
                    assertThat(preview.failedTargetCount()).isZero();
                    var released = holdService.release(holdOperator(app, 1002L, true), created.id());
                    assertThat(released.createdBy()).isEqualTo(1001L);
                    assertThat(released.releasedBy()).isEqualTo(1002L);
                    assertThat(released.versionNo()).isEqualTo(1);
                    var cleanup = coordinator.run(new RetentionRunRequest(false, Set.of("messaging-outbox")),
                            io.saasforge.security.ExecutionScope.APP, app, RetentionJobFixture.running(jdbcTemplate,clock,io.saasforge.security.ExecutionScope.APP,app));
                    assertThat(cleanup.failedTargetCount()).isZero();
                } finally { jdbcTemplate.update("delete from data_retention_hold where id=?", created.id()); }
            }
            assertThat(jdbcTemplate.queryForObject("select count(*) from audit_log", Long.class)).isEqualTo(before);
        } finally { jdbcTemplate.execute("alter table audit_log drop constraint retention_test_no_central_write"); }
    }

    @Test
    void legalHoldApplicationServiceHasATransactionBoundary() {
        assertThat(AopUtils.isAopProxy(holdService)).isTrue();
    }

    @Test
    void legalHoldPreservesTrustedActorsAndCannotBeReleasedFromAnotherApp() {
        jdbcTemplate.update("""
                insert into sys_app(id, app_code, app_name, app_type, status, created_at, updated_at)
                values(992003, 'retention-app-two', 'Retention App Two', 'BUSINESS', 'ACTIVE', now(), now())
                on conflict(id) do nothing
                """);
        var command = new io.saasforge.retention.application.CreateRetentionHoldCommand(
                1L, TENANT_TWO, "messaging-outbox", 995070L, "trusted actor regression", null);
        var created = holdService.create(holdOperator(1L, 1001L, true), command);
        try {
            assertThatThrownBy(() -> holdService.release(holdOperator(1L, 1002L, false), created.id()))
                    .isInstanceOf(io.saasforge.retention.application.DataRetentionException.class);
            assertThatThrownBy(() -> holdService.release(holdOperator(992003L, 1002L, true), created.id()))
                    .isInstanceOf(io.saasforge.retention.application.DataRetentionException.class);
            assertThat(jdbcTemplate.queryForMap("select status, created_by, released_by from data_retention_hold where id=?", created.id()))
                    .containsEntry("status", "ACTIVE").containsEntry("created_by", 1001L)
                    .containsEntry("released_by", null);
            var released = holdService.release(holdOperator(1L, 1002L, true), created.id());
            assertThat(released.createdBy()).isEqualTo(1001L);
            assertThat(released.releasedBy()).isEqualTo(1002L);
            assertThat(jdbcTemplate.queryForMap("select created_by, released_by, app_id, tenant_id from data_retention_hold where id=?", created.id()))
                    .containsEntry("created_by", 1001L).containsEntry("released_by", 1002L)
                    .containsEntry("app_id", 1L).containsEntry("tenant_id", TENANT_TWO);
        } finally {
            jdbcTemplate.update("delete from data_retention_hold where id=?", created.id());
        }
    }

    private static io.saasforge.security.SecurityContext holdOperator(Long appId, Long actorId, boolean authorized) {
        return new io.saasforge.security.SecurityContext(
                new io.saasforge.security.TenantContext(1L, "platform", "PLATFORM", "Platform", 0L),
                new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER,
                        actorId, "Retention operator", "INTERNAL"), Set.of(),
                authorized ? Set.of("maintenance:data-retention:hold") : Set.of(), List.of(), "retention-hold-test");
    }

    @Test
    void notificationRecordBeforeDeleteAgeIsNotSelected() {
        Instant now = clock.instant();
        Instant old = now.minus(31, ChronoUnit.DAYS);
        jdbcTemplate.update("""
                insert into message_request (
                    id, tenant_id, source_app_id, request_source, message_type, biz_type, biz_id,
                    idempotency_key, status, retention_class, content_redacted_at,
                    variable_snapshot, recipient_snapshot, created_by_type, execution_reference,
                    created_at, updated_at, version_no
                ) values (?, 1, 1, 'SYSTEM', 'OPERATIONS', 'retention-test', ?,
                    ?, 'COMPLETED', 'OPERATIONAL', ?, '{}'::jsonb,
                    '{"recipients":[],"strategies":[]}'::jsonb, 'SYSTEM', ?, ?, ?, 0)
                """,
                REDACTED_NOTIFICATION_REQUEST,
                REDACTED_NOTIFICATION_REQUEST.toString(),
                "retention-notification-" + REDACTED_NOTIFICATION_REQUEST,
                Timestamp.from(now),
                "retention-fixture:request:" + REDACTED_NOTIFICATION_REQUEST,
                Timestamp.from(old),
                Timestamp.from(old)
        );

        RetentionRunSummary summary = coordinator.run(new RetentionRunRequest(true, Set.of("notification")), io.saasforge.security.ExecutionScope.APP, 1L, RetentionJobFixture.running(jdbcTemplate,clock,io.saasforge.security.ExecutionScope.APP,1L));

        assertThat(summary.candidateCount()).isZero();
    }

    @Test
    void asyncRecordBeforeDeleteAgeIsNotSelected() {
        insertAsyncJob(REDACTED_ASYNC_JOB, clock.instant().minus(31, ChronoUnit.DAYS));

        RetentionRunSummary summary = coordinator.run(new RetentionRunRequest(true, Set.of("async-job")), io.saasforge.security.ExecutionScope.APP, 1L, RetentionJobFixture.running(jdbcTemplate,clock,io.saasforge.security.ExecutionScope.APP,1L));

        assertThat(summary.candidateCount()).isZero();
    }

    @Test
    void notificationExecutionRecheckRejectsARequestWithALatePendingDelivery() {
        Instant now = clock.instant();
        Instant old = now.minus(181, ChronoUnit.DAYS);
        insertNotificationRequest(RACING_NOTIFICATION_REQUEST, old);

        assertThat(messageRequestMapper.findDueByClass(TENANT_ONE, 1L, "OPERATIONAL", now.minus(180, ChronoUnit.DAYS), null, null, 10)).extracting(candidate -> candidate.resourceId()).contains(RACING_NOTIFICATION_REQUEST);

        insertPendingDelivery(RACING_NOTIFICATION_DELIVERY, RACING_NOTIFICATION_REQUEST, now);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        List<Long> lockedIds = transaction.execute(status -> messageRequestMapper.lockDueRequests(TENANT_ONE, 1L, "OPERATIONAL", now.minus(180, ChronoUnit.DAYS), false, List.of(RACING_NOTIFICATION_REQUEST)));

        assertThat(lockedIds).isEmpty();
    }

    @Test
    void cleanupPreservesExpiredAiResultBodiesAndReplayDigest() {
        Instant now = clock.instant();
        Instant old = now.minus(31, ChronoUnit.DAYS);
        insertRetainedAiInvocation(AI_RETAINED_INVOCATION, old);
        assertThat(jdbcTemplate.queryForObject("select response_payload from ai_invocation where id = ?",
                String.class, AI_RETAINED_INVOCATION)).isEqualTo(AI_RESPONSE_PAYLOAD);

        RetentionRunSummary summary = coordinator.run(new RetentionRunRequest(false, Set.of()), io.saasforge.security.ExecutionScope.APP, 1L, RetentionJobFixture.running(jdbcTemplate,clock,io.saasforge.security.ExecutionScope.APP,1L));

        Map<String, Object> row = jdbcTemplate.queryForMap("""
                select status, response_payload, response_digest, response_redacted_at,
                       result_summary_payload::text
                from ai_invocation
                where id = ?
                """, AI_RETAINED_INVOCATION);
        assertThat(row.get("status")).isEqualTo("SUCCEEDED");
        assertThat(row.get("response_payload")).isEqualTo(AI_RESPONSE_PAYLOAD);
        assertThat(row.get("response_digest")).isEqualTo(AI_RESPONSE_DIGEST);
        assertThat(row.get("response_redacted_at")).isNull();
        assertThat(row.get("result_summary_payload").toString()).isEqualToIgnoringWhitespace("{\"outputFieldCount\":1}");
    }

    @Autowired
    private org.springframework.context.ApplicationContext application;

    private void insertOutbox(Long outboxId, Long tenantId, String status, Instant updatedAt) {
        var app=application.getBean(io.saasforge.security.AppContextResolver.class).requireAppContext(1L);
        var caller=application.getBean(io.saasforge.iam.application.IamAuthenticationService.class).createSecurityContext(1L,1L,app);
        var target=io.saasforge.app.messaging.PersistentMessagingPublicationFixture.configureKafkaDefault(application,caller,"retention-fixture");
        jdbcTemplate.update("""
                insert into messaging_outbox_message (
                    outbox_id, tenant_id, source_app_id, execution_scope, message_id, message_key, channel_code,
                    broker_type, status, attempts, max_attempts, next_run_at, sent_at,
                    created_at, updated_at, connection_id, connection_revision_id, binding_revision_id, binding_scope, binding_app_id
                ) values (?, ?, 1, 'APP', ?, ?, 'domain-event',
                    'KAFKA', ?, 0, 3, ?, ?, ?, ?, ?, ?, ?, 'APP',1)
                """,
                outboxId,
                tenantId,
                "retention-message-" + outboxId,
                "retention-key-" + outboxId,
                status,
                Timestamp.from(updatedAt),
                "SENT".equals(status) ? Timestamp.from(updatedAt) : null,
                Timestamp.from(updatedAt),
                Timestamp.from(updatedAt),target.connectionId(),target.connectionRevisionId(),target.bindingRevisionId()
        );
    }

    private void insertAsyncJob(Long jobId, Instant finishedAt) {
        jdbcTemplate.update("""
                insert into async_job (
                    job_id, tenant_id, source_app_id, execution_scope, requested_by_type, job_type, biz_type, biz_id,
                    trigger_mode, status, max_attempts, attempts, progress_percent,
                    next_run_at, finished_at, created_at, updated_at
                ) values (?, 1, 1, 'APP', 'SYSTEM', 'retention.integration', 'retention-test', ?,
                    'MANUAL', 'SUCCEEDED', 1, 1, 100, ?, ?, ?, ?)
                """,
                jobId,
                jobId.toString(),
                Timestamp.from(finishedAt),
                Timestamp.from(finishedAt),
                Timestamp.from(finishedAt),
                Timestamp.from(finishedAt)
        );
    }

    private void insertNotificationRequest(Long requestId, Instant updatedAt) {
        jdbcTemplate.update("""
                insert into message_request (
                    id, tenant_id, source_app_id, request_source, message_type, biz_type, biz_id,
                    idempotency_key, status, retention_class, variable_snapshot,
                    recipient_snapshot, created_by_type, execution_reference, created_at, updated_at, version_no
                ) values (?, 1, 1, 'SYSTEM', 'OPERATIONS', 'retention-test', ?,
                    ?, 'COMPLETED', 'OPERATIONAL', '{}'::jsonb,
                    '{"recipients":[],"strategies":[]}'::jsonb, 'SYSTEM', ?, ?, ?, 0)
                """,
                requestId,
                requestId.toString(),
                "retention-notification-" + requestId,
                "retention-fixture:request:" + requestId,
                Timestamp.from(updatedAt),
                Timestamp.from(updatedAt)
        );
    }

    private void insertPendingDelivery(Long deliveryId, Long requestId, Instant updatedAt) {
        jdbcTemplate.update("""
                insert into message_template (
                    id, tenant_id, app_id, template_code, template_name, channels, message_type,
                    version, status, body_template, created_by, updated_by, published_by, published_at, created_at, updated_at
                ) values (995054, 1, 1, 'retention-test', 'Retention test', '["SMS"]'::jsonb,
                    'OPERATIONS', 1, 'PUBLISHED', '[TEST]', 1, 1, 1, ?, ?, ?)
                on conflict (id) do nothing
                """, Timestamp.from(updatedAt), Timestamp.from(updatedAt), Timestamp.from(updatedAt));
        int inserted = jdbcTemplate.update("""
                insert into message_delivery (
                    id, tenant_id, request_id, channel, template_id, template_code,
                    template_version, recipient_type, recipient_id, body_snapshot,
                    channel_payload_snapshot, status, priority, attempts, max_attempts,
                    created_at, updated_at, version_no
                )
                select ?, 1, ?, 'SMS', template.id, template.template_code,
                    template.version, 'PHONE_NUMBER', 'retention-test', '[TEST]',
                    '{}'::jsonb, 'PENDING', 0, 0, 3, ?, ?, 0
                from message_template template
                where template.id = 995054
                order by template.id
                limit 1
                """,
                deliveryId,
                requestId,
                Timestamp.from(updatedAt),
                Timestamp.from(updatedAt)
        );
        assertThat(inserted).isOne();
    }

    private void insertRetentionHold(Instant now) {
        jdbcTemplate.update("""
                insert into data_retention_hold (
                    id, app_id, tenant_id, target_code, resource_id, reason,
                    status, created_by, created_at, version_no
                ) values (?, 1, 1, 'async-job', ?, 'integration test hold',
                    'ACTIVE', 1, ?, 0)
                """,
                RETENTION_HOLD,
                HELD_ASYNC_JOB,
                Timestamp.from(now)
        );
    }

    private void insertAiInvocation(Instant now) {
        jdbcTemplate.update("""
                insert into ai_invocation (
                    id, source_app_id, tenant_id, async_job_id, invocation_type, status,
                    attempt_count, use_case_code, template_version, provider_code, model_name,
                    idempotency_key, request_digest, request_redacted_at,
                    result_summary_payload, retention_expires_at, created_at, completed_at, updated_at, version_no
                ) values (?, 1, 1, ?, 'STRUCTURED_USE_CASE', 'SUCCEEDED',
                    1, 'retention-integration', 1, 'test', 'test-model',
                    ?, ?, ?, '{}'::jsonb, ?, ?, ?, ?, 0)
                """,
                AI_INVOCATION,
                REFERENCED_ASYNC_JOB,
                "retention-integration-" + AI_INVOCATION,
                "0".repeat(64),
                Timestamp.from(now),
                Timestamp.from(now.plus(7, ChronoUnit.DAYS)),
                Timestamp.from(now),
                Timestamp.from(now),
                Timestamp.from(now)
        );
    }

    private void insertRetainedAiInvocation(Long invocationId, Instant retentionExpiresAt) {
        jdbcTemplate.update("""
                insert into ai_invocation (
                    id, source_app_id, tenant_id, invocation_type, status, attempt_count,
                    use_case_code, template_version, provider_code, model_name, idempotency_key,
                    request_digest, request_redacted_at,
                    response_payload, response_digest, result_summary_payload,
                    retention_expires_at, created_at, completed_at, updated_at, version_no
                ) values (?, 1, 1, 'STRUCTURED_USE_CASE', 'SUCCEEDED', 1,
                    'retention-integration', 1, 'test', 'test-model', ?,
                    ?, ?, ?, ?, '{"outputFieldCount":1}'::jsonb,
                    ?, ?, ?, ?, 0)
                """,
                invocationId,
                "retention-integration-result-" + invocationId,
                "b".repeat(64),
                Timestamp.from(retentionExpiresAt.minus(1, ChronoUnit.HOURS)),
                AI_RESPONSE_PAYLOAD,
                AI_RESPONSE_DIGEST,
                Timestamp.from(retentionExpiresAt),
                Timestamp.from(retentionExpiresAt.minus(2, ChronoUnit.DAYS)),
                Timestamp.from(retentionExpiresAt.minus(1, ChronoUnit.DAYS)),
                Timestamp.from(retentionExpiresAt.minus(1, ChronoUnit.DAYS))
        );
    }

    private int existingOutboxCount(Long outboxId) {
        return jdbcTemplate.queryForObject(
                "select count(*) from messaging_outbox_message where outbox_id = ?",
                Integer.class,
                outboxId
        );
    }

    private int existingAsyncJobCount(Long jobId) {
        return jdbcTemplate.queryForObject(
                "select count(*) from async_job where job_id = ?",
                Integer.class,
                jobId
        );
    }
}
