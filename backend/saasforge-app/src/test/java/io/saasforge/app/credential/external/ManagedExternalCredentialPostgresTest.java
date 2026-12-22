package io.saasforge.app.credential.external;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.app.credential.oauth.ManagedOAuthExecution;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisAsyncJobDeletion;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisPlusAsyncJobRepository;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.credential.adapter.crypto.CredentialMaterialCodec;
import io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator;
import io.saasforge.credential.adapter.maintenance.JdbcCredentialEnvelopeStore;
import io.saasforge.credential.adapter.maintenance.TrackedCredentialCipher;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialActionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialBindingMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialRecordMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialSecretMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialUseLogMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialVersionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialBindingRepository;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialRepository;
import io.saasforge.credential.adapter.transaction.SpringCredentialUnitOfWork;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.core.service.RegisteredCredentialConsumers;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.externalautomation.adapter.asynctask.ExternalAccountVerifyJobResultProcessor;
import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalAutomationEntityConverter;
import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalSiteAccountMapper;
import io.saasforge.externalautomation.adapter.persistence.mybatis.MybatisPlusExternalSiteAccountRepository;
import io.saasforge.externalautomation.application.CreateExternalSiteAccountCommand;
import io.saasforge.externalautomation.application.ExternalAccountVerificationJobPayload;
import io.saasforge.externalautomation.application.ExternalAuthChallengeService;
import io.saasforge.externalautomation.application.ExternalCollectionJobPayload;
import io.saasforge.externalautomation.application.ExternalSiteAccountService;
import io.saasforge.externalautomation.application.ReplaceExternalCredentialsCommand;
import io.saasforge.externalautomation.core.CredentialIdentity;
import io.saasforge.externalautomation.core.CredentialIdentityClaim;
import io.saasforge.externalautomation.core.ExternalAccountOwner;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionOutcome;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionResult;
import io.saasforge.externalautomation.port.ExternalAutomationManualReviewQueue;
import io.saasforge.externalautomation.port.ExternalSiteCredentialPolicyPort;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ManagedExternalCredentialPostgresTest {
    @Test void nativeAccountBindingVerificationAndOneUseDispatchFollowLiveCredentialsAndJobAttemptsAcrossScopes() throws Exception {
        try (var fixture = new Fixture()) {
            var user = fixture.user(11L,21L);
            var scope = new CredentialScope(11L,21L);
            var first = fixture.management.create(user,new CreateCredentialCommand(scope,"shared-a","First",new CredentialMaterial.UsernamePassword("fixture-user","first-private-secret"),null));
            var second = fixture.management.create(user,new CreateCredentialCommand(scope,"shared-b","Second",new CredentialMaterial.UsernamePassword("fixture-user","second-private-secret"),null));
            var created = fixture.tx.required(()->fixture.service.create(new CreateExternalSiteAccountCommand(user,new ExternalAccountOwner("SYS_USER",31L),
                    "registered-site","Account","fixture-user",ExternalAuthMode.PASSWORD,first.id(),null,Map.of())));
            Long accountId = created.accountId();
            var identityA = fixture.bridge.current(fixture.account(accountId));
            assertThat(identityA).isEqualTo(new CredentialIdentity(first.id(),1,1));
            fixture.verify(fixture.verificationJob(accountId,identityA),identityA);
            assertThat(fixture.account(accountId).credentialAssociation().isVerifiedFor(identityA)).isTrue();
            var oldCallback = fixture.verificationJob(accountId,identityA);
            var collection = fixture.collectionJob(accountId,identityA);
            try (var lease = fixture.bridge.openForJob(collection,fixture.account(accountId),identityA)) {
                assertThat(lease.credentialJson()).contains("first-private-secret");
                fixture.tx.required(()->fixture.service.replaceCredentials(new ReplaceExternalCredentialsCommand(user,accountId,fixture.account(accountId).versionNo(),second.id(),null)));
                assertThatThrownBy(lease::admit).hasMessageContaining("EXTERNAL_CREDENTIAL_IDENTITY_STALE");
            }
            var identityB = fixture.bridge.current(fixture.account(accountId));
            assertThat(identityB).isEqualTo(new CredentialIdentity(second.id(),1,2));
            var delayed = fixture.tx.required(()->fixture.processor.process(oldCallback,fixture.verified(accountId,identityA)));
            assertThat(delayed.errorMessage()).isEqualTo("EXTERNAL_CREDENTIAL_VERSION_SUPERSEDED");
            assertThat(fixture.account(accountId).credentialAssociation().verifiedIdentity()).isNull();
            fixture.verify(fixture.verificationJob(accountId,identityB),identityB);
            var prepared = fixture.collectionJob(accountId,identityB);
            try (var lease = fixture.bridge.openForJob(prepared,fixture.account(accountId),identityB)) {
                fixture.management.rotate(user,new RotateCredentialCommand(scope,second.id(),0,new CredentialMaterial.UsernamePassword("fixture-user","rotated-private-secret"),null));
                assertThatThrownBy(lease::admit).hasMessageContaining("EXTERNAL_CREDENTIAL_IDENTITY_STALE");
            }
            var current = fixture.bridge.current(fixture.account(accountId));
            assertThat(current).isEqualTo(new CredentialIdentity(second.id(),2,2));
            assertThat(fixture.account(accountId).credentialAssociation().isVerifiedFor(current)).isFalse();
            assertThatThrownBy(()->fixture.bridge.openForJob(fixture.collectionJob(accountId,current),fixture.account(accountId),current))
                    .hasMessageContaining("EXTERNAL_ACCOUNT_NOT_VERIFIED");
            fixture.verify(fixture.verificationJob(accountId,current),current);
            var accepted = fixture.collectionJob(accountId,current);
            try (var lease = fixture.bridge.openForJob(accepted,fixture.account(accountId),current)) {
                assertThat(lease.credentialJson()).contains("rotated-private-secret");
                lease.admit();
                assertThatThrownBy(lease::admit).hasMessageContaining("CREDENTIAL_PERMIT_CONSUMED");
            }
            var retryJob = fixture.collectionJob(accountId,current);
            try (var lease = fixture.bridge.openForJob(retryJob,fixture.account(accountId),current)) {
                var live = fixture.jobs.findById(21L,11L,retryJob.jobId()).orElseThrow(); long version = live.versionNo(); live.markRunning(fixture.clock.instant());
                fixture.tx.required(()->fixture.jobs.updateIfVersionMatches(live,version));
                assertThatThrownBy(lease::admit).hasMessageContaining("EXTERNAL_JOB_EXECUTION_CHANGED");
            }
            var otherUser = fixture.user(12L,21L);
            var other = fixture.management.create(otherUser,new CreateCredentialCommand(new CredentialScope(12L,21L),"shared-b","Other App",new CredentialMaterial.UsernamePassword("fixture-user","other-private-secret"),null));
            var before = fixture.account(accountId);
            assertThatThrownBy(()->fixture.tx.required(()->fixture.service.replaceCredentials(new ReplaceExternalCredentialsCommand(user,accountId,before.versionNo(),other.id(),null))))
                    .hasMessageContaining("CREDENTIAL_NOT_FOUND");
            assertThat(fixture.account(accountId)).isEqualTo(before);
            var otherTenant = fixture.management.create(fixture.user(11L,22L),new CreateCredentialCommand(new CredentialScope(11L,22L),"shared-b","Other Tenant",new CredentialMaterial.UsernamePassword("fixture-user","other-tenant-secret"),null));
            assertThatThrownBy(()->fixture.tx.required(()->fixture.service.replaceCredentials(new ReplaceExternalCredentialsCommand(user,accountId,before.versionNo(),otherTenant.id(),null))))
                    .hasMessageContaining("CREDENTIAL_NOT_FOUND");
            assertThat(fixture.account(accountId)).isEqualTo(before);
            assertThat(fixture.accounts.findById(12L,21L,accountId)).isEmpty();
            assertThat(fixture.accounts.findById(11L,22L,accountId)).isEmpty();
            assertThat(fixture.jdbc.queryForObject("select count(*) from credential_use_log where admission_phase='DISPATCH_ADMITTED' and execution_reference=?",Integer.class,ExternalCredentialAuthority.reference(accepted))).isOne();
            assertThat(fixture.jdbc.queryForObject("select count(*) from credential_use_log where admission_phase='DISPATCH_ADMITTED' and execution_reference in (?,?)",Integer.class,ExternalCredentialAuthority.reference(collection),ExternalCredentialAuthority.reference(prepared))).isZero();
            var deniedJob = fixture.collectionJob(accountId,current);
            try (var lease = fixture.bridge.openForJob(deniedJob,fixture.account(accountId),current)) {
                var root = fixture.records.find(scope,second.id()).orElseThrow();
                fixture.management.changeStatus(user,scope,second.id(),root.versionNo(),io.saasforge.credential.core.model.CredentialStatus.DISABLED);
                assertThatThrownBy(lease::admit).hasMessageContaining("CREDENTIAL_INACTIVE");
            }
            assertThat(fixture.jdbc.queryForObject("select count(*) from credential_use_log where admission_phase='DENIED' and execution_reference=?",Integer.class,ExternalCredentialAuthority.reference(deniedJob))).isOne();
            assertThat(fixture.jdbc.queryForObject("select count(*) from credential_use_log where actor_type<>'SYSTEM' or actor_id is not null",Integer.class)).isZero();
        }
    }

    @Test void expiredInteractiveChallengeCommitsSecretErasureThroughTheActualTransactionProxy() throws Exception {
        try (var fixture = new Fixture()) {
            var user = fixture.user(11L,21L); var scope = new CredentialScope(11L,21L);
            var root = fixture.management.create(user,new CreateCredentialCommand(scope,"mfa","MFA",new CredentialMaterial.UsernamePassword("fixture-user","mfa-private-secret"),null));
            Long accountId = fixture.tx.required(()->fixture.service.create(new CreateExternalSiteAccountCommand(user,new ExternalAccountOwner("SYS_USER",31L),
                    "registered-site","MFA account","fixture-user",ExternalAuthMode.PASSWORD,root.id(),null,Map.of()))).accountId();
            var identity = fixture.bridge.current(fixture.account(accountId)); var job = fixture.verificationJob(accountId,identity);
            var control = mock(io.saasforge.asynctask.core.AsyncJobControlService.class);
            var cipher = new io.saasforge.externalautomation.adapter.crypto.KeyringExternalCredentialCipher("mfa-v1",
                    java.util.Base64.getEncoder().encodeToString("m".repeat(32).getBytes(java.nio.charset.StandardCharsets.UTF_8)),Map.of());
            var challenges = new ExternalAuthChallengeService(fixture.challenges,fixture.accounts,fixture.jobs,ExternalAccountOwnershipChecker.matchingActor(),cipher,
                    fixture.ids::incrementAndGet,control,fixture.clock,Duration.ofSeconds(5),3,fixture.bridge);
            var challenge = fixture.tx.required(()->challenges.createPendingChallenge(job,accountId,identity,
                    io.saasforge.externalautomation.core.ExternalAuthChallengeType.SMS,"private-checkpoint-marker"));
            var expiry = new ExternalAuthChallengeService(fixture.challenges,fixture.accounts,fixture.jobs,ExternalAccountOwnershipChecker.matchingActor(),cipher,
                    fixture.ids::incrementAndGet,control,Clock.offset(fixture.clock,Duration.ofMinutes(1)),Duration.ofSeconds(5),3,fixture.bridge);
            var proxy = new org.springframework.aop.framework.ProxyFactory(expiry);
            proxy.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(new DataSourceTransactionManager(fixture.source),
                    new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
            var transactional = (ExternalAuthChallengeService)proxy.getProxy();
            assertThatThrownBy(()->transactional.get(user,challenge.challengeId()))
                    .isInstanceOf(io.saasforge.externalautomation.application.ExternalAuthChallengeExpiredException.class);
            var stored = fixture.challenges.findById(11L,21L,challenge.challengeId()).orElseThrow();
            assertThat(stored.status()).isEqualTo(io.saasforge.externalautomation.core.ExternalAuthChallengeStatus.EXPIRED);
            assertThat(stored.checkpointCiphertext()).isNull(); assertThat(stored.responseCiphertext()).isNull();
        }
    }

    @Test void callbackAndRebindingSerializeWithoutDeadlockOrVerifyingTheReplacementIdentity() throws Exception {
        try (var fixture = new Fixture(); var workers = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var user = fixture.user(11L,21L); var scope = new CredentialScope(11L,21L);
            var low = fixture.management.create(user,new CreateCredentialCommand(scope,"lower","Lower",new CredentialMaterial.UsernamePassword("fixture-user","lower-secret"),null));
            var high = fixture.management.create(user,new CreateCredentialCommand(scope,"higher","Higher",new CredentialMaterial.UsernamePassword("fixture-user","higher-secret"),null));
            Long accountId = fixture.tx.required(()->fixture.service.create(new CreateExternalSiteAccountCommand(user,new ExternalAccountOwner("SYS_USER",31L),
                    "registered-site","Concurrent account","fixture-user",ExternalAuthMode.PASSWORD,high.id(),null,Map.of()))).accountId();
            var identity = fixture.bridge.current(fixture.account(accountId)); var job = fixture.verificationJob(accountId,identity);
            long expectedVersion = fixture.account(accountId).versionNo();
            var locked = new java.util.concurrent.CountDownLatch(1); var release = new java.util.concurrent.CountDownLatch(1);
            var callback = workers.submit(()->fixture.tx.required(()->{
                fixture.bridge.lockAccountAfterJob(job,accountId); locked.countDown();
                try { if (!release.await(10,java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("callback release timed out"); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                return fixture.processor.process(job,fixture.verified(accountId,identity));
            }));
            assertThat(locked.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var rebind = workers.submit(()->{
                try { fixture.tx.required(()->fixture.service.replaceCredentials(new ReplaceExternalCredentialsCommand(user,accountId,expectedVersion,low.id(),null))); return "BOUND"; }
                catch (io.saasforge.error.ApplicationException rejected) { return rejected.errorCode(); }
            });
            try {
                long deadline = System.nanoTime()+Duration.ofSeconds(5).toNanos(); boolean waiting = false;
                while (System.nanoTime()<deadline) {
                    waiting = fixture.jdbc.queryForObject("select count(*) from pg_stat_activity where wait_event_type='Lock' and query ilike '%credential%'",Integer.class)>0;
                    if (waiting) break; Thread.sleep(20);
                }
                assertThat(waiting).isTrue();
            } finally { release.countDown(); }
            assertThat(callback.get(10,java.util.concurrent.TimeUnit.SECONDS).succeeded()).isTrue();
            assertThat(rebind.get(10,java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("EXTERNAL_ACCOUNT_CAS_CONFLICT");
            fixture.tx.required(()->fixture.service.replaceCredentials(new ReplaceExternalCredentialsCommand(user,accountId,fixture.account(accountId).versionNo(),low.id(),null)));
            assertThat(fixture.bridge.current(fixture.account(accountId))).isEqualTo(new CredentialIdentity(low.id(),1,2));
            assertThat(fixture.account(accountId).credentialAssociation().verifiedIdentity()).isNull();
        }
    }

    private static final class Fixture implements AutoCloseable {
        final PostgreSQLContainer database = new PostgreSQLContainer("postgres:18-alpine");
        final Clock clock = Clock.systemUTC(); final AtomicLong ids = new AtomicLong(100000);
        final DriverManagerDataSource source; final JdbcTemplate jdbc; final SpringCredentialUnitOfWork tx;
        final MybatisCredentialRepository records; final MybatisCredentialBindingRepository bindings;
        final MybatisPlusExternalSiteAccountRepository accounts; final MybatisPlusAsyncJobRepository jobs;
        final io.saasforge.externalautomation.adapter.persistence.mybatis.MybatisPlusExternalAuthChallengeRepository challenges;
        final CredentialManagementService management; final ManagedExternalAccountCredentials bridge;
        final ExternalSiteAccountService service; final ExternalAccountVerifyJobResultProcessor processor;
        Fixture() throws Exception {
            database.start(); source = new DriverManagerDataSource(database.getJdbcUrl(),database.getUsername(),database.getPassword());
            PlatformSchemaFixture.initialize(source); PlatformSchemaFixture.seedScope(source,11L,21L); PlatformSchemaFixture.seedScope(source,12L,21L); PlatformSchemaFixture.seedScope(source,11L,22L);
            jdbc = new JdbcTemplate(source); tx = new SpringCredentialUnitOfWork(new DataSourceTransactionManager(source));
            var json = new JsonMapper(); var config = new MybatisConfiguration(); config.setMapUnderscoreToCamelCase(true);
            config.setEnvironment(new Environment("external-runtime-test",new SpringManagedTransactionFactory(),source));
            for (Class<?> mapper : List.of(CredentialRecordMapper.class,CredentialVersionMapper.class,CredentialSecretMapper.class,CredentialActionMapper.class,
                    CredentialBindingMapper.class,CredentialUseLogMapper.class,ExternalSiteAccountMapper.class,AsyncJobMapper.class,io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalAuthChallengeMapper.class)) config.addMapper(mapper);
            var optimistic = new com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor();
            optimistic.addInnerInterceptor(new com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor()); config.addInterceptor(optimistic);
            var sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
            var envelopes = new JdbcCredentialEnvelopeStore(jdbc);
            records = new MybatisCredentialRepository(sql.getMapper(CredentialRecordMapper.class),sql.getMapper(CredentialVersionMapper.class),sql.getMapper(CredentialSecretMapper.class),sql.getMapper(CredentialActionMapper.class),envelopes);
            bindings = new MybatisCredentialBindingRepository(sql.getMapper(CredentialBindingMapper.class),sql.getMapper(CredentialUseLogMapper.class),json);
            accounts = new MybatisPlusExternalSiteAccountRepository(sql.getMapper(ExternalSiteAccountMapper.class),new ExternalAutomationEntityConverter(json));
            challenges = new io.saasforge.externalautomation.adapter.persistence.mybatis.MybatisPlusExternalAuthChallengeRepository(sql.getMapper(io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalAuthChallengeMapper.class),new ExternalAutomationEntityConverter(json));
            jobs = new MybatisPlusAsyncJobRepository(sql.getMapper(AsyncJobMapper.class),json,mock(MybatisAsyncJobDeletion.class));
            var tenants = mock(IamTenantService.class);
            when(tenants.requireActiveTenantContext(anyLong())).thenAnswer(call->tenant(call.getArgument(0)));
            AppContextResolver apps = this::app;
            var users = mock(CurrentCredentialUser.class);
            ExternalSiteCredentialPolicyPort policies = (app,site,mode)->new ExternalSiteCredentialPolicyPort.Policy(site,URI.create("https://registered.example"),mode);
            var authority = new ExternalCredentialAuthority(accounts,records,bindings,jobs,policies,users,ExternalAccountOwnershipChecker.matchingActor(),apps,tenants,
                    mock(ManagedOAuthExecution.class),mock(OAuthRepository.class),clock);
            var consumers = new RegisteredCredentialConsumers(List.of(authority));
            var cipher = new TrackedCredentialCipher(new KeyringCredentialCipher(Map.of("v1",new byte[32]),"v1"),envelopes,tx);
            var codec = new CredentialMaterialCodec(json);
            management = new CredentialManagementService(records,cipher,codec,tx,ids::incrementAndGet,clock,new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(clock)));
            var access = new CredentialAccessService(records,bindings,consumers,cipher,codec,tx,ids::incrementAndGet,clock);
            bridge = new ManagedExternalAccountCredentials(authority,records,bindings,new CredentialBindingService(records,bindings,consumers,tx,ids::incrementAndGet,clock),access,
                    mock(OAuthTokenService.class),codec,tx,json,clock);
            service = new ExternalSiteAccountService(accounts,bridge,json,ids::incrementAndGet,clock,"synthetic-fingerprint-key",ExternalAccountOwnershipChecker.matchingActor(),mock(io.saasforge.asynctask.core.AsyncJobService.class),Duration.ofMinutes(10));
            processor = new ExternalAccountVerifyJobResultProcessor(accounts,mock(ExternalAuthChallengeService.class),mock(ExternalAutomationManualReviewQueue.class),clock,65536,bridge);
        }
        ExternalSiteAccount account(Long id) { return accounts.findById(11L,21L,id).orElseThrow(); }
        AppContext app(Long id) { return jdbc.queryForObject("select * from sys_app where id=? and status='ACTIVE'",(rs,n)->new AppContext(rs.getLong("id"),rs.getString("app_code"),rs.getString("app_name"),rs.getLong("version_no")),id); }
        TenantContext tenant(Long id) { return jdbc.queryForObject("select * from sys_tenant where id=? and status='ACTIVE'",(rs,n)->new TenantContext(rs.getLong("id"),rs.getString("tenant_code"),rs.getString("tenant_type"),rs.getString("tenant_name"),1),id); }
        SecurityContext user(Long appId,Long tenantId) { return new SecurityContext(tenant(tenantId),app(appId),new SecurityActor(PrincipalType.SYS_USER,31L,"Fixture","INTERNAL"),Set.of(),
                Set.of("credential:record:*","credential:binding:write","credential:material:use","external-automation:account:create","external-automation:account:read","external-automation:account:update","external-automation:account:update-credentials","external-automation:account:delete"),List.of(),"external-runtime-test").withSessionId(901L); }
        AsyncJob verificationJob(Long id,CredentialIdentity identity) { return job("external-account-verify","external-site-account",id.toString(),new ExternalAccountVerificationJobPayload(id,identity).toMap()); }
        AsyncJob collectionJob(Long id,CredentialIdentity identity) { return job("external-collection","fixture-collection","collection-1",new ExternalCollectionJobPayload("registered-site","collection.read","v1","READ_COLLECTION",true,id,identity,Map.of(),Map.of()).toMap()); }
        AsyncJob job(String type,String bizType,String bizId,Map<String,Object> payload) {
            var job = AsyncJob.create(21L,11L,ids.incrementAndGet(),type,bizType,bizId,payload,3,null,io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(10),"external-runtime-test",clock.instant());
            job.markRunning(clock.instant()); tx.required(()->{jobs.insert(job);return null;}); return jobs.findById(21L,11L,job.jobId()).orElseThrow();
        }
        ExternalAutomationExecutionResult verified(Long id,CredentialIdentity identity) { return new ExternalAutomationExecutionResult(ExternalAutomationExecutionOutcome.VERIFIED,"Verified",null,null,null,null,Map.of(),List.of(),List.of(),null,null,CredentialIdentityClaim.from(id,identity)); }
        void verify(AsyncJob job,CredentialIdentity identity) { assertThat(tx.required(()->processor.process(job,verified(Long.valueOf(job.bizId()),identity))).succeeded()).isTrue(); }
        @Override public void close() { database.close(); }
    }
}
