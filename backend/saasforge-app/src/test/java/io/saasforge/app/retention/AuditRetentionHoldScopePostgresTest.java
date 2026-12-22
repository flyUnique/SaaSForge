package io.saasforge.app.retention;

import io.saasforge.retention.application.CreateRetentionHoldCommand;
import io.saasforge.retention.application.RetentionHold;
import io.saasforge.retention.application.RetentionHoldService;
import io.saasforge.retention.application.RetentionCleanupCoordinator;
import io.saasforge.retention.core.RetentionRunRequest;
import io.saasforge.retention.core.RetentionRunSummary;
import io.saasforge.security.AppContext;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "saasforge.external-automation.enabled=true",
        "spring.autoconfigure.exclude=io.saasforge.externalautomation.autoconfigure.ExternalAutomationRuntimeAutoConfiguration"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class AuditRetentionHoldScopePostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    // This persistence fixture excludes Runtime; supply its unused authorization boundary explicitly.
    @org.springframework.test.context.bean.override.mockito.MockitoBean io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker ownership;
    @Autowired JdbcTemplate jdbc;
    @Autowired RetentionHoldService holds;
    @Autowired RetentionCleanupCoordinator coordinator;
    @Autowired java.time.Clock clock;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired io.saasforge.externalautomation.port.ExternalSiteAccountRepository accounts;
    @Autowired io.saasforge.externalautomation.port.ExternalAuthChallengeRepository challenges;

    @org.junit.jupiter.api.Test
    void externalChallengeHoldsFollowSourceAppAndTenantThroughActualCleanupCoordinator() throws Exception {
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 1L, 3L);
        jdbc.execute("truncate external_auth_challenge, external_site_account");
        seedChallenge(1L, 1L, 301L, 401L, 501L);
        seedChallenge(2L, 1L, 302L, 402L, 502L);
        seedChallenge(1L, 3L, 303L, 403L, 503L);
        String target = "external-auth-challenge";
        holds.create(actor(2), new CreateRetentionHoldCommand(2L, 1L, target, 501L, "other App", null));
        holds.create(actor(1), new CreateRetentionHoldCommand(1L, 3L, target, 501L, "other tenant", null));
        var own = holds.create(actor(1), new CreateRetentionHoldCommand(1L, 1L, target, 501L, "own scope", null));
        var other = holds.create(actor(2), new CreateRetentionHoldCommand(2L, 1L, target, 502L, "other own scope", null));
        var first = coordinator.run(new RetentionRunRequest(false, Set.of(target)), ExecutionScope.APP, 1L, RetentionJobFixture.running(jdbc,clock,ExecutionScope.APP,1L));
        assertThat(first.failedTargetCount()).isZero();
        assertThat(first.heldCount()).isEqualTo(1);
        assertThat(first.deletedCount()).isEqualTo(1);
        assertThat(challenges.findById(1L, 3L, 503L)).isEmpty();
        holds.release(actor(1), own.id());
        var released = coordinator.run(new RetentionRunRequest(false, Set.of(target)), ExecutionScope.APP, 1L, RetentionJobFixture.running(jdbc,clock,ExecutionScope.APP,1L));
        assertThat(released.failedTargetCount()).isZero();
        assertThat(released.heldCount()).isZero();
        assertThat(released.deletedCount()).isEqualTo(1);
        assertThat(challenges.findById(2L, 1L, 502L)).isPresent();
        var otherRun = coordinator.run(new RetentionRunRequest(false, Set.of(target)), ExecutionScope.APP, 2L, RetentionJobFixture.running(jdbc,clock,ExecutionScope.APP,2L));
        assertThat(otherRun.heldCount()).isEqualTo(1);
        assertThat(otherRun.deletedCount()).isZero();
        holds.release(actor(2), other.id());
        assertThat(coordinator.run(new RetentionRunRequest(false, Set.of(target)), ExecutionScope.APP, 2L, RetentionJobFixture.running(jdbc,clock,ExecutionScope.APP,2L)).deletedCount()).isEqualTo(1);
    }

    private void seedChallenge(Long app, Long tenant, Long accountId, Long jobId, Long challengeId) {
        var now = java.time.Instant.parse("2020-01-01T00:00:00Z");
        var owner = new io.saasforge.externalautomation.core.ExternalAccountOwner("SYS_USER", 31L);
        accounts.save(io.saasforge.externalautomation.core.ExternalSiteAccount.create(app, tenant, accountId, owner, "test-site", "same-name", "***", "a".repeat(64), io.saasforge.externalautomation.core.ExternalAuthMode.PASSWORD, "{}", actor(app).actor(), null, now).associate(new io.saasforge.externalautomation.core.ExternalCredentialAssociation(41L, 301L, 1, null), actor(app).actor(), null, now));
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,execution_scope,job_type,biz_type,biz_id,trigger_mode,status,payload,
                    max_attempts,next_run_at,created_at,updated_at,requested_by_type,requested_by_id)
                values(?,?,?,'APP','external-account-verify','external-site-account',?,'MANUAL','RUNNING',?::jsonb,
                    1,now(),now(),now(),'SYS_USER',31)
                """,jobId,tenant,app,accountId.toString(),
                "{\"externalSiteAccountId\":\""+accountId+"\",\"credentialVersion\":1,\"acceptanceVersion\":2}");
        var challenge = io.saasforge.externalautomation.core.ExternalAuthChallenge.create(app, tenant, challengeId, owner, accountId, jobId, new io.saasforge.externalautomation.core.CredentialIdentity(41L, 1, 1), io.saasforge.externalautomation.core.ExternalAuthChallengeType.SMS, "synthetic-checkpoint", "test-key", now.plusSeconds(1), now);
        challenges.save(challenge);
        challenges.save(challenge.expire(now.plusSeconds(2)));
    }

    @BeforeEach void reset() throws Exception {
        jdbc.execute("truncate audit_log,data_retention_hold");
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(),2,1);
    }

    @ParameterizedTest
    @CsvSource({"APP,false,SECURITY", "APP,true,SECURITY", "PLATFORM,false,SECURITY", "PLATFORM,true,SECURITY",
            "APP,false,OPERATIONAL", "APP,true,OPERATIONAL", "PLATFORM,false,OPERATIONAL", "PLATFORM,true,OPERATIONAL",
            "APP,false,REGULATED", "APP,true,REGULATED", "PLATFORM,false,REGULATED", "PLATFORM,true,REGULATED"})
    void resourceHoldProtectsEveryClassAndStageWithinItsScope(
            ExecutionScope scope, boolean resourceHold, io.saasforge.audit.event.AuditRetentionClass heldClass) {
        var classes = io.saasforge.audit.event.AuditRetentionClass.values();
        seed(100,scope,heldClass.name());
        seed(101,scope,heldClass.name());
        seed(102,scope,classes[(heldClass.ordinal()+1)%classes.length].name());
        seed(103,scope,classes[(heldClass.ordinal()+2)%classes.length].name());
        seed(104,ExecutionScope.APP,heldClass.name());
        hold(2,target(ExecutionScope.APP),null);
        RetentionHold hold = hold(scope==ExecutionScope.PLATFORM ? 2 : 1,target(scope),resourceHold ? 100L : null);
        assertDatabaseHeld(100);
        RetentionRunSummary held = run(scope,target(scope));
        assertThat(held.failedTargetCount()).isZero();
        assertThat(held.heldCount()).isEqualTo(resourceHold ? 1 : 4);
        assertThat(held.deletedCount()).isEqualTo(resourceHold ? 3 : 0);
        assertThat(jdbc.queryForObject("select payload_redacted_at is null from audit_log where id=104",Boolean.class)).isTrue();
        holds.release(actor(scope==ExecutionScope.PLATFORM ? 2 : 1),hold.id());
        var released = run(scope,target(scope));
        assertThat(released.failedTargetCount()).isZero();
        assertThat(released.deletedCount()).isEqualTo(resourceHold ? 1 : 4);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where id=104",Integer.class)).isOne();
    }

    private void assertDatabaseHeld(long id) {
        assertThatThrownBy(() -> jdbc.update("delete from audit_log where id=?",id)).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("update audit_log set payload='{}',failure_reason=null,client_ip=null,user_agent=null,payload_redacted_at=now() where id=?",id))
                .isInstanceOf(DataAccessException.class);
    }

    private RetentionRunSummary run(ExecutionScope scope, String... targets) {
        Long app = scope==ExecutionScope.APP ? 1L : null;
        return coordinator.run(new RetentionRunRequest(false,Set.of(targets)),scope,app,
                RetentionJobFixture.running(jdbc,clock,scope,app));
    }

    private RetentionHold hold(long app,String target,Long id) {
        return holds.create(actor(app),new CreateRetentionHoldCommand(app,1L,target,id,"retain original evidence",null));
    }

    private static String target(ExecutionScope scope) {
        return "audit-log"+(scope==ExecutionScope.PLATFORM ? "-platform" : "");
    }

    private static SecurityContext actor(long app) {
        return new SecurityContext(new TenantContext(1L,"platform","PLATFORM","Platform",1L),
                new AppContext(app,"app-"+app,"App",1L),new SecurityActor(PrincipalType.SYS_USER,31L,"Operator","INTERNAL"),
                Set.of(),Set.of("maintenance:data-retention:hold"),List.of(),"hold-scope-test");
    }

    private void seed(long id,ExecutionScope scope,String retentionClass) {
        jdbc.update("""
                insert into audit_log(id,source_app_id,tenant_id,event_id,event_type,schema_version,actor_type,actor_id,
                    action,resource_type,outcome,occurred_at,payload_sensitivity,payload_persistence_policy,payload,
                    created_at,retention_class,retention_until,execution_scope)
                values(?,?,1,?,'audit.recorded',1,'SYS_USER',31,'test.action','test.resource','SUCCESS',
                    '2020-01-01Z','INTERNAL','SUMMARY_ONLY','{"status":"OK"}','2020-01-01Z',?,'2022-01-01Z',?)
                """,id,scope==ExecutionScope.PLATFORM ? null : id==104 ? 2L : 1L,"hold-scope-"+id,retentionClass,scope.name());
    }
}
