package io.saasforge.app.credentials.maintenance;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.notification.application.NotificationSecretCodec;
import io.saasforge.retention.adapter.asynctask.DataRetentionScheduledTaskHandler;
import io.saasforge.retention.application.CreateRetentionHoldCommand;
import io.saasforge.retention.application.DataRetentionException;
import io.saasforge.retention.application.RetentionHoldPageQuery;
import io.saasforge.retention.application.RetentionHoldService;
import io.saasforge.retention.application.RetentionHoldStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;
import io.saasforge.scheduledtask.core.service.ScheduledTaskRequester;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.core.service.TriggerScheduledTaskCommand;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.saasforge.verification.application.GrantAuthenticationService;
import io.saasforge.verification.application.VerificationProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestContextManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Full schema, native schedule trigger, real worker and owner transactions; no mocked application services. */
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"saasforge.scheduled-task.bootstrap-enabled=true", "saasforge.redis.enabled=false"})
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CredentialMaintenancePersistenceIntegrationTest {
    private static final long OPERATOR_ID = 99183001L;
    private static final long RELEASER_ID = 99183002L;
    private static final String TEST_SECRET = "credential-maintenance-integration-" + UUID.randomUUID();
    private static final List<Scope> SCOPES = List.of(
            new Scope(99181001L, 99182001L, 991900L), new Scope(99181002L, 99182001L, 991901L),
            new Scope(99181001L, 99182002L, 991902L), new Scope(99181002L, 99182002L, 991903L));

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private Clock clock;
    @Autowired private ScheduledTaskScheduleRepository schedules;
    @Autowired private ScheduledTaskDefinitionRepository definitions;
    @Autowired private ScheduledTaskTriggerOrchestrator triggers;
    @Autowired private ScheduledTaskTriggerRecordRepository triggerRecords;
    @Autowired private AsyncJobWorker worker;
    @Autowired private AsyncJobRepository jobs;
    @Autowired private VerificationProperties verification;
    @Autowired private GrantAuthenticationService grantAuthentication;
    @Autowired private NotificationSecretCodec secretCodec;
    @Autowired private RetentionHoldService holds;
    @Autowired private AppContextResolver apps;
    @Autowired private IamTenantService tenants;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("saasforge.auth.token-secret", () -> TEST_SECRET);
        registry.add("saasforge.verification.grant.secret", () -> TEST_SECRET);
        registry.add("saasforge.verification.code-secret", () -> TEST_SECRET);
    }

    @AfterAll
    static void closeApplicationBeforeDatabase(@Autowired ConfigurableApplicationContext context) {
        new TestContextManager(CredentialMaintenancePersistenceIntegrationTest.class).getTestContext()
                .markApplicationContextDirty(DirtiesContext.HierarchyMode.EXHAUSTIVE);
        assertThat(context.isActive()).isFalse();
    }

    @Test
    void nativeNightlyWorkerErasesExpiredSecretsAcrossScopesWithoutExtendingCredentialsForHolds() throws Exception {
        // SQL fixtures are checked against the complete current schema before exercising the worker.
        for (Scope scope : SCOPES) {
            PlatformSchemaFixture.seedScope(jdbc.getDataSource(), scope.appId(), scope.tenantId());
        }
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute(OPERATOR_FIXTURE_SQL);
            for (Scope scope : SCOPES) {
                jdbc.execute(SCOPE_FIXTURE_SQL.formatted(scope.appId(), scope.tenantId(), scope.idPrefix()));
            }
        });
        assertThat(jdbc.queryForObject("select count(*) from data_retention_hold where created_by=? and status='ACTIVE'",
                Integer.class, OPERATOR_ID)).isEqualTo(8);
        assertThat(jdbc.queryForObject("select count(*) from sys_user where id=? and status='ACTIVE'",
                Integer.class, OPERATOR_ID)).isOne();

        Map<String, String> unchangedRows = new LinkedHashMap<>();
        Map<Long, String> originalHolds = new LinkedHashMap<>();
        for (Scope scope : SCOPES) {
            prepareNativeSecrets(scope);
            assertThat(grantAuthentication.supports(grantToken(scope.id(1)))).isFalse();
            assertLiveGrantScope(scope);
            String expiredVariables = jdbc.queryForObject("select variable_snapshot::text from message_request where id=?",
                    String.class, scope.id(31));
            assertThatThrownBy(() -> secretCodec.open(scope.tenantId(), scope.appId(), scope.id(31),
                    expiredVariables, clock.instant())).isInstanceOf(IllegalArgumentException.class);
            capture(unchangedRows, "verification_grant", scope.id(2));
            capture(unchangedRows, "verification_challenge", scope.id(12));
            for (String table : List.of("message_request", "message_delivery", "inbox_message")) {
                int offset = table.equals("message_request") ? 32 : table.equals("message_delivery") ? 42 : 52;
                capture(unchangedRows, table, scope.id(offset));
                capture(unchangedRows, table, scope.id(offset + 1));
            }
            originalHolds.put(scope.id(61), row("data_retention_hold", scope.id(61)));
            originalHolds.put(scope.id(62), row("data_retention_hold", scope.id(62)));
        }

        ScheduledTaskSchedule plan = requireNightlyPlan(CredentialMaintenanceScheduledTaskHandler.TASK_CODE);
        requireNightlyPlan(DataRetentionScheduledTaskHandler.TASK_CODE);
        var now = clock.instant();
        var triggered = triggers.trigger(new TriggerScheduledTaskCommand(plan.tenantId(), null, plan.id(),
                plan.schedulerType(), ScheduledTaskTriggerType.MANUAL, now, null,
                "credential-integration-node", "manual:credential-integration", ScheduledTaskRequester.system(),
                ExecutionScope.PLATFORM));
        long jobId = triggered.asyncJobId().orElseThrow();
        assertThat(jobs.findPlatformById(jobId)).hasValueSatisfying(job -> {
            assertThat(job.jobType()).isEqualTo(CredentialMaintenanceAsyncJobHandler.JOB_TYPE);
            assertThat(job.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
            assertThat(job.sourceAppId()).isNull();
            assertThat(job.requestedBy().actorId()).isNull();
        });
        assertThat(worker.runById(jobId)).isTrue();
        assertThat(jobs.findPlatformById(jobId)).hasValueSatisfying(job -> {
            assertThat(job.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
            assertThat(job.resultPayload()).containsEntry("verificationCandidateCount", 8)
                    .containsEntry("notificationCandidateCount", 4);
        });
        assertThat(triggerRecords.findById(1L, triggered.triggerRecordId())).hasValueSatisfying(record -> {
            assertThat(record.status()).isEqualTo(ScheduledTaskTriggerStatus.SUCCEEDED);
            assertThat(record.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
            assertThat(record.sourceAppId()).isNull();
        });

        for (Scope scope : SCOPES) {
            assertThat(jdbc.queryForObject("select status='EXPIRED' and grant_code_hash is null from verification_grant where id=? and tenant_id=? and source_app_id=?",
                    Boolean.class, scope.id(1), scope.tenantId(), scope.appId())).isTrue();
            assertThat(jdbc.queryForObject("select status='EXPIRED' and code_hash is null and recipient_address is null from verification_challenge where id=? and tenant_id=? and source_app_id=?",
                    Boolean.class, scope.id(11), scope.tenantId(), scope.appId())).isTrue();
            assertThat(jdbc.queryForObject("select jsonb_exists(variable_snapshot, 'notificationSecretErased') from message_request where id=? and tenant_id=? and source_app_id=?",
                    Boolean.class, scope.id(31), scope.tenantId(), scope.appId())).isTrue();
            assertThat(jdbc.queryForObject("select status='FAILED' and jsonb_exists(channel_payload_snapshot, 'notificationSecretErased') from message_delivery where id=? and tenant_id=?",
                    Boolean.class, scope.id(41), scope.tenantId())).isTrue();
            assertThat(jdbc.queryForObject("select title='[REDACTED]' and content='[REDACTED]' and action_payload='{}'::jsonb from inbox_message where id=? and tenant_id=?",
                    Boolean.class, scope.id(51), scope.tenantId())).isTrue();
            assertLiveGrantScope(scope);
            String validVariables = jdbc.queryForObject("select variable_snapshot::text from message_request where id=?",
                    String.class, scope.id(32));
            assertThat(secretCodec.open(scope.tenantId(), scope.appId(), scope.id(32), validVariables, clock.instant()))
                    .isEqualTo("{\"code\":\"654321\"}");
        }
        unchangedRows.forEach((key, value) -> {
            String[] parts = key.split(":");
            assertThat(row(parts[0], Long.parseLong(parts[1]))).as("unchanged %s", key).isEqualTo(value);
        });
        originalHolds.forEach((id, value) -> assertThat(row("data_retention_hold", id)).isEqualTo(value));

        // Retirement does not manufacture release facts or strand historical holds outside management.
        for (Scope scope : SCOPES) {
            SecurityContext operator = registeredOperator(scope.appId());
            var original = holds.page(operator, new RetentionHoldPageQuery(scope.appId(), scope.tenantId(),
                    "verification", RetentionHoldStatus.ACTIVE, 1, 10)).items().getFirst();
            assertThat(original.id()).isEqualTo(scope.id(61));
            assertThat(original.createdBy()).isEqualTo(OPERATOR_ID);
            assertThatThrownBy(() -> holds.create(operator, new CreateRetentionHoldCommand(scope.appId(),
                    scope.tenantId(), "verification", scope.id(11), "Retired targets cannot receive new holds", null)))
                    .isInstanceOf(DataRetentionException.class);
            var released = holds.release(operator, original.id());
            assertThat(released.status()).isEqualTo(RetentionHoldStatus.RELEASED);
            assertThat(released.createdBy()).isEqualTo(original.createdBy());
            assertThat(released.createdAt()).isEqualTo(original.createdAt());
            assertThat(released.releasedBy()).isEqualTo(RELEASER_ID);
            assertThat(released.releasedAt()).isNotNull();
            assertThat(row("data_retention_hold", scope.id(62))).isEqualTo(originalHolds.get(scope.id(62)));
        }
    }

    private ScheduledTaskSchedule requireNightlyPlan(String code) {
        var plan = schedules.findByCode(1L, code).orElseThrow();
        assertThat(definitions.findGlobalById(plan.definitionId())).isPresent();
        assertThat(plan.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
        assertThat(plan.sourceAppId()).isNull();
        assertThat(plan.cronExpression()).isEqualTo("0 40 3 * * *");
        assertThat(plan.timezone()).isEqualTo("Asia/Shanghai");
        assertThat(plan.misfirePolicy()).isEqualTo(ScheduledTaskMisfirePolicy.SKIP);
        assertThat(plan.executionMode()).isEqualTo(ScheduledTaskExecutionMode.ASYNC_JOB);
        assertThat(plan.status()).isEqualTo(ScheduledTaskScheduleStatus.ENABLED);
        return plan;
    }

    private void prepareNativeSecrets(Scope scope) {
        for (int offset : new int[]{1, 2}) {
            jdbc.update("update verification_grant set grant_code_hash=? where id=?",
                    verification.hashGrantCode(grantToken(scope.id(offset))), scope.id(offset));
        }
        for (int offset : new int[]{31, 32}) {
            long requestId = scope.id(offset);
            Instant deadline = jdbc.queryForObject("select (variable_snapshot->'notificationSecret'->>'expiresAt')::timestamptz from message_request where id=?",
                    java.sql.Timestamp.class, requestId).toInstant();
            jdbc.update("update message_request set variable_snapshot=?::jsonb where id=?",
                    secretCodec.seal(scope.tenantId(), scope.appId(), requestId, deadline, "{\"code\":\"654321\"}"), requestId);
            jdbc.update("update message_delivery set channel_payload_snapshot=?::jsonb where id=?",
                    secretCodec.seal(scope.tenantId(), scope.appId(), scope.id(offset + 10), deadline,
                            "{\"body\":\"654321\"}"), scope.id(offset + 10));
        }
    }

    private void assertLiveGrantScope(Scope scope) {
        var context = grantAuthentication.authenticate(grantToken(scope.id(2)));
        assertThat(context.appId()).isEqualTo(scope.appId());
        assertThat(context.tenantId()).isEqualTo(scope.tenantId());
    }

    private SecurityContext registeredOperator(long appId) {
        var user = jdbc.queryForMap("select id,display_name,user_type from sys_user where id=? and status='ACTIVE'", RELEASER_ID);
        var actor = new SecurityActor(PrincipalType.SYS_USER, ((Number) user.get("id")).longValue(),
                (String) user.get("display_name"), (String) user.get("user_type"));
        return new SecurityContext(tenants.requireActiveTenantContext(1L), apps.requireAppContext(appId), actor,
                Set.of(), Set.of("maintenance:data-retention:read", "maintenance:data-retention:hold"),
                List.of(), "credential-maintenance-hold-integration");
    }

    private void capture(Map<String, String> rows, String table, long id) {
        rows.put(table + ":" + id, row(table, id));
    }

    private String row(String table, long id) {
        return jdbc.queryForObject("select to_jsonb(record)::text from " + table + " record where id=?", String.class, id);
    }

    private static String grantToken(long id) {
        return "credential-maintenance-synthetic-token-" + id;
    }

    private record Scope(long appId, long tenantId, long idPrefix) {
        long id(int suffix) { return idPrefix * 100 + suffix; }
    }

    private static final String OPERATOR_FIXTURE_SQL = """
            insert into sys_user(id,user_type,username,display_name,status,created_at,updated_at,created_by_type,created_execution_reference,updated_by_type,updated_execution_reference)
            values(99183001,'INTERNAL','credential-maintenance-operator','Credential maintenance operator','ACTIVE',now(),now(),'SYSTEM','fixture:credential-maintenance-operator','SYSTEM','fixture:credential-maintenance-operator');
            insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
            values(99183100,99183001,1,'ACTIVE',now(),now()),(99183101,99183001,99182001,'ACTIVE',now(),now()),(99183102,99183001,99182002,'ACTIVE',now(),now());
            insert into sys_user(id,user_type,username,display_name,status,created_at,updated_at,created_by_type,created_execution_reference,updated_by_type,updated_execution_reference)
            values(99183002,'INTERNAL','credential-maintenance-release-operator','Credential hold release operator','ACTIVE',now(),now(),'SYSTEM','fixture:credential-hold-releaser','SYSTEM','fixture:credential-hold-releaser');
            insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
            values(99183103,99183002,1,'ACTIVE',now(),now());
            """;

    private static final String SCOPE_FIXTURE_SQL = """
            insert into sys_tenant_app(id,app_id,tenant_id,status,enabled_at,created_at,updated_at)
            values(%3$d70,%1$d,%2$d,'ACTIVE',now(),now(),now());
            insert into verification_grant(id,tenant_id,source_app_id,purpose,grant_code_hash,status,expires_at,issued_by_type,issued_by_id,created_at,updated_at,grant_type)
            values(%3$d01,%2$d,%1$d,'TEST_CREDENTIAL','fixture-due-grant-%3$d','ACTIVE',now()-interval '1 hour','SYS_USER','99183001',now(),now(),'DIRECT'),
            (%3$d02,%2$d,%1$d,'TEST_CREDENTIAL','fixture-live-grant-%3$d','ACTIVE',now()+interval '1 day','SYS_USER','99183001',now(),now(),'DIRECT');
            insert into verification_challenge(id,tenant_id,source_app_id,grant_id,channel,purpose,subject_type,subject_id,biz_type,biz_id,recipient_address,recipient_normalized,recipient_mask,code_hash,status,expires_at,created_at,updated_at)
            values(%3$d11,%2$d,%1$d,%3$d01,'EMAIL','TEST_CREDENTIAL','SYS_USER','99183001','credential-fixture','%3$d11','test@example.invalid','test@example.invalid','t***@example.invalid','fixture-due-code-0','PENDING',now()-interval '1 hour',now(),now()),
            (%3$d12,%2$d,%1$d,%3$d02,'EMAIL','TEST_CREDENTIAL','SYS_USER','99183001','credential-fixture','%3$d12','test@example.invalid','test@example.invalid','t***@example.invalid','fixture-live-code-0','PENDING',now()+interval '1 day',now(),now());
            insert into message_template(id,tenant_id,app_id,template_code,template_name,channels,message_type,version,status,body_template,created_by,updated_by,created_at,updated_at)
            values(%3$d21,%2$d,%1$d,'credential-maintenance-template-%3$d','Credential fixture','["INBOX"]','VERIFICATION',1,'DRAFT','Protected code content',99183001,99183001,now(),now());
            insert into message_request(id,tenant_id,source_app_id,request_source,message_type,biz_type,biz_id,idempotency_key,status,variable_snapshot,recipient_snapshot,created_by_type,created_by_id,created_at,updated_at,retention_class)
            values(%3$d31,%2$d,%1$d,'MANUAL','VERIFICATION','credential-fixture','%3$d31','credential-fixture:%3$d31','DISPATCHING',jsonb_build_object('notificationSecret',jsonb_build_object('expiresAt',(now()-interval '1 hour')::text,'ciphertext','fixture-due','nonce','fixture','keyVersion','fixture')),'{"recipients":[],"strategies":[]}','SYS_USER',99183001,now(),now(),'SECURITY'),
            (%3$d32,%2$d,%1$d,'MANUAL','VERIFICATION','credential-fixture','%3$d32','credential-fixture:%3$d32','DISPATCHING',jsonb_build_object('notificationSecret',jsonb_build_object('expiresAt',(now()+interval '1 day')::text,'ciphertext','fixture-live','nonce','fixture','keyVersion','fixture')),'{"recipients":[],"strategies":[]}','SYS_USER',99183001,now(),now(),'SECURITY'),
            (%3$d33,%2$d,%1$d,'MANUAL','OPERATIONS','credential-fixture','%3$d33','credential-fixture:%3$d33','COMPLETED','{"businessText":"ordinary retained body"}','{"recipients":[],"strategies":[]}','SYS_USER',99183001,now()-interval '400 days',now()-interval '400 days','OPERATIONAL');
            insert into message_delivery(id,tenant_id,request_id,channel,template_id,template_code,template_version,recipient_type,recipient_id,subject_snapshot,body_snapshot,status,channel_payload_snapshot,created_at,updated_at)
            values(%3$d41,%2$d,%3$d31,'INBOX',%3$d21,'credential-maintenance-template-%3$d',1,'SYS_USER','99183001','Protected subject','[REDACTED]','RETRYING','{}',now(),now()),
            (%3$d42,%2$d,%3$d32,'INBOX',%3$d21,'credential-maintenance-template-%3$d',1,'SYS_USER','99183001','Protected subject','[REDACTED]','RETRYING','{}',now(),now()),
            (%3$d43,%2$d,%3$d33,'INBOX',%3$d21,'credential-maintenance-template-%3$d',1,'SYS_USER','99183001','Ordinary subject','ordinary retained body','SENT','{"ordinary":true}',now()-interval '400 days',now()-interval '400 days');
            insert into inbox_message(id,tenant_id,delivery_id,recipient_type,recipient_id,title,content,biz_type,biz_id,status,action_payload,created_at,updated_at)
            values(%3$d51,%2$d,%3$d41,'SYS_USER','99183001','Protected title','[REDACTED]','credential-fixture','%3$d31','UNREAD','{"protectedSecretCopy":true}',now(),now()),
            (%3$d52,%2$d,%3$d42,'SYS_USER','99183001','Protected title','[REDACTED]','credential-fixture','%3$d32','UNREAD','{"protectedSecretCopy":true}',now(),now()),
            (%3$d53,%2$d,%3$d43,'SYS_USER','99183001','Ordinary title','ordinary retained body','credential-fixture','%3$d33','UNREAD','{"ordinary":true}',now()-interval '400 days',now()-interval '400 days');
            insert into data_retention_hold(id,app_id,tenant_id,target_code,resource_id,reason,status,hold_until,created_by,created_at)
            values(%3$d61,%1$d,%2$d,'verification',%3$d11,'Historical verification hold','ACTIVE',now()+interval '1 year',99183001,now()-interval '1 day'),
            (%3$d62,%1$d,%2$d,'notification',%3$d31,'Notification history hold','ACTIVE',now()+interval '1 year',99183001,now()-interval '1 day');
            """;

}
