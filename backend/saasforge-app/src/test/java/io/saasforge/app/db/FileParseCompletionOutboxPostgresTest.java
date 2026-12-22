package io.saasforge.app.db;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.event.publisher.DefaultEventPublisher;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.fileparsing.adapter.delivery.FileParseCompletionEventPublisher;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseRequestMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParsingEntityConverter;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseRequestRepository;
import io.saasforge.fileparsing.application.delivery.FileParseDeliveryCredentials;
import io.saasforge.fileparsing.application.delivery.FileParseCompletionDeliveryListener;
import io.saasforge.fileparsing.application.operation.FileParseLifecycleService;
import io.saasforge.fileparsing.config.FileParseDeliveryProperties;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.messaging.adapter.event.MessagingOutboxEventPublisher;
import io.saasforge.messaging.adapter.persistence.mybatis.outbox.MessageOutboxMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.outbox.MybatisPlusMessageOutboxRepository;
import io.saasforge.messaging.core.DefaultMessagePublisher;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Current full schema, controlled routing port, production repositories and transactional completion admission. */
@Testcontainers(disabledWithoutDocker = true)
class FileParseCompletionOutboxPostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");
    private static final Instant NOW = Instant.parse("2026-10-23T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final JsonMapper JSON = JsonMapper.builder().findAndAddModules().build();
    private static JdbcTemplate jdbc;
    private static FileParseRequestRepository requests;
    private static FileParseLifecycleService lifecycle;
    private static io.saasforge.asynctask.port.AsyncJobRepository jobs;
    private static io.saasforge.fileparsing.port.FileParseTerminalJobRecoveryPort recovery;

    @BeforeAll
    static void initialize() throws Exception {
        var source = new UnpooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(source);
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(source);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 11L, 7L);
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment("completion", new SpringManagedTransactionFactory(), source));
        configuration.addMapper(FileParseRequestMapper.class);
        configuration.addMapper(MessageOutboxMapper.class);
        configuration.addMapper(io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper.class);
        configuration.addMapper(io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseTerminalJobRecoveryMapper.class);
        var sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
        var jobMapper = sql.getMapper(io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper.class);
        jobs = new io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisPlusAsyncJobRepository(jobMapper, JSON,
                new io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisAsyncJobDeletion(jobMapper,
                        new DataSourceTransactionManager(source), List.of()));
        recovery = new io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseTerminalJobRecoveryPort(
                sql.getMapper(io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseTerminalJobRecoveryMapper.class));
        requests = new MybatisFileParseRequestRepository(sql.getMapper(FileParseRequestMapper.class), new FileParsingEntityConverter(JSON));
        var outbox = new MybatisPlusMessageOutboxRepository(sql.getMapper(MessageOutboxMapper.class), CLOCK);
        var targetChannel = new MessageChannel("domain-event", MessageBrokerType.RABBITMQ, MessagePublishMode.RELIABLE_OUTBOX,
                new MessageDestination(Map.of("exchange","unused-test")));
        var acceptedTarget = new io.saasforge.messaging.core.ResolvedMessageTarget(
                new io.saasforge.messaging.core.MessageTargetReference(io.saasforge.metadata.MetadataOwner.app(11L),103L,101L,102L),
                targetChannel,io.saasforge.metadata.MetadataOwner.app(11L),
                new io.saasforge.messaging.core.config.RabbitConnectionSettings(List.of("fixture:5672"),"/",false,java.time.Duration.ofSeconds(3)));
        var targets = mock(io.saasforge.messaging.core.MessagingTargetResolver.class);
        when(targets.resolve(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenReturn(acceptedTarget);
        var admission = new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(source));
        admission.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var messages = new DefaultMessagePublisher(targets,(resolved,envelope) -> { throw new AssertionError("database admission must not send to a Broker"); },
                outbox,() -> "message-1",CLOCK,admission);
        var listener = new FileParseCompletionDeliveryListener((app, tenant) -> List.of(), mock(FileParseDeliveryCredentials.class),
                mock(io.saasforge.asynctask.core.AsyncJobService.class), id -> new AppContext(id, "app-" + id, "App " + id, 1),
                new FileParseDeliveryProperties(), JSON, FileParseCompletionFact.Kind.PARSING_FAILED);
        var events = new DefaultEventPublisher(List.of(listener), (name, envelope) -> {},
                new MessagingOutboxEventPublisher(messages, JSON, () -> null), () -> "event-1", CLOCK);
        var publisher = new FileParseCompletionEventPublisher(events, id -> new AppContext(id, "app-" + id, "App " + id, 1));
        var checkpoints = mock(FileParseCheckpointRepository.class);
        when(checkpoints.findOpen(7L, 11L, 301L)).thenReturn(Optional.empty());
        var receipts = mock(FileParseStageReceiptRepository.class);
        when(receipts.findByRequestId(7L, 11L, 301L)).thenReturn(List.of());
        var target = new FileParseLifecycleService(requests, checkpoints, mock(FileParseGroupRepository.class), receipts,
                mock(InternalArtifactApplicationService.class), CLOCK).withCompletionPublisher(publisher).withJobRepository(jobs);
        var proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source), new AnnotationTransactionAttributeSource()));
        lifecycle = (FileParseLifecycleService) proxy.getProxy();
    }
    @BeforeEach
    void seed() {
        jdbc.execute("alter table messaging_outbox_message drop constraint if exists reject_test_delivery");
        jdbc.execute("truncate file_parse_request, messaging_outbox_message, async_job");
        requests.save(new FileParseRequestSnapshot(301L, 7L, 11L, 101L, 201L, "profile", "handler", "F001", "a".repeat(64),
                "DOCUMENT", "4001", 401L, "request-1", FileParseSubmissionMode.SINGLE_FILE, FileParseStageCode.EXTRACT,
                1, 1, 0, 0, 0, 0, FileParseRequestStatus.PROCESSING, "SYS_USER", 501L, NOW.minusSeconds(60), null, null, null, 2L));
        jobs.insert(job(AsyncJobStatus.FAILED));
    }
    @Test
    void terminalStateAndOutboxIntentCommitTogetherAndReplayCannotDuplicate() {
        lifecycle.onJobFailed(job(AsyncJobStatus.FAILED));
        lifecycle.onJobFailed(job(AsyncJobStatus.FAILED));
        assertThat(requests.findSnapshotById(7L, 11L, 301L).orElseThrow().status()).isEqualTo(FileParseRequestStatus.FAILED);
        assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForMap("select tenant_id, source_app_id, payload #>> '{envelope,eventType}' as event_type from messaging_outbox_message"))
                .containsEntry("tenant_id", 7L).containsEntry("source_app_id", 11L).containsEntry("event_type", "file-parsing.parsing-failed");
    }
    @Test
    void actualOutboxInsertFailureRollsBackTerminalRequestState() {
        jdbc.execute("alter table messaging_outbox_message add constraint reject_test_delivery check (message_id <> 'message-1')");
        assertThatThrownBy(() -> lifecycle.onJobFailed(job(AsyncJobStatus.FAILED))).isInstanceOf(RuntimeException.class);
        assertThat(requests.findSnapshotById(7L, 11L, 301L).orElseThrow().status()).isEqualTo(FileParseRequestStatus.PROCESSING);
        assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message", Integer.class)).isZero();
    }
    @Test
    void retryableAttemptFailureDoesNotCommitTerminalStateOrIntent() {
        lifecycle.onJobFailed(job(AsyncJobStatus.WAITING_RETRY));
        assertThat(requests.findSnapshotById(7L, 11L, 301L).orElseThrow().status()).isEqualTo(FileParseRequestStatus.PROCESSING);
        assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message", Integer.class)).isZero();
    }
    @Test
    void schedulerReconciliationRecoversDurableTerminalJobAfterOutboxOutageWithoutReparsingOrDuplicates() {
        jdbc.execute("alter table messaging_outbox_message add constraint reject_test_delivery check (message_id <> 'message-1')");
        assertThatThrownBy(() -> lifecycle.onJobFailed(job(AsyncJobStatus.FAILED))).isInstanceOf(RuntimeException.class);
        assertThat(recovery.findPending(0L, 10)).hasSize(1);
        jdbc.execute("alter table messaging_outbox_message drop constraint reject_test_delivery");
        var reconciler = new io.saasforge.fileparsing.adapter.asynctask.FileParseTerminalJobReconciler(recovery, jobs, lifecycle);
        reconciler.reconcile(10);
        reconciler.reconcile(10);
        assertThat(requests.findSnapshotById(7L, 11L, 301L).orElseThrow().status()).isEqualTo(FileParseRequestStatus.FAILED);
        assertThat(recovery.findPending(0L, 10)).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message", Integer.class)).isEqualTo(1);
        assertThat(jobs.findById(7L, 11L, 401L).orElseThrow().status()).isEqualTo(AsyncJobStatus.FAILED);
    }

    @Test
    void staleRecoverySnapshotCannotTerminateARequestResetByManualRetry() {
        var references = recovery.findPending(0L, 10);
        assertThat(references).hasSize(1);
        jdbc.update("update file_parse_request set version_no=version_no+1, status='CREATED' where id=301");
        lifecycle.reconcileFailedJob(job(AsyncJobStatus.FAILED), references.getFirst().requestVersion());
        assertThat(requests.findSnapshotById(7L, 11L, 301L).orElseThrow().status()).isEqualTo(FileParseRequestStatus.CREATED);
        assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message", Integer.class)).isZero();
    }

    @Test
    void staleTerminalHookCannotOverwriteManualRetryOfTheSameJob() {
        jdbc.update("update file_parse_request set version_no=version_no+1, status='CREATED' where id=301");
        jdbc.update("update async_job set status='PENDING', version_no=version_no+1 where job_id=401");
        lifecycle.onJobFailed(job(AsyncJobStatus.FAILED));
        lifecycle.reconcileFailedJob(job(AsyncJobStatus.FAILED), 3L);
        assertThat(requests.findSnapshotById(7L, 11L, 301L).orElseThrow().status()).isEqualTo(FileParseRequestStatus.CREATED);
        assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message", Integer.class)).isZero();
    }

    @Test
    void recoveryScanRejectsWrongAppOrTenantAndNeverDowngradesAnAvailableCandidate() {
        jdbc.update("update async_job set source_app_id=12 where job_id=401");
        assertThat(recovery.findPending(0L, 10)).isEmpty();
        jdbc.update("update async_job set source_app_id=11, tenant_id=8 where job_id=401");
        assertThat(recovery.findPending(0L, 10)).isEmpty();
        jdbc.update("update async_job set tenant_id=7 where job_id=401");
        for (var available : List.of(FileParseRequestStatus.CANDIDATE_READY, FileParseRequestStatus.PARTIALLY_READY)) {
            jdbc.update("update file_parse_request set status=? where id=301", available.name());
            assertThat(recovery.findPending(0L, 10)).isEmpty();
            lifecycle.onJobFailed(job(AsyncJobStatus.FAILED));
            assertThat(requests.findSnapshotById(7L, 11L, 301L).orElseThrow().status()).isEqualTo(available);
            assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message", Integer.class)).isZero();
        }
    }

    private static AsyncJob job(AsyncJobStatus status) {
        return AsyncJob.rehydrate(7L, 11L, 401L, new AsyncJobRequester(PrincipalType.SYS_USER, 501L), "file-parsing.pipeline", "DOCUMENT", "4001",
                Map.of("requestId", "301", "profileCode", "profile", "profileVersionId", "201", "profileVersionNo", 1,
                        "businessHandlerCode", "handler", "inputFileCode", "F001", "inputDigest", "a".repeat(64), "bizType", "DOCUMENT", "bizId", "4001"),
                3, "request-1", AsyncJobTriggerMode.SCHEDULED, 0, NOW.plusSeconds(300), "trace-1", NOW.minusSeconds(60), List.of(), status,
                1, 0, "", Map.of(), "failed", NOW, NOW.minusSeconds(30), NOW, NOW, 2L);
    }
}
