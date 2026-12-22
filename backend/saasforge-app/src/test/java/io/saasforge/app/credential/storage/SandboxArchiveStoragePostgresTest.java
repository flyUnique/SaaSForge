package io.saasforge.app.credential.storage;

import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.sandbox.application.PersistentSandboxProviderEffectRecorder;
import io.saasforge.sandbox.application.SandboxResolvedRoute;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.port.SandboxInlineInputAdmission;
import io.saasforge.sandbox.port.SandboxInlineInputOrigin;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.file.application.FileCodeGenerator;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.application.FileStorageOwner;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalArtifactBindingPolicyRegistry;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.StorageTargetAdmission;
import io.saasforge.sandbox.adapter.file.FileSandboxArtifactAdapter;
import io.saasforge.sandbox.adapter.file.SandboxInternalArtifactBindingPolicy;
import io.saasforge.sandbox.application.CreateSandboxCommand;
import io.saasforge.sandbox.application.DefaultSandboxGateway;
import io.saasforge.sandbox.application.RequestSandboxTerminateCommand;
import io.saasforge.sandbox.application.SandboxAsyncJobSubmitter;
import io.saasforge.sandbox.application.SandboxOperationCommand;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxOperationFactory;
import io.saasforge.sandbox.application.SandboxQueryService;
import io.saasforge.sandbox.application.SandboxRouteResolver;
import io.saasforge.sandbox.application.SandboxOperationResultCodec;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.application.execution.DefaultSandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.ExecuteSandboxProcessCommand;
import io.saasforge.sandbox.application.execution.SandboxExecutionAuthority;
import io.saasforge.sandbox.application.execution.SandboxExecutionResult;
import io.saasforge.sandbox.application.execution.SandboxInlineInputArtifact;
import io.saasforge.sandbox.application.execution.SandboxProcessSpec;
import io.saasforge.sandbox.application.execution.SandboxSystemActorPolicy;
import io.saasforge.sandbox.config.SandboxRuntimeProperties;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationOrigin;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.runtime.SandboxProcessStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxArtifactArchiveWitness;
import io.saasforge.sandbox.port.SandboxArtifactInputRequest;
import io.saasforge.sandbox.port.SandboxArtifactReference;
import io.saasforge.sandbox.port.SandboxArtifactStagingRequest;
import io.saasforge.sandbox.port.SandboxInlineInputWitness;
import io.saasforge.sandbox.port.SandboxArtifactOutputRequest;
import io.saasforge.sandbox.port.SandboxArtifactSource;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxEventRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxOperationResultRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.port.SandboxWorkspaceArtifactRepository;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxExecutionPolicy;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileStatRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessWaitRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.security.AppContextResolver;
import io.minio.GetObjectArgs;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class SandboxArchiveStoragePostgresTest {
    @Test
    void archivesAnExactPersistedSandboxReadAndReusesTheSameReference() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            try (var app = ManagedStorageApplicationPostgresTest.storageApp(database);
                 var fixture = new ManagedStorageApplicationPostgresTest.Fixture(app);
                 var minio = new OwnedMinioFixture(true)) {
                var scheduler = new ThreadPoolTaskScheduler();
                scheduler.initialize();
                try (var storage = fixture.managed.createObjectStorage(scheduler)) {
                    String key = "sandbox-output";
                    var target = new Target(fixture.ids.incrementAndGet(), "MINIO", minio.bucket(), minio.endpoint(), "us-east-1", "us-east-1");
                    fixture.writes.registerTarget(target, Execution.platform(fixture.user.tenantId(), key));
                    var root = fixture.credentials.create(fixture.user, new CreateCredentialCommand(CredentialScope.global(), key, "Sandbox MinIO",
                            new CredentialMaterial.AwsAccessKey(minio.access(), minio.secret(), null, null), null));
                    fixture.managed.bind(fixture.user, target.revisionId(), root.id());
                    var apps = app.getBean(AppContextResolver.class);
                    var transactions = app.getBean(PlatformTransactionManager.class);
                    var putPause = new AtomicReference<PutPause>();
                    var controlledStorage = mock(ObjectStoragePort.class, delegatesTo(storage));
                    doAnswer(call -> {
                        var operation = call.getArgument(0, FileStorageOperation.class);
                        var request = call.getArgument(1, PutObjectRequest.class);
                        var pause = putPause.getAndSet(null);
                        storage.putObject(operation, pause == null ? request : pause.wrap(request));
                        return null;
                    }).when(controlledStorage).putObject(any(FileStorageOperation.class), any(PutObjectRequest.class));
                    var service = fixture.fileService(controlledStorage, new AtomicReference<>(target));
                    var owner = new FileStorageOwner(fixture.writes, fixture.files, controlledStorage, new StorageTargetAdmission() {
                        @Override public Target currentTarget(Execution execution) { return target; }
                        @Override public void requireReservation(Execution execution, Target selected) { assertThat(selected).isEqualTo(target); }
                    }, fixture.ids::incrementAndGet, transactions);
                    var afterAdoptionCommit = new AtomicReference<Runnable>();
                    var fileRows = mock(FileRepository.class, delegatesTo(fixture.files));
                    doAnswer(call -> {
                        fixture.files.saveBinding(call.getArgument(0));
                        var action = afterAdoptionCommit.getAndSet(null);
                        if (action != null) {
                            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                                @Override public void afterCommit() { action.run(); }
                            });
                        }
                        return null;
                    }).when(fileRows).saveBinding(any());
                    var internal = new InternalArtifactApplicationService(fileRows, controlledStorage, fixture.ids::incrementAndGet,
                            app.getBean(FileCodeGenerator.class), app.getBean(Clock.class), new FileProperties(),
                            new InternalArtifactBindingPolicyRegistry(List.of(new SandboxInternalArtifactBindingPolicy())),
                            apps, List.of(), owner);
                    var instances = app.getBean(SandboxInstanceRepository.class);
                    var failPublication = new AtomicReference<RuntimeException>();
                    var workspaceRows = app.getBean(SandboxWorkspaceArtifactRepository.class);
                    var workspace = mock(SandboxWorkspaceArtifactRepository.class, delegatesTo(workspaceRows));
                    doAnswer(call -> {
                        var failure = failPublication.getAndSet(null);
                        if (failure != null) throw failure;
                        workspaceRows.insert(call.getArgument(0));
                        return null;
                    }).when(workspace).insert(any());
                    var adapter = new FileSandboxArtifactAdapter(internal, service, workspace,
                            fixture.ids::incrementAndGet, app.getBean(Clock.class), apps);
                    var scope = new SandboxRuntimeScope(fixture.user.tenantId(), fixture.user.appId());
                    var source = acceptedOutput(fixture, scope, instances, key);
                    var sandbox = source.instance();
                    var path = source.path();
                    var bytes = source.bytes();
                    var digest = source.digest();
                    var witness = source.witness();
                    var wrongSource = new SandboxArtifactArchiveWitness(fixture.user, sandbox.fencingToken(), witness.deadline(),
                            witness.statOperationId(), List.of(witness.terminalOperationId()));
                    assertThatThrownBy(() -> adapter.archiveOutput(scope, output(sandbox, path, bytes, digest, key, wrongSource)))
                            .hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
                    var request = output(sandbox, path, bytes, digest, key, witness);
                    var original = adapter.archiveOutput(scope, request);
                    assertThat(adapter.archiveOutput(scope, request)).isEqualTo(original);
                    var otherApp = fixture.installFileParseProofApp(apps);
                    var otherScope = new SandboxRuntimeScope(scope.tenantId(), otherApp.appId());
                    assertThatThrownBy(() -> adapter.archiveOutput(otherScope, request))
                            .hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
                    fixture.tx.executeWithoutResult(status -> {
                        var current = instances.findByIdForUpdate(scope, sandbox.id()).orElseThrow();
                        long version = current.versionNo();
                        current.transitionTo(SandboxInstanceStatus.TERMINATING, Instant.now(), current.fencingToken());
                        assertThat(instances.updateIfVersionMatches(current, version)).isTrue();
                    });
                    assertThatThrownBy(() -> adapter.archiveOutput(scope, request)).hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
                    assertThat(fixture.jdbc.queryForObject("""
                            select count(*) from sandbox_workspace_artifact where tenant_id=? and source_app_id=? and sandbox_id=?
                            """, Long.class, scope.tenantId(), scope.sourceAppId(), sandbox.id())).isOne();
                    assertThat(fixture.jdbc.queryForObject("""
                            select count(*) from file_storage_write_obligation where tenant_id=? and source_app_id=? and file_code=?
                                and wire_result='RETURNED' and ownership='ADOPTED'
                            """, Long.class, scope.tenantId(), scope.sourceAppId(), original.fileCode())).isOne();
                    assertThat(fixture.jdbc.queryForObject("""
                            select count(*) from credential_use_log where source_app_id=? and execution_tenant_id=?
                                and execution_reference=? and actor_type='SYS_USER' and actor_id=?
                            """, Long.class, scope.sourceAppId(), scope.tenantId(), "sandbox-operation:" + witness.terminalOperationId(),
                            fixture.user.actor().actorId())).isPositive();
                    var objectKey = fixture.jdbc.queryForObject("""
                            select object_key from file_storage_write_obligation where tenant_id=? and source_app_id=? and file_code=?
                            """, String.class, scope.tenantId(), scope.sourceAppId(), original.fileCode());
                    try (var reader = MinioClient.builder().endpoint(minio.endpoint()).region("us-east-1")
                            .credentials(minio.access(), minio.secret()).build();
                         var stored = reader.getObject(GetObjectArgs.builder().bucket(minio.bucket()).object(objectKey).build())) {
                        assertThat(stored.readAllBytes()).containsExactly(bytes);
                        assertThat(reader.listObjects(ListObjectsArgs.builder().bucket(minio.bucket()).includeVersions(true)
                                .recursive(true).build())).hasSize(1);
                    }
                    var raced = acceptedOutput(fixture, scope, instances, "sandbox-output-termination-race");
                    var fresh = new TransactionTemplate(transactions);
                    fresh.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                    var workspaceRowsAtFileCommit = new AtomicReference<Long>();
                    afterAdoptionCommit.set(() -> fresh.executeWithoutResult(status -> {
                        workspaceRowsAtFileCommit.set(fixture.jdbc.queryForObject("""
                                select count(*) from sandbox_workspace_artifact where tenant_id=? and source_app_id=? and sandbox_id=?
                                """, Long.class, scope.tenantId(), scope.sourceAppId(), raced.instance().id()));
                        var current = instances.findByIdForUpdate(scope, raced.instance().id()).orElseThrow();
                        assertThat(current.status()).isEqualTo(SandboxInstanceStatus.RUNNING);
                        long version = current.versionNo();
                        current.transitionTo(SandboxInstanceStatus.TERMINATING, Instant.now(), current.fencingToken());
                        assertThat(instances.updateIfVersionMatches(current, version)).isTrue();
                    }));
                    var racedRequest = output(raced.instance(), raced.path(), raced.bytes(), raced.digest(),
                            "sandbox-output-termination-race", raced.witness());
                    var racedReference = adapter.archiveOutput(scope, racedRequest);
                    assertThat(workspaceRowsAtFileCommit).hasValue(1L);
                    assertThatThrownBy(() -> adapter.archiveOutput(scope, racedRequest)).hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
                    assertThat(fixture.jdbc.queryForObject("""
                            select count(*) from sandbox_workspace_artifact a
                            join file_storage_write_obligation w on w.tenant_id=a.tenant_id and w.source_app_id=a.source_app_id
                                and w.file_code=a.file_code
                            where a.tenant_id=? and a.source_app_id=? and a.sandbox_id=? and a.id=?
                                and w.wire_result='RETURNED' and w.ownership='ADOPTED'
                            """, Long.class, scope.tenantId(), scope.sourceAppId(), raced.instance().id(), racedReference.artifactId())).isOne();
                    verifyTerminatedFacadeRecovery(fixture, scope, instances, adapter, failPublication, true);
                    verifyTerminatedFacadeRecovery(fixture, scope, instances, adapter, failPublication, false);
                    try (var reader = MinioClient.builder().endpoint(minio.endpoint()).region("us-east-1")
                            .credentials(minio.access(), minio.secret()).build()) {
                        assertThat(reader.listObjects(ListObjectsArgs.builder().bucket(minio.bucket()).includeVersions(true)
                                .recursive(true).build())).hasSize(4);
                    }
                    verifyInlineStaging(fixture, scope, otherScope, instances, adapter, putPause, InlineRace.CONCURRENT_PUT);
                    verifyInlineStaging(fixture, scope, otherScope, instances, adapter, putPause, InlineRace.REVOKE_AFTER_READ);
                    verifyInlineStaging(fixture, scope, otherScope, instances, adapter, putPause, InlineRace.FENCE_AFTER_READ);
                    verifyInlineStaging(fixture, scope, otherScope, instances, adapter, putPause, InlineRace.REVOKE_BEFORE_DISPATCH);
                    try (var reader = MinioClient.builder().endpoint(minio.endpoint()).region("us-east-1")
                            .credentials(minio.access(), minio.secret()).build()) {
                        assertThat(reader.listObjects(ListObjectsArgs.builder().bucket(minio.bucket()).includeVersions(true)
                                .recursive(true).build())).hasSize(8);
                    }
                } finally {
                    scheduler.shutdown();
                }
            }
        }
    }

    private enum InlineRace { CONCURRENT_PUT, REVOKE_AFTER_READ, FENCE_AFTER_READ, REVOKE_BEFORE_DISPATCH }

    private record PutPause(CountDownLatch admitted, CountDownLatch release) {
        PutObjectRequest wrap(PutObjectRequest request) {
            var input = new FilterInputStream(request.inputStream()) {
                private boolean paused;

                @Override
                public int read() throws IOException {
                    pause();
                    return super.read();
                }

                @Override
                public int read(byte[] bytes, int offset, int length) throws IOException {
                    pause();
                    return super.read(bytes, offset, length);
                }

                private void pause() {
                    if (paused) return;
                    paused = true;
                    admitted.countDown();
                    try {
                        assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(interrupted);
                    }
                }
            };
            return new PutObjectRequest(request.fileCode(), request.objectKey(), request.contentType(),
                    request.sizeBytes(), request.checksumSha256(), input);
        }
    }

    private static void verifyInlineStaging(ManagedStorageApplicationPostgresTest.Fixture fixture,
            SandboxRuntimeScope scope, SandboxRuntimeScope otherScope, SandboxInstanceRepository instances,
            FileSandboxArtifactAdapter adapter, AtomicReference<PutPause> putPause, InlineRace race) throws Exception {
        String key = "sandbox-managed-inline-" + race.name().toLowerCase(java.util.Locale.ROOT);
        var app = fixture.app;
        var clock = app.getBean(Clock.class);
        var mapper = app.getBean(ObjectMapper.class);
        var requests = new SandboxProviderRequestCodec(mapper);
        var results = new SandboxOperationResultCodec(mapper);
        var operations = app.getBean(SandboxOperationRepository.class);
        var records = app.getBean(SandboxOperationResultRepository.class);
        var processes = app.getBean(SandboxProcessRepository.class);
        var submitter = mock(SandboxAsyncJobSubmitter.class);
        var operationFactory = new SandboxOperationFactory(fixture.ids::incrementAndGet, requests, clock);
        var query = new SandboxQueryService(instances, records, results);
        var inlineAdmission = app.getBean(SandboxInlineInputAdmission.class);
        var routes = mock(SandboxRouteResolver.class);
        String routeDigest = "sha256:" + "a".repeat(64);
        when(routes.resolve(any(CreateSandboxCommand.class))).thenReturn(new SandboxResolvedRoute(
                1L, "template", 1, routeDigest, 1L, "profile", 1, routeDigest,
                Duration.ofMinutes(3), 1L, "route", 1, "opensandbox", "1", routeDigest, "{}"));
        var real = new DefaultSandboxGateway(routes, operationFactory, instances, processes, operations,
                app.getBean(SandboxEventRepository.class), query, submitter, clock, inlineAdmission);
        var gateway = mock(SandboxGateway.class, delegatesTo(real));
        var path = new SandboxWorkspacePath("workspace/input.txt");
        byte[] bytes = "controlled inline input".getBytes(StandardCharsets.UTF_8);
        String digest = SandboxContentDigests.sha256(bytes);
        var process = new SandboxProcessSpec("python", List.of("worker.py"), new SandboxWorkspacePath("workspace"),
                Map.of(), new SandboxProcessLimits(1, 1024 * 1024, 1024, Duration.ofSeconds(30)));
        var sessions = app.getBean(RefreshSessionService.class);
        var client = "sandbox-inline-race-" + race.ordinal();
        var viewer = fixture.user.withSessionId(sessions.create(new CreateRefreshSessionCommand(fixture.user,
                RefreshClientType.ADMIN_WEB, client, SessionAuthenticationOrigin.nativeAuthentication())).sessionId());
        Runnable revokeViewer = () -> assertThat(sessions.revokeByPrincipal(scope.tenantId(), viewer.actor().actorType(),
                viewer.actor().actorId(), RefreshClientType.ADMIN_WEB, client, "inline-input-fixture")).isOne();

        var sandboxId = new AtomicReference<Long>();
        var waitId = new AtomicReference<Long>();
        doAnswer(call -> fixture.tx.execute(status -> {
            var command = call.getArgument(0, CreateSandboxCommand.class);
            var creation = real.createForInlineExecution(command);
            if (!creation.created()) return creation;
            var instance = instances.findByIdForUpdate(scope, creation.sandbox().sandboxId()).orElseThrow();
            sandboxId.set(instance.id());
            long version = instance.versionNo();
            var now = clock.instant();
            instance.protectProviderBinding("application/json", "{\"fixture\":true}", routeDigest, now, "fixture", instance.fencingToken());
            instance.acceptProviderInstanceReference("controlled-sandbox", instance.fencingToken(), now);
            instance.transitionTo(SandboxInstanceStatus.PROVISIONING, now, instance.fencingToken());
            instance.transitionTo(SandboxInstanceStatus.RUNNING, now, instance.fencingToken());
            assertThat(instances.updateIfVersionMatches(instance, version)).isTrue();
            var create = operations.findByIdempotencyKey(scope, instance.id(), command.idempotencyKey()).orElseThrow();
            acceptFixtureOperation(fixture, operations, records, results, create, new SandboxProviderResultPayload.Empty());
            if (race == InlineRace.CONCURRENT_PUT) {
                var provider = instance.providerInstanceReference().orElseThrow();
                long processId = fixture.ids.incrementAndGet();
                var start = completed(fixture, instance, SandboxOperationType.PROCESS_START, key + ":process-start",
                        requests.encode(SandboxOperationType.PROCESS_START, new SandboxProcessStartRequest(provider, processId,
                                process.executable(), process.args(), process.cwd(), process.environmentLiterals(), process.limits(), false)),
                        operations, records, results, new SandboxProviderProcessView(processId, "fixture-process", "RUNNING"));
                var wait = completed(fixture, instance, SandboxOperationType.PROCESS_WAIT, key + ":process-wait",
                        requests.encode(SandboxOperationType.PROCESS_WAIT, new SandboxProcessWaitRequest(provider, processId,
                                new SandboxProviderProcessReference("fixture-process"), Duration.ofSeconds(20))),
                        operations, records, results, new SandboxProviderProcessView(processId, "fixture-process", "EXITED", 0));
                waitId.set(wait.id());
                processes.insert(SandboxProcess.reconstitute(processId, scope, instance.id(), start.id(), instance.providerBindingDigest(),
                        "fixture-process", SandboxProcessStatus.EXITED, 0, now, now, 1L));
            }
            return new SandboxGateway.InlineExecutionCreation(query.inspect(scope, instance.id()), true);
        })).when(gateway).createForInlineExecution(any());

        var writes = new AtomicInteger();
        var providerCalls = new AtomicInteger();
        var writeOperationId = new AtomicReference<Long>();
        doAnswer(call -> {
            var command = call.getArgument(0, SandboxOperationCommand.class);
            var input = call.getArgument(1, io.saasforge.sandbox.port.SandboxInlineInputWrite.class);
            var view = fixture.tx.execute(status -> real.writeInlineInput(command, input));
            writes.incrementAndGet();
            writeOperationId.set(view.operationId());
            var write = (SandboxFileWriteRequest) command.request();
            assertThat(write.path()).isEqualTo(path);
            assertThat(write.bytes()).containsExactly(bytes);
            var operation = operations.findById(scope, view.operationId()).orElseThrow();
            var origin = SandboxInlineInputOrigin.parse(operation.origin());
            assertThat(origin.sessionId()).isEqualTo(viewer.sessionId());
            assertThat(origin.createOperationId()).isEqualTo(input.witness().creationOperationId());
            assertThat(origin.artifactId()).isEqualTo(input.artifact().artifactId());
            assertThat(origin.fence()).isEqualTo(input.witness().fence());
            fixture.tx.executeWithoutResult(status -> {
                var pending = operations.findByIdForUpdate(scope, view.operationId()).orElseThrow();
                long version = pending.versionNo();
                pending.markInFlight(clock.instant(), pending.fencingToken());
                assertThat(operations.updateIfVersionMatches(pending, version)).isTrue();
            });
            var recorder = new PersistentSandboxProviderEffectRecorder(operations, scope, view.operationId(), clock, null, inlineAdmission);
            if (race == InlineRace.REVOKE_BEFORE_DISPATCH) revokeViewer.run();
            recorder.advance(0, SandboxProviderEffectPhase.DATA_PLANE_PENDING, routeDigest);
            providerCalls.incrementAndGet();
            fixture.tx.executeWithoutResult(status -> acceptFixtureOperation(fixture, operations, records, results,
                    operations.findByIdForUpdate(scope, view.operationId()).orElseThrow(), new SandboxProviderResultPayload.Empty()));
            return view;
        }).when(gateway).writeInlineInput(any(), any());
        doAnswer(call -> fixture.tx.execute(status -> real.operate(call.getArgument(0)))).when(gateway).operate(any());

        var stage = new AtomicReference<SandboxArtifactStagingRequest>();
        var adopted = new AtomicReference<SandboxArtifactReference>();
        var artifacts = mock(io.saasforge.sandbox.port.SandboxArtifactPort.class, delegatesTo(adapter));
        doAnswer(call -> {
            var request = call.getArgument(1, SandboxArtifactStagingRequest.class);
            stage.set(request);
            var result = adapter.stageInput(call.getArgument(0), request);
            adopted.set(result);
            return result;
        }).when(artifacts).stageInput(any(), any());
        doAnswer(call -> {
            var source = adapter.authorizeInput(call.getArgument(0), call.getArgument(1));
            return new SandboxArtifactSource() {
                @Override public java.io.InputStream openStream() throws IOException { return source.openStream(); }
                @Override public long sizeBytes() { return source.sizeBytes(); }
                @Override public String digest() { return source.digest(); }
                @Override public void close() throws IOException {
                    source.close();
                    if (race == InlineRace.REVOKE_AFTER_READ) revokeViewer.run();
                    if (race == InlineRace.FENCE_AFTER_READ) rotateSandboxFence(fixture, instances, scope, sandboxId.get(), clock);
                }
            };
        }).when(artifacts).authorizeInput(any(), any());
        doAnswer(call -> {
            var command = call.getArgument(0, RequestSandboxTerminateCommand.class);
            return fixture.tx.execute(status -> {
                real.requestTerminate(command);
                var termination = operations.findByIdempotencyKey(scope, sandboxId.get(), command.idempotencyKey()).orElseThrow();
                acceptTermination(instances, operations, termination, clock);
                return query.inspect(scope, sandboxId.get());
            });
        }).when(gateway).requestTerminate(any());
        var properties = new SandboxRuntimeProperties();
        properties.getExecution().setPollInterval(Duration.ofMillis(1));
        var facade = new DefaultSandboxExecutionFacade(gateway, instances, operations, processes, artifacts,
                mock(SandboxSystemActorPolicy.class), properties, clock);
        doAnswer(call -> {
            var command = call.getArgument(0, io.saasforge.sandbox.application.StartSandboxProcessCommand.class);
            var original = stage.get();
            var reference = adopted.get();
            assertThat(adapter.stageInput(scope, original)).isEqualTo(reference);
            var withoutWitness = new SandboxArtifactStagingRequest(original.sandboxId(), original.role(), original.workspacePath(),
                    original.filename(), original.contentType(), original.sizeBytes(), original.digest(), original.source(), original.idempotencyKey());
            assertThatThrownBy(() -> adapter.stageInput(scope, withoutWitness))
                    .hasMessage("Managed Sandbox input requires the original accepted CREATE");
            assertThatThrownBy(() -> adapter.stageInput(otherScope, original)).hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
            var witness = original.witness();
            var otherSession = fixture.session();
            var wrongViewer = new SandboxInlineInputWitness(otherSession, witness.creation(), witness.inputs(), witness.timeout(),
                    witness.creationOperationId(), witness.fence(), witness.deadline());
            var read = new SandboxArtifactInputRequest(sandboxId.get(), reference, path, "REQUEST", wrongViewer);
            assertThatThrownBy(() -> adapter.authorizeInput(scope, read)).hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
            return fixture.tx.execute(status -> real.startProcess(command));
        }).when(gateway).startProcess(any());

        var command = new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.User(viewer), "SANDBOX", key,
                "template", 1, "profile", 1, "route", 1, process,
                List.of(new SandboxInlineInputArtifact(path, bytes, digest, "input.txt", "text/plain", "REQUEST")),
                Set.of(), Duration.ofSeconds(30), key);
        if (race == InlineRace.CONCURRENT_PUT) {
            var pause = new PutPause(new CountDownLatch(1), new CountDownLatch(1));
            putPause.set(pause);
            try (var executor = Executors.newSingleThreadExecutor()) {
                var owner = executor.submit(() -> facade.executeAndWait(command));
                try {
                    assertThat(pause.admitted().await(8, TimeUnit.SECONDS)).isTrue();
                    assertThat(fixture.jdbc.queryForObject("""
                            select count(*) from file_storage_write_obligation where tenant_id=? and source_app_id=? and idempotency_key=?
                                and wire_started_at is not null and wire_result='NONE'
                            """, Long.class, scope.tenantId(), scope.sourceAppId(), stage.get().idempotencyKey())).isOne();
                    var observer = facade.executeAndWait(command);
                    assertThat(observer.status()).isEqualTo(SandboxExecutionResult.Status.UNKNOWN);
                    assertThat(observer.sandboxId()).isEqualTo(sandboxId.get());
                    assertThat(operations.findByIdempotencyKey(scope, sandboxId.get(), key + ":sandbox-terminate")).isEmpty();
                } finally {
                    pause.release().countDown();
                }
                var result = owner.get(10, TimeUnit.SECONDS);
                assertThat(result.status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
                assertThat(result.operationId()).isEqualTo(waitId.get());
            }
            assertThat(writes).hasValue(1);
            assertThat(providerCalls).hasValue(1);
        } else {
            assertThatThrownBy(() -> facade.executeAndWait(command)).hasMessageContaining("inline input authority is unavailable");
            assertThat(providerCalls).hasValue(0);
            if (race == InlineRace.REVOKE_BEFORE_DISPATCH) {
                assertThat(writes).hasValue(1);
                assertThat(operations.findById(scope, writeOperationId.get()).orElseThrow().providerEffect().phase())
                        .isEqualTo(SandboxProviderEffectPhase.NOT_STARTED);
            } else {
                assertThat(writes).hasValue(0);
                assertThat(operations.findByIdempotencyKey(scope, sandboxId.get(),
                        key + ":file-write:" + path.value() + ":file-write:" + path.value() + ":0")).isEmpty();
            }
        }
        var reference = adopted.get();
        assertThat(fixture.jdbc.queryForObject("""
                select count(*) from sandbox_workspace_artifact a
                join file_storage_write_obligation w on w.tenant_id=a.tenant_id and w.source_app_id=a.source_app_id
                    and w.file_code=a.file_code
                where a.tenant_id=? and a.source_app_id=? and a.sandbox_id=? and a.id=? and a.role='INPUT'
                    and a.operation_id=? and a.digest=? and w.size_bytes=? and w.checksum_sha256=?
                    and w.wire_result='RETURNED' and w.ownership='ADOPTED'
                """, Long.class, scope.tenantId(), scope.sourceAppId(), sandboxId.get(), reference.artifactId(),
                stage.get().witness().creationOperationId(), digest, bytes.length, digest.substring("sha256:".length()))).isOne();
        assertThat(fixture.jdbc.queryForObject("""
                select count(*) from credential_use_log where source_app_id=? and execution_tenant_id=?
                    and execution_reference=? and actor_type='SYS_USER' and actor_id=? and admission_phase='DISPATCH_ADMITTED'
                """, Long.class, scope.sourceAppId(), scope.tenantId(), "sandbox-input:" + sandboxId.get(),
                viewer.actor().actorId())).isEqualTo(2);
    }

    private static void acceptFixtureOperation(ManagedStorageApplicationPostgresTest.Fixture fixture,
            SandboxOperationRepository operations, SandboxOperationResultRepository records, SandboxOperationResultCodec codec,
            SandboxOperation operation, SandboxProviderResultPayload result) {
        long version = operation.versionNo();
        var now = fixture.app.getBean(Clock.class).instant();
        if (operation.status() == SandboxOperationStatus.PENDING) operation.markInFlight(now, operation.fencingToken());
        operation.complete(now, operation.fencingToken());
        assertThat(operations.updateIfVersionMatches(operation, version)).isTrue();
        records.insertIfAbsent(codec.record(operation, result, now));
    }

    private static void rotateSandboxFence(ManagedStorageApplicationPostgresTest.Fixture fixture, SandboxInstanceRepository instances,
            SandboxRuntimeScope scope, Long sandboxId, Clock clock) {
        fixture.tx.executeWithoutResult(status -> {
            var instance = instances.findByIdForUpdate(scope, sandboxId).orElseThrow();
            long version = instance.versionNo();
            var now = clock.instant();
            instance.transitionTo(SandboxInstanceStatus.PAUSING, now, instance.fencingToken());
            instance.transitionTo(SandboxInstanceStatus.PAUSED, now, instance.fencingToken());
            instance.transitionTo(SandboxInstanceStatus.RESUMING, now, instance.fencingToken());
            instance.transitionTo(SandboxInstanceStatus.RUNNING, now, instance.fencingToken());
            assertThat(instances.updateIfVersionMatches(instance, version)).isTrue();
        });
    }

    private static void verifyTerminatedFacadeRecovery(ManagedStorageApplicationPostgresTest.Fixture fixture,
            SandboxRuntimeScope scope, SandboxInstanceRepository instances, FileSandboxArtifactAdapter adapter,
            AtomicReference<RuntimeException> failPublication, boolean recoverInOriginalInvocation) {
        String key = recoverInOriginalInvocation ? "sandbox-output-live-publication-recovery" : "sandbox-output-publication-recovery";
        var source = acceptedOutput(fixture, scope, instances, key);
        var app = fixture.app;
        var clock = app.getBean(Clock.class);
        var mapper = app.getBean(ObjectMapper.class);
        var requests = new SandboxProviderRequestCodec(mapper);
        var results = new SandboxOperationResultCodec(mapper);
        var operations = app.getBean(SandboxOperationRepository.class);
        var records = app.getBean(SandboxOperationResultRepository.class);
        var processes = app.getBean(SandboxProcessRepository.class);
        var submitter = mock(SandboxAsyncJobSubmitter.class);
        var sandbox = source.instance();
        var operationFactory = new SandboxOperationFactory(fixture.ids::incrementAndGet, requests, clock);
        var query = new SandboxQueryService(instances, records, results);
        var real = new DefaultSandboxGateway(mock(SandboxRouteResolver.class), operationFactory, instances,
                processes, operations, app.getBean(SandboxEventRepository.class), query, submitter, clock);
        var gateway = mock(SandboxGateway.class, delegatesTo(real));
        var provider = sandbox.providerInstanceReference().orElseThrow();
        long processId = fixture.ids.incrementAndGet();
        var process = new SandboxProcessSpec("python", List.of("worker.py"), new SandboxWorkspacePath("workspace"),
                Map.of(), new SandboxProcessLimits(1, 1024 * 1024, 1024, Duration.ofSeconds(30)));
        completed(fixture, sandbox, SandboxOperationType.SANDBOX_CREATE, key + ":sandbox-create", "{}",
                operations, records, results, new SandboxProviderResultPayload.Empty());
        var start = completed(fixture, sandbox, SandboxOperationType.PROCESS_START, key + ":process-start",
                requests.encode(SandboxOperationType.PROCESS_START, new SandboxProcessStartRequest(provider, processId,
                        process.executable(), process.args(), process.cwd(), process.environmentLiterals(), process.limits(), false)),
                operations, records, results, new SandboxProviderProcessView(processId, "fixture-process", "RUNNING"));
        var wait = completed(fixture, sandbox, SandboxOperationType.PROCESS_WAIT, key + ":process-wait",
                requests.encode(SandboxOperationType.PROCESS_WAIT, new SandboxProcessWaitRequest(provider, processId,
                        new SandboxProviderProcessReference("fixture-process"), Duration.ofSeconds(20))),
                operations, records, results, new SandboxProviderProcessView(processId, "fixture-process", "EXITED", 0));
        var now = clock.instant();
        processes.insert(SandboxProcess.reconstitute(processId, scope, sandbox.id(), start.id(), sandbox.providerBindingDigest(),
                "fixture-process", SandboxProcessStatus.EXITED, 0, now, now, 1L));

        doAnswer(call -> {
            var command = call.getArgument(0, CreateSandboxCommand.class);
            return fixture.tx.execute(status -> {
                instances.reserveCreation(new SandboxInstanceRepository.SandboxCreationIdentity(scope, command.idempotencyKey(),
                        operationFactory.creationRequestDigest(command), sandbox.id(), command.actor().actorType(),
                        command.actor().actorId(), command.actor().executionReference(), clock.instant()));
                return real.create(command);
            });
        }).when(gateway).create(any());
        var facadeTime = new AtomicReference<Instant>();
        var facadeClock = mock(Clock.class);
        when(facadeClock.instant()).thenAnswer(call -> {
            var override = facadeTime.get();
            return override == null ? clock.instant() : override;
        });
        var observedPending = new AtomicReference<Long>();
        var facadeOperations = mock(SandboxOperationRepository.class, delegatesTo(operations));
        doAnswer(call -> {
            var result = operations.findById(call.getArgument(0), call.getArgument(1));
            result.filter(operation -> !recoverInOriginalInvocation && operation.operationType() == SandboxOperationType.SANDBOX_KILL
                    && operation.status() == SandboxOperationStatus.PENDING).ifPresent(operation -> {
                observedPending.set(operation.id());
                fixture.tx.executeWithoutResult(status -> acceptTermination(instances, operations, operation, clock));
            });
            return result;
        }).when(facadeOperations).findById(any(), any());
        doAnswer(call -> {
            var command = call.getArgument(0, RequestSandboxTerminateCommand.class);
            var requested = fixture.tx.execute(status -> {
                real.requestTerminate(command);
                if (recoverInOriginalInvocation) {
                    var termination = operations.findByIdempotencyKey(scope, sandbox.id(), command.idempotencyKey()).orElseThrow();
                    acceptTermination(instances, operations, termination, clock);
                }
                return query.inspect(scope, sandbox.id());
            });
            if (!recoverInOriginalInvocation) facadeTime.set(clock.instant().plusSeconds(31));
            return requested;
        }).when(gateway).requestTerminate(any());

        var properties = new SandboxRuntimeProperties();
        properties.getExecution().setPollInterval(Duration.ofMillis(1));
        var facade = new DefaultSandboxExecutionFacade(gateway, instances, facadeOperations, processes, adapter,
                mock(SandboxSystemActorPolicy.class), properties, facadeClock);
        var command = new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.User(fixture.user),
                sandbox.ownerType(), sandbox.ownerRef(), sandbox.templateCode(), sandbox.templateVersion(),
                sandbox.profileCode(), sandbox.profileVersion(), "route", 1, process, List.of(), Set.of(source.path().value()),
                Duration.ofSeconds(30), key);
        if (recoverInOriginalInvocation) {
            failPublication.set(new TransientDataAccessResourceException("fixture workspace publication rolled back"));
            var recovered = facade.executeAndWait(command);
            assertThat(recovered.status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
            assertThat(recovered.operationId()).isEqualTo(wait.id());
            assertThat(recovered.artifacts()).singleElement().satisfies(artifact ->
                    assertThat(fixture.jdbc.queryForObject("""
                            select count(*) from sandbox_workspace_artifact a
                            join file_storage_write_obligation w on w.tenant_id=a.tenant_id and w.source_app_id=a.source_app_id
                                and w.file_code=a.file_code
                            where a.tenant_id=? and a.source_app_id=? and a.sandbox_id=? and a.id=?
                                and w.wire_result='RETURNED' and w.ownership='ADOPTED'
                            """, Long.class, scope.tenantId(), scope.sourceAppId(), sandbox.id(), artifact.artifactId())).isOne());
            var terminal = operations.findByIdempotencyKey(scope, sandbox.id(), key + ":sandbox-terminate").orElseThrow();
            assertThat(terminal.origin().reason()).isEqualTo("EXECUTION_COMPLETE");
            assertThat(terminal.status()).isEqualTo(SandboxOperationStatus.SUCCEEDED);
            verify(submitter).submit(any());
            verifyNoMoreInteractions(submitter);
            return;
        }
        failPublication.set(new IllegalStateException("fixture workspace publication failed"));
        assertThatThrownBy(() -> facade.executeAndWait(command)).hasMessage("fixture workspace publication failed");
        assertThat(instances.findById(scope, sandbox.id()).orElseThrow().status()).isEqualTo(SandboxInstanceStatus.TERMINATING);
        var termination = operations.findByIdempotencyKey(scope, sandbox.id(), key + ":sandbox-terminate").orElseThrow();
        assertThat(termination.status()).isEqualTo(SandboxOperationStatus.PENDING);
        String originalFileCode = fixture.jdbc.queryForObject("""
                select file_code from file_storage_write_obligation where tenant_id=? and source_app_id=?
                    and idempotency_key=? and wire_result='RETURNED' and ownership='UNADOPTED'
                """, String.class, scope.tenantId(), scope.sourceAppId(), key + ":archive-output:" + source.path().value());
        assertThat(fixture.jdbc.queryForObject("""
                select count(*) from sandbox_workspace_artifact where tenant_id=? and source_app_id=? and sandbox_id=?
                """, Long.class, scope.tenantId(), scope.sourceAppId(), sandbox.id())).isZero();
        assertThat(fixture.jdbc.queryForObject("select count(*) from file_asset where tenant_id=? and file_code=?",
                Long.class, scope.tenantId(), originalFileCode)).isZero();
        var recovered = facade.executeAndWait(command);
        assertThat(recovered.status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
        assertThat(observedPending).hasValue(termination.id());
        assertThat(instances.findById(scope, sandbox.id()).orElseThrow().status()).isEqualTo(SandboxInstanceStatus.TERMINATED);
        assertThat(recovered.operationId()).isEqualTo(wait.id());
        assertThat(recovered.artifacts()).singleElement().satisfies(artifact -> assertThat(artifact.fileCode()).isEqualTo(originalFileCode));
        assertThat(recovered.safeOutput()).containsEntry("outputs", Map.of(source.path().value(), new String(source.bytes(), StandardCharsets.UTF_8)));
        assertThat(facade.executeAndWait(command)).isEqualTo(recovered);
        var changed = new ExecuteSandboxProcessCommand(command.authority(), command.ownerType(), command.ownerRef(),
                command.templateCode(), command.templateVersion(), command.profileCode(), command.profileVersion(),
                command.providerRouteCode(), command.providerRouteVersion(), process, List.of(), Set.of("workspace/other.txt"),
                command.waitTimeout(), key);
        assertThatThrownBy(() -> facade.executeAndWait(changed)).hasMessageContaining("different request digest");
        assertThatThrownBy(() -> adapter.recoverConfirmedOutput(scope,
                output(sandbox, source.path(), source.bytes(), source.digest(), key, source.witness()), termination.id()))
                .hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
        verify(submitter).submit(any());
        verifyNoMoreInteractions(submitter);
    }

    private static void acceptTermination(SandboxInstanceRepository instances, SandboxOperationRepository operations,
            SandboxOperation termination, Clock clock) {
        var current = instances.findByIdForUpdate(termination.scope(), termination.sandboxId()).orElseThrow();
        assertThat(current.status()).isEqualTo(SandboxInstanceStatus.TERMINATING);
        var operation = operations.findByIdForUpdate(termination.scope(), termination.id()).orElseThrow();
        long operationVersion = operation.versionNo();
        operation.markInFlight(clock.instant(), operation.fencingToken());
        operation.complete(clock.instant(), operation.fencingToken());
        assertThat(operations.updateIfVersionMatches(operation, operationVersion)).isTrue();
        long instanceVersion = current.versionNo();
        current.transitionTo(SandboxInstanceStatus.TERMINATED, clock.instant(), current.fencingToken());
        assertThat(instances.updateIfVersionMatches(current, instanceVersion)).isTrue();
    }

    private record AcceptedOutput(SandboxInstance instance, SandboxWorkspacePath path, byte[] bytes, String digest,
                                  SandboxArtifactArchiveWitness witness) { }

    private static AcceptedOutput acceptedOutput(ManagedStorageApplicationPostgresTest.Fixture fixture, SandboxRuntimeScope scope,
            SandboxInstanceRepository instances, String key) {
        Instant now = Instant.now();
        String sampleDigest = "sha256:" + "a".repeat(64);
        var sandbox = SandboxInstance.requested(fixture.ids.incrementAndGet(), scope, "template", 1, sampleDigest,
                "profile", 1, sampleDigest, "opensandbox", "1", sampleDigest, now.plusSeconds(180), now);
        sandbox.protectProviderBinding("application/json", "{\"fixture\":true}", sampleDigest, now, "fixture", sandbox.fencingToken());
        sandbox.acceptProviderInstanceReference("controlled-sandbox", sandbox.fencingToken(), now);
        sandbox.transitionTo(SandboxInstanceStatus.PROVISIONING, now, sandbox.fencingToken());
        sandbox.transitionTo(SandboxInstanceStatus.RUNNING, now, sandbox.fencingToken());
        instances.insert(sandbox);
        var path = new SandboxWorkspacePath("workspace/out.txt");
        byte[] bytes = "controlled sandbox output".getBytes(StandardCharsets.UTF_8);
        String digest = SandboxContentDigests.sha256(bytes);
        var provider = sandbox.providerInstanceReference().orElseThrow();
        var mapper = fixture.app.getBean(ObjectMapper.class);
        var requests = new SandboxProviderRequestCodec(mapper);
        var results = new SandboxOperationResultCodec(mapper);
        var operations = fixture.app.getBean(SandboxOperationRepository.class);
        var records = fixture.app.getBean(SandboxOperationResultRepository.class);
        var stat = completed(fixture, sandbox, SandboxOperationType.FILE_STAT, key + ":output-read:" + path.value() + ":file-stat:" + path.value(),
                requests.encode(SandboxOperationType.FILE_STAT, new SandboxFileStatRequest(provider, path)), operations, records,
                results, new SandboxFileStat(path, false, bytes.length, digest));
        int split = 10;
        byte[] first = Arrays.copyOfRange(bytes, 0, split);
        byte[] last = Arrays.copyOfRange(bytes, split, bytes.length);
        String readKey = key + ":output-read:" + path.value() + ":file-read:" + path.value();
        var firstRead = completed(fixture, sandbox, SandboxOperationType.FILE_READ, readKey + ":0",
                requests.encode(SandboxOperationType.FILE_READ, new SandboxFileReadRequest(provider, path, 0, bytes.length)),
                operations, records, results, new SandboxFileReadResult(first, 0, false, SandboxContentDigests.sha256(first)));
        var lastRead = completed(fixture, sandbox, SandboxOperationType.FILE_READ, readKey + ":1",
                requests.encode(SandboxOperationType.FILE_READ, new SandboxFileReadRequest(provider, path, split, last.length)),
                operations, records, results, new SandboxFileReadResult(last, split, true, SandboxContentDigests.sha256(last)));
        var witness = new SandboxArtifactArchiveWitness(fixture.user, sandbox.fencingToken(), now.plusSeconds(90),
                stat.id(), List.of(firstRead.id(), lastRead.id()));
        return new AcceptedOutput(sandbox, path, bytes, digest, witness);
    }

    private static SandboxArtifactOutputRequest output(SandboxInstance sandbox, SandboxWorkspacePath path, byte[] bytes,
            String digest, String key, SandboxArtifactArchiveWitness witness) {
        return new SandboxArtifactOutputRequest(sandbox.id(), witness.terminalOperationId(), "OUTPUT", path,
                "out.txt", "application/octet-stream", bytes.length, digest, new SandboxArtifactSource() {
                    @Override public ByteArrayInputStream openStream() { return new ByteArrayInputStream(bytes); }
                    @Override public long sizeBytes() { return bytes.length; }
                    @Override public String digest() { return digest; }
                    @Override public void close() { }
                }, key + ":archive-output:" + path.value(), witness);
    }

    private static SandboxOperation completed(ManagedStorageApplicationPostgresTest.Fixture fixture, SandboxInstance sandbox,
            SandboxOperationType type, String key, String request, SandboxOperationRepository operations,
            SandboxOperationResultRepository records, SandboxOperationResultCodec codec, SandboxProviderResultPayload result) {
        Instant now = Instant.now();
        var operation = SandboxOperation.pending(fixture.ids.incrementAndGet(), sandbox.scope(), sandbox.id(), type,
                SandboxContentDigests.sha256(request.getBytes(StandardCharsets.UTF_8)), key, now);
        operation.recordOrigin(new SandboxOperationOrigin("SYS_USER", fixture.user.actor().actorId(), null, type.name()));
        operation.markInFlight(now, operation.fencingToken());
        operation.complete(now, operation.fencingToken());
        fixture.tx.executeWithoutResult(status -> {
            operations.insert(operation, request);
            records.insertIfAbsent(codec.record(operation, result, now));
        });
        return operation;
    }
}
