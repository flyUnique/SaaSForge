package io.saasforge.messaging.asynctask;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.asynctask.adapter.trigger.MqAsyncJobTrigger;
import io.saasforge.asynctask.adapter.trigger.SpringTransactionAwareAsyncJobTrigger;
import io.saasforge.asynctask.autoconfigure.AsyncTaskPersistenceAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobMessagePublisher;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.asynctask.autoconfigure.MessagingAsyncTaskPersistenceAutoConfiguration;
import io.saasforge.messaging.asynctask.autoconfigure.MessagingAsyncTaskTargetAutoConfiguration;
import io.saasforge.messaging.asynctask.autoconfigure.MessagingAsyncTaskPublisherAutoConfiguration;
import io.saasforge.messaging.autoconfigure.MessagingConfigurationAutoConfiguration;
import io.saasforge.messaging.autoconfigure.MessagingConfigurationPersistenceAutoConfiguration;
import io.saasforge.messaging.autoconfigure.MessagingPersistenceAutoConfiguration;
import io.saasforge.messaging.autoconfigure.MessagingRuntimeAutoConfiguration;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.config.ConnectionRevisionReference;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.MessagingChannelDefinition;
import io.saasforge.messaging.core.config.TopicDestination;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.port.MessageTargetSender;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingConnectionSettingsValidator;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import javax.sql.DataSource;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class AsyncJobPinnedMessagingTargetPostgresTest {
    @Container static final PostgreSQLContainer DATABASE=new PostgreSQLContainer("postgres:18-alpine");
    static final AtomicLong ids=new AtomicLong(10000);
    static DataSource source;
    static final java.util.concurrent.atomic.AtomicReference<Runnable> beforeJobId=new java.util.concurrent.atomic.AtomicReference<>(() -> { });
    @BeforeAll static void initialize() throws Exception {
        source=new DriverManagerDataSource(DATABASE.getJdbcUrl(),DATABASE.getUsername(),DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);PlatformSchemaFixture.seedScope(source,11L,1L);PlatformSchemaFixture.seedScope(source,22L,2L);PlatformSchemaFixture.seedScope(source,22L,1L);
    }
    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withUserConfiguration(Submission.class).withBean(DataSource.class,() -> source)
                .withBean(ObjectMapper.class,() -> JsonMapper.builder().findAndAddModules().build())
                .withBean(MessagingConnectionSettingsValidator.class,() -> settings -> { })
                .withBean(io.saasforge.messaging.port.config.MessagingHandlerCatalog.class,() -> code -> new io.saasforge.messaging.core.config.MessagingHandlerDefinition(code,"async-job"))
                .withBean(MessagingChannelDefinition.class,() -> new MessagingChannelDefinition("async-job",true))
                .withBean(MessageTargetSender.class,() -> (target,envelope) -> { throw new AssertionError("admission must not call an SDK"); })
                .withPropertyValues("saasforge.messaging.enabled=true")
                .withConfiguration(AutoConfigurations.of(MybatisPlusAutoConfiguration.class,DataSourceTransactionManagerAutoConfiguration.class,
                        TransactionAutoConfiguration.class,AsyncTaskPersistenceAutoConfiguration.class,MessagingPersistenceAutoConfiguration.class,
                        MessagingConfigurationPersistenceAutoConfiguration.class,MessagingConfigurationAutoConfiguration.class,MessagingRuntimeAutoConfiguration.class,
                        MessagingAsyncTaskPersistenceAutoConfiguration.class,MessagingAsyncTaskTargetAutoConfiguration.class,MessagingAsyncTaskPublisherAutoConfiguration.class));
    }
    @Test void submissionOwnsTheAtomicTransactionAndCallerRollbackRemovesAllThreeRecords() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();target(context);
            var jobs=context.getBean(AsyncJobService.class);var job=jobs.submit(command("standalone"));
            assertCounts(job.jobId(),1);
            var transaction=new TransactionTemplate(context.getBean(PlatformTransactionManager.class));var id=new java.util.concurrent.atomic.AtomicReference<Long>();
            transaction.executeWithoutResult(status -> { var rollback=jobs.submit(command("rollback"));id.set(rollback.jobId());assertCounts(rollback.jobId(),1);status.setRollbackOnly(); });
            assertCounts(id.get(),0);
        });
    }
    @Test void waitingInputPinsAtAdmissionWithoutPublishingARunnableTrigger() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();Long connection=target(context);
            var job=context.getBean(AsyncJobService.class).submitWaitingInput(command("waiting"),
                    io.saasforge.asynctask.core.AsyncJobRequester.system(),"Awaiting input");
            var jdbc=new JdbcTemplate(source);
            assertThat(jdbc.queryForObject("select status from async_job where job_id=?",String.class,job.jobId())).isEqualTo("WAITING_INPUT");
            assertThat(jdbc.queryForObject("select connection_id from messaging_async_job_target where job_id=?",Long.class,job.jobId())).isEqualTo(connection);
            assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message where message_key=?",Long.class,"async-job:"+job.jobId())).isZero();
        });
    }
    @Test void failedOutboxInsertionLeavesNoTaskOrPin() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();target(context);var jdbc=new JdbcTemplate(source);
            long tasks=jdbc.queryForObject("select count(*) from async_job",Long.class);
            long pins=jdbc.queryForObject("select count(*) from messaging_async_job_target",Long.class);
            jdbc.execute("create function reject_fixture_message() returns trigger language plpgsql as $$ begin raise exception 'controlled publication failure'; end; $$");
            jdbc.execute("create trigger reject_fixture_message before insert on messaging_outbox_message for each row execute function reject_fixture_message()");
            try {
                assertThatThrownBy(() -> context.getBean(AsyncJobService.class).submit(command("rejected"))).isInstanceOf(RuntimeException.class);
                assertThat(jdbc.queryForObject("select count(*) from async_job",Long.class)).isEqualTo(tasks);
                assertThat(jdbc.queryForObject("select count(*) from messaging_async_job_target",Long.class)).isEqualTo(pins);
            } finally { jdbc.execute("drop trigger reject_fixture_message on messaging_outbox_message");jdbc.execute("drop function reject_fixture_message()"); }
        });
    }
    @Test void retryUsesItsStoredTargetAfterADefaultSwitchAndANewTaskUsesTheNewTarget() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();Long originalConnection=target(context);
            var service=context.getBean(AsyncJobService.class);var original=service.submit(command("original"));
            Long nextConnection=target(context);context.getBean(AsyncJobMessagePublisher.class).publish(original);
            var recent=service.submit(command("recent"));var jdbc=new JdbcTemplate(source);
            assertThat(jdbc.queryForList("select distinct connection_id from messaging_outbox_message where message_key=?",Long.class,"async-job:"+original.jobId())).containsExactly(originalConnection);
            assertThat(jdbc.queryForObject("select connection_id from messaging_async_job_target where job_id=?",Long.class,recent.jobId())).isEqualTo(nextConnection);
            assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message where message_key=?",Long.class,"async-job:"+original.jobId())).isEqualTo(2);
        });
    }
    @Test void concurrentIdempotentSubmissionsWaitForTheSameAdmissionAndKeepOnePin() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();target(context);
            var service=context.getBean(AsyncJobService.class);var command=command("concurrent");
            var firstReady=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);var calls=new java.util.concurrent.atomic.AtomicInteger();
            beforeJobId.set(() -> { if (calls.getAndIncrement()==0) { firstReady.countDown();await(release); } });
            try (var workers=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var first=workers.submit(() -> service.submitOrGet(command));
                assertThat(firstReady.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                var second=workers.submit(() -> service.submitOrGet(command));
                try { assertThatThrownBy(() -> second.get(400,java.util.concurrent.TimeUnit.MILLISECONDS)).isInstanceOf(java.util.concurrent.TimeoutException.class); }
                finally { release.countDown(); }
                var accepted=first.get(5,java.util.concurrent.TimeUnit.SECONDS);var duplicate=second.get(5,java.util.concurrent.TimeUnit.SECONDS);
                assertThat(duplicate.jobId()).isEqualTo(accepted.jobId());assertCounts(accepted.jobId(),1);
            } finally { release.countDown();beforeJobId.set(() -> { }); }
        });
    }
    @Test void anIdempotencyKeyCannotChangeItsLogicalTargetOrTriggerMode() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();target(context);var service=context.getBean(AsyncJobService.class);
            var command=command("bound-key");service.submitOrGet(command);
            assertThatThrownBy(() -> service.submitOrGet(command.withTriggerReference("another-target"))).isInstanceOf(IllegalArgumentException.class);
            var changed=new SubmitAsyncJobCommand(command.tenantId(),command.sourceAppId(),command.jobType(),command.bizType(),command.bizId(),command.payload(),command.maxAttempts(),
                    command.idempotencyKey(),AsyncJobTriggerMode.THREAD,command.priority(),command.timeout());
            assertThatThrownBy(() -> service.submitOrGet(changed)).isInstanceOf(RuntimeException.class);
        });
    }
    @Test void manualRetryKeepsTheAcceptedTargetAfterTheDefaultChanges() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();Long oldConnection=target(context);var service=context.getBean(AsyncJobService.class);
            var job=service.submit(command("manual-retry"));target(context);var jdbc=new JdbcTemplate(source);
            jdbc.update("update async_job set status='FAILED',attempts=1,finished_at=now(),version_no=version_no+1 where job_id=?",job.jobId());
            var control=new io.saasforge.asynctask.core.AsyncJobControlService(context.getBean(AsyncJobRepository.class),context.getBean(Clock.class),
                    new MqAsyncJobTrigger(context.getBean(AsyncJobMessagePublisher.class)));
            control.retry(1L,11L,job.jobId());
            assertThat(jdbc.queryForList("select distinct connection_id from messaging_outbox_message where message_key=?",Long.class,"async-job:"+job.jobId())).containsExactly(oldConnection);
            assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message where message_key=?",Long.class,"async-job:"+job.jobId())).isEqualTo(2);
        });
    }
    @Test void retryOfAnUnknownHistoricalTargetPreservesItsTerminalState() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();target(context);
            var repository=context.getBean(AsyncJobRepository.class);
            var legacy=io.saasforge.asynctask.core.AsyncJob.create(command("historical"),ids.incrementAndGet(),
                    io.saasforge.asynctask.core.AsyncJobRequester.system(),"historical",context.getBean(Clock.class).instant());
            repository.insert(legacy);
            var jdbc=new JdbcTemplate(source);
            jdbc.update("update async_job set status='FAILED',attempts=1,finished_at=now(),version_no=version_no+1 where job_id=?",legacy.jobId());
            var control=new io.saasforge.asynctask.core.AsyncJobControlService(repository,context.getBean(Clock.class),
                    new MqAsyncJobTrigger(context.getBean(AsyncJobMessagePublisher.class)),null,null,
                    () -> List.copyOf(context.getBeansOfType(io.saasforge.asynctask.port.AsyncJobRetryGuard.class).values()));
            assertThatThrownBy(() -> control.retry(1L,11L,legacy.jobId())).hasMessageContaining("NOT_ADMITTED");
            assertThat(jdbc.queryForObject("select status from async_job where job_id=?",String.class,legacy.jobId())).isEqualTo("FAILED");
            assertThat(jdbc.queryForObject("select count(*) from messaging_async_job_target where job_id=?",Long.class,legacy.jobId())).isZero();
            assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message where message_key=?",Long.class,"async-job:"+legacy.jobId())).isZero();
        });
    }
    @Test void namedSelectionUsesTheTrustedCallerAndCannotCrossAppOrFallBackWhenADefaultIsMissing() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();Long namedConnection=target(context);target(context);var jdbc=new JdbcTemplate(source);var service=context.getBean(AsyncJobService.class);
            String code=jdbc.queryForObject("select b.code from messaging_binding b join messaging_binding_revision r on r.id=b.active_revision_id where r.connection_id=?",String.class,namedConnection);
            var trusted=security();var job=service.submit(command("named").withTriggerReference(code),io.saasforge.asynctask.core.AsyncJobRequester.fromSecurityContext(trusted),trusted);
            assertThat(jdbc.queryForObject("select connection_id from messaging_async_job_target where job_id=?",Long.class,job.jobId())).isEqualTo(namedConnection);
            long before=jdbc.queryForObject("select count(*) from async_job",Long.class);
            var unauthorized=new SecurityContext(trusted.tenantContext(),trusted.appContext(),trusted.actor(),Set.of(),Set.of(),List.of(),"unauthorized");
            assertThatThrownBy(() -> service.submit(command("denied").withTriggerReference(code),io.saasforge.asynctask.core.AsyncJobRequester.fromSecurityContext(unauthorized),unauthorized))
                    .isInstanceOf(RuntimeException.class);
            var other=new SecurityContext(new TenantContext(2L,"tenant-2","ORGANIZATION","Tenant2",1L),new AppContext(22L,"app-22","App22",1L),trusted.actor(),
                    Set.of(SecurityRoles.SUPER_ADMIN),Set.of(SecurityRoles.SUPER_ADMIN),List.of(),"app22");
            var otherCommand=new SubmitAsyncJobCommand(2L,22L,"fixture-job","fixture","object",Map.of(),3,"cross-app-"+ids.incrementAndGet(),AsyncJobTriggerMode.MQ,0,null);
            assertThatThrownBy(() -> service.submit(otherCommand.withTriggerReference(code),io.saasforge.asynctask.core.AsyncJobRequester.fromSecurityContext(other),other)).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> service.submit(otherCommand,io.saasforge.asynctask.core.AsyncJobRequester.fromSecurityContext(other),other)).isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForObject("select count(*) from async_job",Long.class)).isEqualTo(before);
            assertThat(jdbc.queryForObject("select count(*) from messaging_async_job_target where source_app_id=22",Long.class)).isZero();
            Long otherConnection=target(context,MetadataOwner.app(22L),other);
            var otherJob=service.submit(otherCommand,io.saasforge.asynctask.core.AsyncJobRequester.fromSecurityContext(other),other);
            var pins=context.getBean(io.saasforge.messaging.asynctask.port.AsyncJobMessageTargetRepository.class);
            assertThat(pins.find(otherJob.executionScope(),2L,22L,otherJob.jobId()).orElseThrow().target().connectionId()).isEqualTo(otherConnection);
            assertThat(pins.find(otherJob.executionScope(),1L,11L,otherJob.jobId())).isEmpty();
            Long globalConnection=target(context,MetadataOwner.global(),trusted);
            var globalCommand=new SubmitAsyncJobCommand(1L,null,"fixture-job","fixture","object",Map.of(),3,"platform-"+ids.incrementAndGet(),
                    AsyncJobTriggerMode.MQ,0,null,null,false,io.saasforge.security.ExecutionScope.PLATFORM);
            var globalJob=service.submit(globalCommand);
            var globalPin=pins.find(globalJob.executionScope(),1L,null,globalJob.jobId()).orElseThrow();
            assertThat(globalPin.target().connectionId()).isEqualTo(globalConnection);
            assertThat(globalPin.target().bindingOwner()).isEqualTo(MetadataOwner.global());
            assertThat(pins.find(io.saasforge.security.ExecutionScope.APP,1L,11L,globalJob.jobId())).isEmpty();
        });
    }
    @Test void terminalWaitingInputPinsFollowManualAndRetentionDeletionInExactApp() {
        runner().run(context -> {
            target(context);var ownerA=MetadataOwner.app(11L);
            var admin=security();var adminB=new SecurityContext(admin.tenantContext(),new AppContext(22L,"app-22","App22",1L),admin.actor(),admin.roleCodes(),admin.permissionCodes(),admin.dataScopes(),"pin-delete-b");
            target(context,MetadataOwner.app(22L),adminB);
            var service=context.getBean(AsyncJobService.class);var repository=context.getBean(AsyncJobRepository.class);
            var first=service.submitWaitingInput(command("delete-a"),io.saasforge.asynctask.core.AsyncJobRequester.system(),"Awaiting input");
            var referenceA=context.getBean(io.saasforge.messaging.asynctask.port.AsyncJobMessageTargetRepository.class).find(first.executionScope(),1L,11L,first.jobId()).orElseThrow().target();
            var other=service.submitWaitingInput(new SubmitAsyncJobCommand(1L,22L,"fixture-job","fixture","object",Map.of(),3,"delete-b-"+ids.incrementAndGet(),AsyncJobTriggerMode.MQ,0,null),io.saasforge.asynctask.core.AsyncJobRequester.system(),"Awaiting input");
            var referenceB=context.getBean(io.saasforge.messaging.asynctask.port.AsyncJobMessageTargetRepository.class).find(other.executionScope(),1L,22L,other.jobId()).orElseThrow().target();
            var control=new io.saasforge.asynctask.core.AsyncJobControlService(repository,context.getBean(Clock.class),new MqAsyncJobTrigger(context.getBean(AsyncJobMessagePublisher.class)));
            control.cancel(1L,11L,first.jobId());control.cancel(1L,22L,other.jobId());
            var transaction=new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            transaction.executeWithoutResult(status -> { control.deleteTerminal(1L,11L,first.jobId());status.setRollbackOnly(); });
            var pins=context.getBean(io.saasforge.messaging.asynctask.port.AsyncJobMessageTargetRepository.class);
            assertThat(pins.find(io.saasforge.security.ExecutionScope.APP,1L,11L,first.jobId())).isPresent();
            assertThat(repository.findById(first.jobId())).isPresent();
            control.deleteTerminal(1L,11L,first.jobId());
            assertThat(pins.find(io.saasforge.security.ExecutionScope.APP,1L,11L,first.jobId())).isEmpty();
            archiveReleasedTarget(context,referenceA,admin);
            assertThat(pins.find(io.saasforge.security.ExecutionScope.APP,1L,22L,other.jobId())).isPresent();
            assertThatThrownBy(() -> control.deleteTerminal(1L,11L,other.jobId())).isInstanceOf(RuntimeException.class);
            int deleted=context.getBean(io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisAsyncJobDeletion.class)
                    .deleteTerminalBefore(io.saasforge.security.ExecutionScope.APP,1L,22L,Set.of("CANCELLED"),context.getBean(Clock.class).instant().plusSeconds(1),List.of(other.jobId()),null);
            assertThat(deleted).isEqualTo(1);
            assertThat(pins.find(io.saasforge.security.ExecutionScope.APP,1L,22L,other.jobId())).isEmpty();
            archiveReleasedTarget(context,referenceB,adminB);
        });
    }
    @Test void terminalJobWithAnUnsettledTriggerCannotLoseItsJobOrTarget() {
        runner().run(context -> {
            target(context);var service=context.getBean(AsyncJobService.class);var job=service.submit(command("in-flight-delete"));
            var repository=context.getBean(AsyncJobRepository.class);
            var control=new io.saasforge.asynctask.core.AsyncJobControlService(repository,context.getBean(Clock.class),new MqAsyncJobTrigger(context.getBean(AsyncJobMessagePublisher.class)));
            control.cancel(1L,11L,job.jobId());
            assertThatThrownBy(() -> control.deleteTerminal(1L,11L,job.jobId())).isInstanceOf(RuntimeException.class).hasMessageContaining("IN_FLIGHT");
            assertThat(repository.findById(job.jobId())).isPresent();
            assertThat(context.getBean(io.saasforge.messaging.asynctask.port.AsyncJobMessageTargetRepository.class).find(io.saasforge.security.ExecutionScope.APP,1L,11L,job.jobId())).isPresent();
        });
    }
    @Test void receiptAndOutboxStayRetainedUntilSettledParentDeletion() {
        runner().run(context -> {
            target(context);var job=context.getBean(AsyncJobService.class).submit(command("receipt-delete"));
            var repository=context.getBean(AsyncJobRepository.class);var clock=context.getBean(Clock.class);
            var control=new io.saasforge.asynctask.core.AsyncJobControlService(repository,clock,new MqAsyncJobTrigger(context.getBean(AsyncJobMessagePublisher.class)));
            control.cancel(1L,11L,job.jobId());
            var receipt=beginTriggerReceipt(context,job);
            var jdbc=new JdbcTemplate(source);long consumeId=jdbc.queryForObject("select consume_log_id from messaging_consume_log where message_id=? and execution_scope='APP' and tenant_id=1 and source_app_id=11",Long.class,receipt.message().messageId());
            var outboxGuard=context.getBean("messagingJobTargetOutboxRetentionGuard",io.saasforge.retention.port.RetentionReferenceGuard.class);
            var consumeGuard=context.getBean("messagingJobTargetConsumptionRetentionGuard",io.saasforge.retention.port.RetentionReferenceGuard.class);
            assertThat(outboxGuard.blockedResourceIds(1L,Set.of(receipt.message().outboxId()),clock.instant())).containsExactly(receipt.message().outboxId());
            assertThat(consumeGuard.blockedResourceIds(1L,Set.of(consumeId),clock.instant())).containsExactly(consumeId);
            assertThatThrownBy(() -> control.deleteTerminal(1L,11L,job.jobId())).isInstanceOf(RuntimeException.class).hasMessageContaining("IN_FLIGHT");
            assertThat(context.getBean(io.saasforge.messaging.port.MessageConsumeLogRepository.class).markSucceeded(job.executionScope(),1L,11L,receipt.actual().connectionId(),"async-job",receipt.message().messageId(),receipt.started().versionNo(),clock.instant())).isTrue();
            assertThat(context.getBean("messagingJobTargetJobRetentionGuard",io.saasforge.retention.port.RetentionReferenceGuard.class).blockedResourceIds(1L,Set.of(job.jobId()),clock.instant())).isEmpty();
            control.deleteTerminal(1L,11L,job.jobId());
            assertThat(outboxGuard.blockedResourceIds(1L,Set.of(receipt.message().outboxId()),clock.instant())).isEmpty();
            assertThat(consumeGuard.blockedResourceIds(1L,Set.of(consumeId),clock.instant())).isEmpty();
        });
    }
    @Test void retryCannotRecreateATargetWhileLockedTerminalDeletionCommits() throws Exception {
        var barrier=new DeletionBarrier();
        runner().withBean("targetDeletionBarrier",DeletionBarrier.class,() -> barrier).run(context -> {
            target(context);var job=context.getBean(AsyncJobService.class).submit(command("delete-versus-retry"));var repository=context.getBean(AsyncJobRepository.class);var clock=context.getBean(Clock.class);
            var worker=new io.saasforge.asynctask.core.AsyncJobWorker(repository,List.of(new io.saasforge.asynctask.port.AsyncJobHandler() {
                @Override public String jobType() { return "fixture-job"; }
                @Override public io.saasforge.asynctask.core.AsyncJobResult handle(io.saasforge.asynctask.core.AsyncJob claimed) { return io.saasforge.asynctask.core.AsyncJobResult.permanentFailure("controlled terminal failure"); }
            }),clock,Duration.ofSeconds(1));
            assertThat(worker.runById(job.jobId())).isTrue();var receipt=beginTriggerReceipt(context,job);
            context.getBean(io.saasforge.messaging.port.MessageConsumeLogRepository.class).markSucceeded(job.executionScope(),1L,11L,receipt.actual().connectionId(),"async-job",receipt.message().messageId(),receipt.started().versionNo(),clock.instant());
            var control=new io.saasforge.asynctask.core.AsyncJobControlService(repository,clock,new MqAsyncJobTrigger(context.getBean(AsyncJobMessagePublisher.class)));
            var workers=java.util.concurrent.Executors.newFixedThreadPool(2);
            try {
                var deletion=workers.submit(() -> control.deleteTerminal(1L,11L,job.jobId()));
                assertThat(barrier.entered.await(3,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                var retry=workers.submit(() -> control.retry(1L,11L,job.jobId()));
                assertThatThrownBy(() -> retry.get(200,java.util.concurrent.TimeUnit.MILLISECONDS)).isInstanceOf(java.util.concurrent.TimeoutException.class);
                barrier.release.countDown();assertThat(deletion.get(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> retry.get(5,java.util.concurrent.TimeUnit.SECONDS)).isInstanceOf(java.util.concurrent.ExecutionException.class);
                assertThat(repository.findById(job.jobId())).isEmpty();
                assertThat(context.getBean(io.saasforge.messaging.asynctask.port.AsyncJobMessageTargetRepository.class).find(job.executionScope(),1L,11L,job.jobId())).isEmpty();
                assertThat(new JdbcTemplate(source).queryForObject("select count(*) from messaging_outbox_message where message_key=?",Integer.class,"async-job:"+job.jobId())).isEqualTo(1);
            } finally { barrier.release.countDown();workers.shutdownNow();workers.awaitTermination(3,java.util.concurrent.TimeUnit.SECONDS); }
        });
    }
    private static final class DeletionBarrier implements io.saasforge.asynctask.port.AsyncJobDeletionListener,org.springframework.core.Ordered {
        final java.util.concurrent.CountDownLatch entered=new java.util.concurrent.CountDownLatch(1);final java.util.concurrent.CountDownLatch release=new java.util.concurrent.CountDownLatch(1);
        @Override public int getOrder() { return org.springframework.core.Ordered.HIGHEST_PRECEDENCE; }
        @Override public void beforeDelete(io.saasforge.security.ExecutionScope scope,Long tenant,Long app,List<Long> jobs) { entered.countDown();await(release); }
    }
    private record TriggerReceipt(io.saasforge.messaging.core.MessageOutboxMessage message,io.saasforge.messaging.core.MessageReceiveContext actual,io.saasforge.messaging.core.MessageConsumeStartResult started) { }
    private TriggerReceipt beginTriggerReceipt(ApplicationContext context,io.saasforge.asynctask.core.AsyncJob job) {
        var clock=context.getBean(Clock.class);var owner=MetadataOwner.app(11L);
        var pins=context.getBean(io.saasforge.messaging.asynctask.port.AsyncJobMessageTargetRepository.class);var reference=pins.find(job.executionScope(),1L,11L,job.jobId()).orElseThrow().target();
        var subscriptions=context.getBean(io.saasforge.messaging.core.config.service.MessagingSubscriptionService.class);
        var sub=subscriptions.create(security(),owner,"receipt-"+ids.incrementAndGet(),"Receipt fixture","workers",new io.saasforge.messaging.core.config.BindingRevisionReference(owner,reference.bindingRevisionId()),
                new io.saasforge.messaging.core.config.SubscriptionSettings("async-job","workers",null,null,io.saasforge.messaging.core.config.MessagingInitialPosition.EARLIEST,1));
        var revision=context.getBean(io.saasforge.messaging.port.config.MessagingSubscriptionRepository.class).revisions(owner,sub.id(),1,1).items().getFirst();
        subscriptions.activate(security(),owner,sub.id(),sub.versionNo(),revision.id());
        var transaction=new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        return transaction.execute(status -> {
            var target=context.getBean(io.saasforge.messaging.core.MessagingTargetResolver.class).restore(job.executionScope(),1L,11L,reference);
            var actual=new io.saasforge.messaging.core.MessageReceiveContext(reference.connectionId(),reference.connectionRevisionId(),sub.id(),revision.id(),owner,"async-job",target.channel());
            long outbox=new JdbcTemplate(source).queryForObject("select outbox_id from messaging_outbox_message where tenant_id=1 and source_app_id=11 and message_key=?",Long.class,"async-job:"+job.jobId());
            var messages=context.getBean(io.saasforge.messaging.port.MessageOutboxRepository.class);var message=messages.claimById(outbox,clock.instant(),clock.instant().minusSeconds(1)).orElseThrow();
            assertThat(messages.markSent(outbox,message.versionNo(),clock.instant())).isTrue();
            var started=context.getBean(io.saasforge.messaging.port.MessageConsumeLogRepository.class).tryStart(message.toEnvelope(),actual);
            return new TriggerReceipt(message,actual,started);
        });
    }
    private void archiveReleasedTarget(ApplicationContext context,io.saasforge.messaging.core.MessageTargetReference reference,SecurityContext caller) {
        var owner=reference.bindingOwner();var bindings=context.getBean(MessagingBindingService.class);var store=context.getBean(MessagingBindingRepository.class);
        var revision=store.findRevision(owner,reference.bindingRevisionId()).orElseThrow();var binding=store.find(owner,revision.bindingId()).orElseThrow();
        if (binding.defaultTarget()) binding=bindings.clearDefault(caller,owner,binding.id(),binding.versionNo());
        binding=bindings.disable(caller,owner,binding.id(),binding.versionNo());binding=bindings.archive(caller,owner,binding.id(),binding.versionNo());
        assertThat(binding.status()).isEqualTo(io.saasforge.messaging.core.config.MessagingConfigurationStatus.ARCHIVED);
        var connections=context.getBean(MessagingConnectionService.class);var connection=context.getBean(MessagingConnectionRepository.class).find(owner,reference.connectionId()).orElseThrow();
        connection=connections.disable(caller,owner,connection.id(),connection.versionNo());connection=connections.archive(caller,owner,connection.id(),connection.versionNo());
        assertThat(connection.status()).isEqualTo(io.saasforge.messaging.core.config.MessagingConfigurationStatus.ARCHIVED);
    }
    private static void await(java.util.concurrent.CountDownLatch latch) {
        try { if (!latch.await(10,java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("test admission coordination timed out"); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt();throw new IllegalStateException("interrupted test admission coordination"); }
    }
    private static void assertCounts(Long id,int count) {
        var jdbc=new JdbcTemplate(source);
        assertThat(jdbc.queryForObject("select count(*) from async_job where job_id=?",Integer.class,id)).isEqualTo(count);
        assertThat(jdbc.queryForObject("select count(*) from messaging_async_job_target where job_id=?",Integer.class,id)).isEqualTo(count);
        assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message where message_key=?",Integer.class,"async-job:"+id)).isEqualTo(count);
    }
    private static SubmitAsyncJobCommand command(String key) { return new SubmitAsyncJobCommand(1L,11L,"fixture-job","fixture","object",Map.of(),3,key+ids.incrementAndGet(),AsyncJobTriggerMode.MQ,0,null); }
    private Long target(ApplicationContext context) {
        return target(context,MetadataOwner.app(11L),security());
    }
    private Long target(ApplicationContext context,MetadataOwner owner,SecurityContext security) {
        String code="fixture-"+ids.incrementAndGet();
        var connections=context.getBean(MessagingConnectionService.class);var bindings=context.getBean(MessagingBindingService.class);
        var root=connections.create(security,owner,code,"Cluster",new KafkaConnectionSettings(List.of(code+":9092"),"PLAINTEXT","NONE",Duration.ofSeconds(3)),CredentialUpdate.clear());
        var cr=context.getBean(MessagingConnectionRepository.class).revisions(owner,root.id(),1,1).items().getFirst();connections.activate(security,owner,root.id(),root.versionNo(),cr.id());
        var binding=bindings.create(security,owner,code,"Target","async-job",new ConnectionRevisionReference(owner,cr.id()),new TopicDestination("jobs",null,null),MessagePublishMode.RELIABLE_OUTBOX);
        var br=context.getBean(MessagingBindingRepository.class).revisions(owner,binding.id(),1,1).items().getFirst();binding=bindings.activate(security,owner,binding.id(),binding.versionNo(),br.id());
        bindings.setDefault(security,owner,binding.id(),binding.versionNo());return root.id();
    }
    private static SecurityContext security() { return new SecurityContext(new TenantContext(1L,"admin","ADMIN","Admin",1L),new AppContext(11L,"app-11","App",1L),
            new SecurityActor(PrincipalType.SYS_USER,9001L,"Maintainer","INTERNAL"),Set.of(SecurityRoles.SUPER_ADMIN),Set.of(SecurityRoles.SUPER_ADMIN),List.of(),"pin-test"); }
    @Configuration(proxyBeanMethods=false) static class Submission {
        @Bean AsyncJobService jobs(AsyncJobRepository repository,AsyncJobMessagePublisher publisher,Clock clock) {
            return new AsyncJobService(repository,() -> { beforeJobId.get().run();return ids.incrementAndGet(); },clock,new SpringTransactionAwareAsyncJobTrigger(new MqAsyncJobTrigger(publisher)));
        }
    }
}
