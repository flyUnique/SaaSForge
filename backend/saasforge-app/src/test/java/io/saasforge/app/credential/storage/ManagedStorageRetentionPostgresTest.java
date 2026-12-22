package io.saasforge.app.credential.storage;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.retention.RetentionJobFixture;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.file.adapter.retention.FileObjectDeletionRetentionContributor;
import io.saasforge.file.adapter.retention.InternalFileUploadRetentionContributor;
import io.saasforge.file.adapter.retention.StorageWriteObligationRetentionContributor;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.FileStorageOwner;
import io.saasforge.file.application.StorageOperationFixture;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.port.FileObjectDeletionRepository;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.StorageManagedCredentialPort;
import io.saasforge.file.port.StorageTargetAdmission;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.retention.adapter.asynctask.DataRetentionAsyncJobHandler;
import io.saasforge.retention.adapter.metrics.DataRetentionMetrics;
import io.saasforge.retention.application.CreateRetentionHoldCommand;
import io.saasforge.retention.application.DataRetentionProperties;
import io.saasforge.retention.application.RetentionCleanupCoordinator;
import io.saasforge.retention.application.RetentionExecutionLock;
import io.saasforge.retention.application.RetentionHoldService;
import io.saasforge.retention.application.RetentionPolicyRegistry;
import io.saasforge.retention.application.RetentionScanProgressStore;
import io.saasforge.retention.application.TransactionalRetentionPhysicalCleanupGuard;
import io.saasforge.retention.port.RetentionAppProvider;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.retention.port.RetentionPhysicalCleanupGuard;
import io.saasforge.retention.port.RetentionReferenceGuard;
import io.saasforge.retention.port.RetentionTenantProvider;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ManagedStorageRetentionPostgresTest {
    private static final String TARGET = InternalFileUploadRetentionContributor.TARGET_CODE;
    private static final String DENIED = "FILE_STORAGE_AUTHORITY_DENIED";

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void normalCoordinatorDoesNotReacquireItsSuspendedLocks(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            try (var app = new SpringApplicationBuilder(SaaSForgeApplication.class).web(WebApplicationType.NONE).run(
                    "--spring.datasource.url=" + database.getJdbcUrl(),
                    "--spring.datasource.username=" + database.getUsername(),
                    "--spring.datasource.password=" + database.getPassword(),
                    "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '750ms'",
                    "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                    "--saasforge.bootstrap.admin.enabled=true", "--saasforge.bootstrap.admin.execution-id=storage-retention-fixture",
                    "--saasforge.bootstrap.admin.username=admin", "--saasforge.bootstrap.admin.password=Synthetic-Storage-Admin-Only",
                    "--saasforge.credential.keyring.active-version=test",
                    "--saasforge.credential.keyring.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                    "--saasforge.verification.code-secret=synthetic-test-verification-code-secret");
                 var fixture = new ManagedStorageApplicationPostgresTest.Fixture(app)) {
                orphanUsesOnlyLiveExactProof(fixture);
                normalCoordinatorDispatchesExactNativeDeleteForRolledBackFile(fixture);
                invalidJobsDoNotReachStorage(fixture);
                missingStartCannotAuthorizeStorage(fixture);
                expiryDuringCallbackDeniesBeforeWire(fixture);
                crossAppTombstoneUsesBothHoldLocks(fixture);
            }
        }
    }

    private static void orphanUsesOnlyLiveExactProof(ManagedStorageApplicationPostgresTest.Fixture fixture) {
        var row = returnedObject(fixture, Execution.from(fixture.user));
        var wrongResource = fixture.reserve(fixture.user, fixture.target);
        fixture.tx.executeWithoutResult(status -> fixture.files.saveAsset(asset(fixture, wrongResource, Instant.now())));
        var job = job(fixture, ExecutionScope.PLATFORM);
        var wrongJob = job(fixture, ExecutionScope.PLATFORM);
        var escaped = new AtomicReference<StorageManagedCredentialPort.Lease>();
        var actualLock = fixture.app.getBean(RetentionExecutionLock.class);
        var countedLock = mock(RetentionExecutionLock.class, delegatesTo(actualLock));
        var contributor = orphanContributor(fixture, physical(fixture, countedLock), operation -> {
            assertThat(operation.identity()).isEqualTo(row.identity());
            var proof = operation.cleanup().inheritedLocks();
            assertThat(proof).isNotNull();
            var current = execution(fixture, operation, job.jobId());
            var wrongExecution = execution(fixture, operation, wrongJob.jobId());
            var wrongJobOperation = StorageOperationFixture.operation(FileStorageOperation.Action.DELETE,
                    Execution.from(wrongExecution.context()), row, null,
                    new FileStorageOperation.StorageCleanup(operation.cleanup().orphanClaim(), wrongJob.jobId(), false, proof));
            assertThatThrownBy(() -> fixture.managed.authorize(wrongExecution, wrongJobOperation, row.target()))
                    .hasMessageContaining(DENIED);
            var wrongProof = StorageOperationFixture.operation(FileStorageOperation.Action.DELETE, operation.execution(),
                    wrongResource, null, operation.cleanup());
            assertThatThrownBy(() -> fixture.managed.authorize(current, wrongProof, row.target())).hasMessageContaining(DENIED);
            var forged = StorageOperationFixture.operation(FileStorageOperation.Action.DELETE, operation.execution(), row, null,
                    new FileStorageOperation.StorageCleanup(operation.cleanup().orphanClaim(), job.jobId(), false,
                            new RetentionPhysicalCleanupGuard.Proof() { }));
            assertThatThrownBy(() -> fixture.managed.authorize(current, forged, row.target())).hasMessageContaining(DENIED);
            assertThatThrownBy(() -> fixture.managed.authorize(new StorageCredentialExecution.Retention(current.context(), job.jobId(),
                    job.tenantId(), job.sourceAppId(), job.attempts(), job.startedAt()), operation, row.target())).hasMessageContaining(DENIED);
            var accepted = fixture.managed.authorize(current, operation, row.target());
            escaped.set(accepted);
            accepted.withAws((key, secret, token, deadline) -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                assertHeld(fixture, job.jobId(), fixture.user.appId());
                return fixture.wire(row.target(), row, "DELETE");
            });
            assertThatThrownBy(() -> fixture.managed.authorize(current, operation, row.target())
                    .withAws((key, secret, token, deadline) -> fixture.wire(row.target(), row, "DELETE")))
                    .hasMessageContaining(DENIED);
        });
        var result = run(fixture, job, contributor, countedLock, new DataRetentionProperties());
        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
        assertThat(result.resultPayload()).containsEntry("deletedCount", 1L);
        verify(countedLock).lockResource(fixture.user.tenantId(), fixture.user.appId(), TARGET);
        assertThat(fixture.writes.find(row.identity()).ownership()).isEqualTo(StorageWriteObligation.Ownership.CLEANED);
        assertThatThrownBy(() -> escaped.get().withAws((key, secret, token, deadline) -> fixture.wire(row.target(), row, "DELETE")))
                .hasMessageContaining(DENIED);
        assertThat(fixture.wires).hasValue(1);
    }

    private static void normalCoordinatorDispatchesExactNativeDeleteForRolledBackFile(ManagedStorageApplicationPostgresTest.Fixture fixture) {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.initialize();
        try (var storage = fixture.managed.createObjectStorage(scheduler)) {
            String key = "native-coordinator-rollback";
            var service = fixture.fileService(storage, new AtomicReference<>(fixture.target));
            int before = fixture.wires.get();
            fixture.tx.executeWithoutResult(status -> {
                service.directUpload(fixture.directCommand(fixture.user, key));
                status.setRollbackOnly();
            });
            var row = fixture.writes.findByIdempotency(Execution.from(fixture.user), key).orElseThrow();
            assertThat(row.wireResult()).isEqualTo(StorageWriteObligation.WireResult.RETURNED);
            assertThat(row.ownership()).isEqualTo(StorageWriteObligation.Ownership.UNADOPTED);
            assertThat(fixture.files.findAssetById(row.identity().ownerTenantId(), row.identity().fileId())).isEmpty();
            var lock = fixture.app.getBean(RetentionExecutionLock.class);
            var job = job(fixture, ExecutionScope.PLATFORM);
            var contributor = new StorageWriteObligationRetentionContributor(owner(fixture, storage), physical(fixture, lock));
            assertThat(run(fixture, job, contributor, lock, new DataRetentionProperties()).outcome()).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
            assertThat(fixture.writes.find(row.identity()).ownership()).isEqualTo(StorageWriteObligation.Ownership.CLEANED);
            assertThat(fixture.wires).hasValue(before + 2);
            assertThat(fixture.deletePaths).contains("/" + fixture.target.bucket() + "/" + row.identity().objectKey());
            assertThat(fixture.jdbc.queryForObject("select cleaned_job_id from file_storage_write_obligation where id=?",
                    Long.class, row.identity().obligationId())).isEqualTo(job.jobId());
        } finally {
            scheduler.shutdown();
        }
    }

    private static void invalidJobsDoNotReachStorage(ManagedStorageApplicationPostgresTest.Fixture fixture) {
        var row = returnedObject(fixture, Execution.from(fixture.user));
        var lock = fixture.app.getBean(RetentionExecutionLock.class);
        var contributor = orphanContributor(fixture, physical(fixture, lock),
                operation -> { throw new AssertionError("Invalid Job reached storage"); });
        var jobs = fixture.app.getBean(AsyncJobRepository.class);
        var cancelled = job(fixture, ExecutionScope.APP);
        var current = jobs.findById(cancelled.tenantId(), cancelled.sourceAppId(), cancelled.jobId()).orElseThrow();
        long version = current.versionNo();
        current.requestCancellation(Instant.now());
        assertThat(jobs.updateIfVersionMatches(current, version)).isTrue();
        var stale = job(fixture, ExecutionScope.APP);
        current = jobs.findById(stale.tenantId(), stale.sourceAppId(), stale.jobId()).orElseThrow();
        version = current.versionNo();
        current.markRunning(Instant.now());
        assertThat(jobs.updateIfVersionMatches(current, version)).isTrue();
        var expired = job(fixture, ExecutionScope.APP);
        fixture.jdbc.update("update async_job set timeout_at=now() - interval '1 second' where job_id=?", expired.jobId());
        for (var invalid : List.of(cancelled, stale, expired)) {
            var result = run(fixture, invalid, contributor, lock, new DataRetentionProperties());
            assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
            assertThat(result.errorMessage()).isEqualTo("DATA_RETENTION_TARGET_FAILED");
        }
        assertThat(fixture.writes.find(row.identity()).ownership()).isEqualTo(StorageWriteObligation.Ownership.UNADOPTED);
        var retry = orphanContributor(fixture, physical(fixture, lock),
                operation -> delete(fixture, row, operation));
        assertThat(run(fixture, job(fixture, ExecutionScope.APP), retry, lock, new DataRetentionProperties()).outcome())
                .isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
    }

    private static void missingStartCannotAuthorizeStorage(ManagedStorageApplicationPostgresTest.Fixture fixture) {
        var row = returnedObject(fixture, Execution.from(fixture.user));
        var clock = fixture.app.getBean(Clock.class);
        var jobId = RetentionJobFixture.running(fixture.jdbc, clock, ExecutionScope.APP, fixture.user.appId());
        var job = fixture.app.getBean(AsyncJobRepository.class)
                .findById(fixture.user.tenantId(), fixture.user.appId(), jobId).orElseThrow();
        assertThat(job.startedAt()).isNull();
        var lock = fixture.app.getBean(RetentionExecutionLock.class);
        var denial = new AtomicReference<CredentialException>();
        var contributor = orphanContributor(fixture, physical(fixture, lock), operation -> {
            assertThat(operation.cleanup().inheritedLocks()).isNull();
            try {
                delete(fixture, row, operation);
            } catch (CredentialException rejected) {
                denial.set(rejected);
                throw rejected;
            }
        });
        int before = fixture.wires.get();
        var result = run(fixture, job, contributor, lock, new DataRetentionProperties());
        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.errorMessage()).isEqualTo("DATA_RETENTION_TARGET_FAILED");
        assertThat(denial.get()).hasMessageContaining(DENIED);
        assertThat(fixture.wires).hasValue(before);
        assertThat(fixture.writes.find(row.identity()).ownership()).isEqualTo(StorageWriteObligation.Ownership.CLEANUP_CLAIMED);
        var retry = job(fixture, ExecutionScope.APP);
        var admitted = orphanContributor(fixture, physical(fixture, lock), operation -> delete(fixture, row, operation));
        assertThat(run(fixture, retry, admitted, lock, new DataRetentionProperties()).outcome())
                .isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
        assertThat(fixture.wires).hasValue(before + 1);
        var completed = fixture.writes.find(row.identity());
        assertThat(completed.ownership()).isEqualTo(StorageWriteObligation.Ownership.CLEANED);
        assertThat(completed.cleanupJobId()).isEqualTo(jobId);
        assertThat(fixture.jdbc.queryForObject("select cleaned_job_id from file_storage_write_obligation where id=?",
                Long.class, row.identity().obligationId())).isEqualTo(retry.jobId());
    }

    private static void expiryDuringCallbackDeniesBeforeWire(ManagedStorageApplicationPostgresTest.Fixture fixture) {
        var row = returnedObject(fixture, Execution.from(fixture.user));
        var job = job(fixture, ExecutionScope.APP);
        var lock = fixture.app.getBean(RetentionExecutionLock.class);
        var budget = new DataRetentionProperties();
        budget.setMaxRuntime(Duration.ofSeconds(2));
        var entered = new AtomicReference<Instant>();
        var contributor = orphanContributor(fixture, physical(fixture, lock), operation -> {
            var clock = fixture.app.getBean(Clock.class);
            var proof = TransactionalRetentionPhysicalCleanupGuard.requireProof(operation.cleanup().inheritedLocks(),
                    job.jobId(), fixture.user.tenantId(), fixture.user.appId(), fixture.user.appId(), TARGET,
                    row.identity().fileId(), clock.instant());
            var lease = fixture.managed.authorize(execution(fixture, operation, job.jobId()), operation, row.target());
            entered.set(proof.deadline());
            try {
                Thread.sleep(Duration.between(clock.instant(), proof.deadline()).plusMillis(25));
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(failure);
            }
            assertThatThrownBy(() -> lease.withAws((key, secret, token, deadline) -> fixture.wire(row.target(), row, "DELETE")))
                    .hasMessageContaining(DENIED);
            throw new IllegalStateException("fixture left the expired object pending");
        });
        int before = fixture.wires.get();
        assertThat(run(fixture, job, contributor, lock, budget).outcome()).isEqualTo(AsyncJobResultOutcome.RESCHEDULE);
        assertThat(entered.get()).isNotNull();
        assertThat(fixture.wires).hasValue(before);
        assertThat(fixture.writes.find(row.identity()).ownership()).isEqualTo(StorageWriteObligation.Ownership.CLEANUP_CLAIMED);
        assertThat(run(fixture, job(fixture, ExecutionScope.APP), orphanContributor(fixture, physical(fixture, lock),
                operation -> delete(fixture, row, operation)), lock, new DataRetentionProperties()).outcome())
                .isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
        var saved = fixture.writes.find(row.identity());
        assertThat(saved.ownership()).isEqualTo(StorageWriteObligation.Ownership.CLEANED);
        assertThat(saved.cleanupJobId()).isEqualTo(job.jobId());
    }

    private static void crossAppTombstoneUsesBothHoldLocks(ManagedStorageApplicationPostgresTest.Fixture fixture) throws Exception {
        Long tenant = fixture.user.tenantId();
        Long deletingApp = fixture.user.appId();
        Long originalApp = 811L;
        PlatformSchemaFixture.seedScope(fixture.jdbc.getDataSource(), originalApp, tenant);
        fixture.jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at) values(811001,?,?,'ACTIVE',now(),now(),now())",
                tenant, originalApp);
        var originalActor = Execution.system(tenant, originalApp, "fixture-original-file-write");
        var row = returnedObject(fixture, originalActor);
        var id = row.identity();
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var asset = asset(fixture, row, now);
        var lastBinding = new FileBinding(id.bindingId(), tenant, deletingApp, id.fileId(), id.bizType(), id.bizId(),
                id.bizRole(), FileVisibility.INTERNAL, 0, FileActorType.SYS_USER, fixture.user.actor().actorId(),
                now, null, null, null, null, null);
        fixture.tx.executeWithoutResult(status -> fixture.writes.adopt(id, originalActor, () -> {
            fixture.files.saveAsset(asset);
            fixture.files.saveBinding(lastBinding);
            fixture.files.saveBinding(lastBinding.unbind(FileActorType.SYS_USER, fixture.user.actor().actorId(), null, now));
            fixture.files.saveAssetForObjectDeletion(asset.delete(now), deletingApp);
        }));
        var originalOperator = fixture.app.getBean(IamAuthenticationService.class).createSecurityContext(
                fixture.user.actor().actorId(), tenant, fixture.app.getBean(AppContextResolver.class).requireAppContext(originalApp));
        var holds = fixture.app.getBean(RetentionHoldService.class);
        var realLock = fixture.app.getBean(RetentionExecutionLock.class);
        var contributor = tombstoneContributor(fixture, physical(fixture, realLock), operation -> {
            assertThat(operation.cleanup().tombstone()).isTrue();
            delete(fixture, row, operation);
        });
        int before = fixture.wires.get();
        var currentHold = holds.create(fixture.user, new CreateRetentionHoldCommand(deletingApp, tenant, TARGET, id.fileId(), "current", null));
        assertPending(fixture, id, run(fixture, job(fixture, ExecutionScope.APP), contributor, realLock, new DataRetentionProperties()));
        holds.release(fixture.user, currentHold.id());
        var originalHold = holds.create(originalOperator, new CreateRetentionHoldCommand(originalApp, tenant, TARGET, id.fileId(), "original", null));
        assertPending(fixture, id, run(fixture, job(fixture, ExecutionScope.APP), contributor, realLock, new DataRetentionProperties()));
        holds.release(originalOperator, originalHold.id());

        var originalLocked = new CountDownLatch(1);
        var forwardTrying = new CountDownLatch(1);
        var reverseChecked = new CountDownLatch(1);
        var releaseOriginal = new CountDownLatch(1);
        var checkedLock = mock(RetentionExecutionLock.class, delegatesTo(realLock));
        doAnswer(call -> {
            forwardTrying.countDown();
            await(reverseChecked);
            return realLock.tryLockResource(tenant, originalApp, TARGET);
        }).when(checkedLock).tryLockResource(tenant, originalApp, TARGET);
        var reverse = CompletableFuture.runAsync(() -> fixture.tx.executeWithoutResult(status -> {
            realLock.lockResource(tenant, originalApp, TARGET);
            originalLocked.countDown();
            await(forwardTrying);
            assertThat(realLock.tryLockResource(tenant, deletingApp, TARGET)).isFalse();
            reverseChecked.countDown();
            await(releaseOriginal);
        }));
        try {
            await(originalLocked);
            var blocked = tombstoneContributor(fixture, physical(fixture, checkedLock),
                    operation -> { throw new AssertionError("Contended original Hold scope reached storage"); });
            assertPending(fixture, id, run(fixture, job(fixture, ExecutionScope.APP), blocked, checkedLock, new DataRetentionProperties()));
            verify(checkedLock).lockResource(tenant, deletingApp, TARGET);
            verify(checkedLock).tryLockResource(tenant, originalApp, TARGET);
        } finally {
            releaseOriginal.countDown();
            reverse.get(5, TimeUnit.SECONDS);
        }
        assertThat(fixture.wires).hasValue(before);
        var retry = job(fixture, ExecutionScope.APP);
        var successful = tombstoneContributor(fixture, physical(fixture, realLock), operation -> {
            var actual = execution(fixture, operation, retry.jobId());
            fixture.managed.authorize(actual, operation, row.target()).withAws((key, secret, token, deadline) -> {
                assertHeld(fixture, retry.jobId(), deletingApp, originalApp);
                return fixture.wire(row.target(), row, "DELETE");
            });
        });
        assertThat(run(fixture, retry, successful, realLock, new DataRetentionProperties()).outcome())
                .isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
        assertThat(fixture.wires).hasValue(before + 1);
        assertThat(fixture.jdbc.queryForObject("select object_deletion_job_id from file_asset where id=?", Long.class, id.fileId()))
                .isEqualTo(retry.jobId());
    }

    private static void assertPending(ManagedStorageApplicationPostgresTest.Fixture fixture, StorageWriteObligation.Identity id,
            AsyncJobResult result) {
        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
        assertThat(result.resultPayload()).containsEntry("deletedCount", 0L);
        assertThat(fixture.app.getBean(FileObjectDeletionRepository.class).isPending(id.ownerTenantId(), fixture.user.appId(), id.fileId()))
                .isTrue();
    }

    private static FileAsset asset(ManagedStorageApplicationPostgresTest.Fixture fixture, StorageWriteObligation row, Instant now) {
        var id = row.identity();
        return FileAsset.availableDirect(id.fileId(), id.ownerTenantId(), id.fileCode(), "source.txt", "text/plain", "txt",
                3L, fixture.checksum, "MINIO", row.target().bucket(), id.objectKey(), null, FileSensitivityLevel.RESTRICTED,
                FileActorType.SYSTEM, null, now);
    }

    private static StorageWriteObligation returnedObject(ManagedStorageApplicationPostgresTest.Fixture fixture, Execution actor) {
        var row = fixture.reserve(actor, fixture.target);
        var dispatch = new StorageWriteObligation.Dispatch(row.identity(), row.target(), row.dispatchToken());
        fixture.writes.requireWriteDispatch(dispatch, actor);
        fixture.writes.returned(dispatch);
        return row;
    }

    private static AsyncJob job(ManagedStorageApplicationPostgresTest.Fixture fixture, ExecutionScope scope) {
        var jobs = fixture.app.getBean(AsyncJobRepository.class);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var job = AsyncJob.create(fixture.user.tenantId(), scope == ExecutionScope.APP ? fixture.user.appId() : null,
                fixture.ids.incrementAndGet(), AsyncJobRequester.system(), DataRetentionAsyncJobHandler.JOB_TYPE,
                "RETENTION", "cleanup", Map.of("dryRun", false, "targetCodes", List.of(TARGET)), 3, null,
                AsyncJobTriggerMode.THREAD, 0, Duration.ofMinutes(5), "storage-retention-fixture", now, scope);
        jobs.insert(job);
        return jobs.claimById(job.jobId(), now).orElseThrow();
    }

    private static StorageCredentialExecution.InheritedRetention execution(ManagedStorageApplicationPostgresTest.Fixture fixture,
            FileStorageOperation operation, Long jobId) {
        var app = fixture.app.getBean(AppContextResolver.class).requireAppContext(operation.execution().sourceAppId());
        return new StorageCredentialExecution.InheritedRetention(SecurityContext.systemExecution(fixture.user.tenantContext(), app,
                "retention-coordinator-fixture", "retention-job:" + jobId));
    }

    private static void delete(ManagedStorageApplicationPostgresTest.Fixture fixture, StorageWriteObligation row, FileStorageOperation operation) {
        fixture.managed.authorize(execution(fixture, operation, operation.cleanup().actualJobId()), operation, row.target())
                .withAws((key, secret, token, deadline) -> fixture.wire(row.target(), row, "DELETE"));
    }

    private static RetentionPhysicalCleanupGuard physical(ManagedStorageApplicationPostgresTest.Fixture fixture, RetentionExecutionLock lock) {
        return new TransactionalRetentionPhysicalCleanupGuard(lock, fixture.app.getBean(RetentionHoldLookup.class),
                fixture.app.getBean(Clock.class), fixture.app.getBean(PlatformTransactionManager.class));
    }

    private static RetentionCleanupContributor orphanContributor(ManagedStorageApplicationPostgresTest.Fixture fixture,
            RetentionPhysicalCleanupGuard guard, Consumer<FileStorageOperation> delete) {
        return new StorageWriteObligationRetentionContributor(owner(fixture, controlledProvider(delete)), guard);
    }

    private static RetentionCleanupContributor tombstoneContributor(ManagedStorageApplicationPostgresTest.Fixture fixture,
            RetentionPhysicalCleanupGuard guard, Consumer<FileStorageOperation> delete) {
        var provider = controlledProvider(delete);
        return new FileObjectDeletionRetentionContributor(fixture.app.getBean(FileObjectDeletionRepository.class), fixture.files,
                provider, fixture.app.getBean(PlatformTransactionManager.class), guard, owner(fixture, provider));
    }

    private static FileStorageOwner owner(ManagedStorageApplicationPostgresTest.Fixture fixture, ObjectStoragePort provider) {
        return new FileStorageOwner(fixture.writes, fixture.files, provider, mock(StorageTargetAdmission.class),
                fixture.ids::incrementAndGet, fixture.app.getBean(PlatformTransactionManager.class));
    }

    private static ObjectStoragePort controlledProvider(Consumer<FileStorageOperation> delete) {
        var provider = mock(ObjectStoragePort.class);
        doAnswer(call -> {
            FileStorageOperation operation = call.getArgument(0);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(operation.identity().objectKey()).isEqualTo(call.getArgument(1));
            delete.accept(operation);
            return null;
        }).when(provider).deleteObject(any(FileStorageOperation.class), any());
        return provider;
    }

    private static void assertHeld(ManagedStorageApplicationPostgresTest.Fixture fixture, Long jobId, Long... apps) {
        assertThatThrownBy(() -> fixture.jdbc.queryForList("select job_id from async_job where job_id=? for update nowait", Long.class, jobId))
                .hasStackTraceContaining("could not obtain lock on row in relation");
        var real = fixture.app.getBean(RetentionExecutionLock.class);
        for (Long app : apps) fixture.tx.executeWithoutResult(status ->
                assertThat(real.tryLockResource(fixture.user.tenantId(), app, TARGET)).isFalse());
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(failure);
        }
    }

    private static AsyncJobResult run(ManagedStorageApplicationPostgresTest.Fixture fixture, AsyncJob job,
            RetentionCleanupContributor contributor, RetentionExecutionLock lock, DataRetentionProperties properties) {
        var app = fixture.app;
        var coordinator = new RetentionCleanupCoordinator(new RetentionPolicyRegistry(List.of(contributor), properties),
                app.getBean(RetentionTenantProvider.class), app.getBean(RetentionAppProvider.class),
                app.getBean(RetentionHoldLookup.class), app.getBeanProvider(RetentionReferenceGuard.class).orderedStream().toList(),
                properties, app.getBean(Clock.class), app.getBean(PlatformTransactionManager.class), app.getBean(DataRetentionMetrics.class),
                lock, app.getBean(RetentionScanProgressStore.class));
        return new DataRetentionAsyncJobHandler(coordinator).handle(job);
    }
}
