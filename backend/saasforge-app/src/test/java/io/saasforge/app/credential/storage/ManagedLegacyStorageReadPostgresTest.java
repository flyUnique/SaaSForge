package io.saasforge.app.credential.storage;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.app.credential.upgrade.StorageCredentialAdoptionFactory;
import io.saasforge.app.credential.upgrade.VerifiedStorageAdoptionFixture;
import io.saasforge.app.testing.PostgresLockBarrier;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.esign.adapter.file.FileModuleEsignFilePort;
import io.saasforge.esign.adapter.messaging.EsignPrepareFlowJobHandler;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.port.EsignPrepareStorageProof;
import io.saasforge.esign.port.EsignProviderExecution.JobClaim;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.file.adapter.retention.InternalFileUploadRetentionContributor;
import io.saasforge.file.application.CreateFileAccessUrlCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileCodeGenerator;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.FileStorageOwner;
import io.saasforge.file.application.ReadAppSharedFileContentCommand;
import io.saasforge.file.application.ReadFileContentForAccessCommand;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.LegacyStorageReadPin;
import io.saasforge.file.port.LegacyStorageReadPins;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.StorageTargetAdmission;
import io.saasforge.retention.application.CreateRetentionHoldCommand;
import io.saasforge.retention.application.RetentionHoldService;
import io.saasforge.retention.application.RetentionHoldStatus;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionPhysicalCleanupGuard;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

class ManagedLegacyStorageReadPostgresTest {
    private static final long FILE = 91701L;
    private static final long BINDING = 91801L;
    private static final long REVISION = 91901L;
    private static final String CODE = "LEGACY-OWNED-ONE";
    private static final String BOUNDED_CODE = "LEGACY-OWNED-TWO";
    private static final String ESIGN_CODE = "LEGACY-OWNED-ESIGN";
    private static final String RAW_KEY = "predecessor//source+%2F.txt";
    private static final byte[] CONTENT = "historic bytes".getBytes(StandardCharsets.UTF_8);
    @TempDir Path directory;

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void normalFileReadUsesExactVerifiedPredecessorPinAndActualVault(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image); var minio = new OwnedMinioFixture()) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            VerifiedStorageAdoptionFixture.migrateBaseline(source);
            var jdbc = new JdbcTemplate(source);
            var endpoint = minio.endpoint().replace("127.0.0.1", "localhost");
            byte[] signingSource;
            try (var document = new org.apache.pdfbox.pdmodel.PDDocument(); var bytes = new java.io.ByteArrayOutputStream()) {
                document.addPage(new org.apache.pdfbox.pdmodel.PDPage());
                document.save(bytes);
                signingSource = bytes.toByteArray();
            }
            try (var oldSdk = MinioClient.builder().endpoint(endpoint).credentials(minio.access(), minio.secret()).build()) {
                for (String key : List.of(RAW_KEY, RAW_KEY + ".bounded")) {
                    oldSdk.putObject(PutObjectArgs.builder().bucket(minio.bucket()).object(key).contentType("text/plain")
                            .stream(new ByteArrayInputStream(CONTENT), (long) CONTENT.length, -1L).build());
                }
                oldSdk.putObject(PutObjectArgs.builder().bucket(minio.bucket()).object(RAW_KEY + ".pdf").contentType("application/pdf")
                        .stream(new ByteArrayInputStream(signingSource), (long) signingSource.length, -1L).build());
            }
            seedLegacyFile(jdbc, minio.bucket(), FILE, BINDING, CODE, RAW_KEY);
            seedLegacyFile(jdbc, minio.bucket(), FILE + 1, BINDING + 1, BOUNDED_CODE, RAW_KEY + ".bounded");
            seedLegacyFile(jdbc, minio.bucket(), FILE + 2, BINDING + 2, ESIGN_CODE, RAW_KEY + ".pdf");
            jdbc.update("""
                    update file_asset set original_filename='signed-source.pdf',content_type='application/pdf',extension='pdf',size_bytes=?
                    where id=?
                    """, signingSource.length, FILE + 2);
            PlatformSchemaFixture.seedScope(source, 12L, 1L);
            jdbc.update("""
                    insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                    values(91999,1,12,'ACTIVE',now(),now(),now())
                    """);
            seedAdditionalBinding(jdbc, 91830L, 1L, "OTHER");
            seedAdditionalBinding(jdbc, 91831L, 12L, "SOURCE");
            var attempt = VerifiedStorageAdoptionFixture.verify(source, directory.resolve("legacy.json"), """
                    {"targets":[{"revisionId":%d,"provider":"MINIO","bucket":"%s","endpoint":"%s","region":"us-east-1",
                        "platformTenantId":1,"current":true,"accessKeyEnv":"TEST_LEGACY_STORAGE_ACCESS_KEY",
                        "secretKeyEnv":"TEST_LEGACY_STORAGE_SECRET_KEY"},
                       {"revisionId":%d,"provider":"MINIO","bucket":"%s","endpoint":"%s","region":"us-east-1",
                        "boundedReadRegion":"us-east-1","platformTenantId":1,"current":false,
                        "accessKeyEnv":"TEST_LEGACY_STORAGE_ACCESS_KEY","secretKeyEnv":"TEST_LEGACY_STORAGE_SECRET_KEY"}],
                     "origins":[{"fileId":%d,"tenantId":1,"sourceAppId":1,"bindingId":%d,"targetRevisionId":%d},
                                {"fileId":%d,"tenantId":1,"sourceAppId":1,"bindingId":%d,"targetRevisionId":%d},
                                {"fileId":%d,"tenantId":1,"sourceAppId":1,"bindingId":%d,"targetRevisionId":%d}]}
                    """.formatted(REVISION, minio.bucket(), endpoint, REVISION + 1, minio.bucket(), endpoint,
                        FILE, BINDING, REVISION, FILE + 1, BINDING + 1, REVISION + 1, FILE + 2, BINDING + 2, REVISION),
                        minio.access(), minio.secret());
            assertThat(attempt).isPositive();
            assertThat(jdbc.queryForObject("select native_object_path from file_storage_legacy_pin where file_id=?", String.class, FILE))
                    .isEqualTo("/" + minio.bucket() + "/predecessor/source%2B%252F.txt");
            assertThat(new CredentialAdoptionReadiness(source).status(StorageCredentialPolicy.TYPE,
                    StorageCredentialAdoptionFactory.STAGE, false)).isEqualTo(CredentialAdoptionReadiness.Status.UNVERIFIED);

            var scheduler = new BeforeWireScheduler();
            scheduler.setRemoveOnCancelPolicy(true);
            scheduler.initialize();
            try (var app = new SpringApplicationBuilder(SaaSForgeApplication.class,
                    ManagedStorageApplicationPostgresTest.CustomerConfiguration.class, LegacyReadsFixtureConfiguration.class).web(WebApplicationType.SERVLET).run(
                        "--server.address=127.0.0.1", "--server.port=0",
                        "--spring.datasource.url=" + database.getJdbcUrl(),
                        "--spring.datasource.username=" + database.getUsername(),
                        "--spring.datasource.password=" + database.getPassword(),
                        "--spring.datasource.hikari.connection-init-sql=SET TIME ZONE 'Asia/Shanghai'",
                        "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                        "--saasforge.bootstrap.admin.enabled=true", "--saasforge.bootstrap.admin.execution-id=legacy-storage-read-fixture",
                        "--saasforge.bootstrap.admin.username=admin", "--saasforge.bootstrap.admin.password=Synthetic-Storage-Admin-Only",
                        "--saasforge.credential.keyring.active-version=" + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                        "--saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION + "=" + FileParseDeliveryAdoptionFixture.KEYRING_KEY,
                        "--saasforge.verification.code-secret=synthetic-test-verification-code-secret",
                        "--test.verified-storage-attempt=" + attempt);
                    var fixture = new ManagedStorageApplicationPostgresTest.Fixture(app);
                    var storage = fixture.managed.createObjectStorage(scheduler)) {
                assertThat(fixture.jdbc.queryForObject("show TimeZone", String.class)).isEqualTo("Asia/Shanghai");
                var read = read(fixture.user, CODE);
                var disabled = fixture.fileService(storage, new AtomicReference<>(fixture.target));
                assertThatThrownBy(() -> disabled.readContentForAccess(read)).hasMessage("Exact original storage obligation required");
                assertThat(app.getBeansOfType(FileStorageOwner.class)).isEmpty();
                var selected = app.getBean(PlatformStorageTargetManagement.class).select(fixture.user, fixture.target.revisionId(),
                        fixture.binding.id(), null, 0);
                assertThat(selected.currentRevisionId()).isEqualTo(fixture.target.revisionId().toString());

                var operation = new AtomicReference<FileStorageOperation>();
                var revokeRole = new AtomicBoolean();
                var mutateKey = new AtomicBoolean();
                var mutateOtherBinding = new AtomicBoolean();
                var observer = mock(ObjectStoragePort.class, delegatesTo(storage));
                doAnswer(call -> {
                    FileStorageOperation proof = call.getArgument(0);
                    operation.set(proof);
                    if (mutateKey.get()) jdbc.update("update file_asset set object_key=? where id=?", RAW_KEY.replace("//", "/"), FILE);
                    if (mutateOtherBinding.get()) jdbc.update("update file_binding set biz_role='DRIFTED_OTHER' where id=91830");
                    if (revokeRole.get()) {
                        fixture.tx.executeWithoutResult(status -> fixture.files.saveBinding(proof.validatedBinding().unbind(
                                FileActorType.SYS_USER, fixture.user.actor().actorId(), null, Instant.now())));
                    }
                    return storage.getObject(proof, call.getArgument(1));
                }).when(observer).getObject(any(FileStorageOperation.class), anyString());
                var owner = new FileStorageOwner(fixture.writes, fixture.files, observer, mock(StorageTargetAdmission.class),
                        fixture.ids::incrementAndGet, app.getBean(PlatformTransactionManager.class), app.getBean(LegacyStorageReadPins.class));
                var service = new FileApplicationService(fixture.files, observer, fixture.ids::incrementAndGet,
                        app.getBean(FileCodeGenerator.class), fixture.app.getBean(java.time.Clock.class), new FileProperties(), List.of(), owner);
                assertThat(service.readContentForAccess(read).bytes()).containsExactly(CONTENT);
                var proof = operation.get();
                assertThat(proof.legacyRead().pin().bindingId()).isEqualTo(BINDING);
                assertThat(proof.legacyRead().pin().sourceAppId()).isEqualTo(1L);
                assertThat(proof.legacyRead().pin().tenantId()).isEqualTo(1L);
                assertThat(proof.objectKey()).isEqualTo(RAW_KEY);
                assertThat(proof.target().endpoint()).isEqualTo(endpoint);
                assertThat(proof.dispatch()).isNull();
                assertThatThrownBy(proof::identity).hasMessage("Original storage obligation required");

                assertThat(service.readContentForAccessBounded(read(fixture.user, BOUNDED_CODE), CONTENT.length).bytes())
                        .containsExactly(CONTENT);
                assertThat(admitted(jdbc)).isEqualTo(2);
                assertThat(jdbc.queryForMap("""
                        select actor_type,actor_id,source_app_id,execution_tenant_id,execution_reference
                        from credential_use_log where consumer_id=? and admission_phase='DISPATCH_ADMITTED'
                        """, REVISION)).containsEntry("actor_type", "SYS_USER").containsEntry("actor_id", fixture.user.actor().actorId())
                        .containsEntry("source_app_id", 1L).containsEntry("execution_tenant_id", 1L)
                        .containsEntry("execution_reference", "file-storage:session:" + fixture.user.sessionId());
                assertThatThrownBy(() -> service.readContentForAccessBounded(read, CONTENT.length)).hasMessageContaining("managed MinIO");
                assertThatThrownBy(() -> storage.getObject(proof, RAW_KEY.replace("//", "/")))
                        .hasMessage("Exact scoped storage operation required");
                assertThatThrownBy(() -> service.createAccessUrl(new CreateFileAccessUrlCommand(fixture.user, CODE,
                        FileAccessAction.DOWNLOAD, "ORDER", "A-101"))).hasMessage("Exact predecessor read required");
                assertThatThrownBy(() -> service.directUpload(fixture.directCommand(fixture.user, "historic-request-" + FILE)))
                        .hasMessage("Verified predecessor fixture permits reads only");
                mutateKey.set(true);
                try {
                    assertThatThrownBy(() -> service.readContentForAccess(read)).hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
                } finally {
                    jdbc.update("update file_asset set object_key=? where id=?", RAW_KEY, FILE);
                    mutateKey.set(false);
                }
                mutateOtherBinding.set(true);
                try {
                    assertThatThrownBy(() -> service.readContentForAccess(read)).hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
                } finally {
                    jdbc.update("update file_binding set biz_role='OTHER' where id=91830");
                    mutateOtherBinding.set(false);
                }
                assertThat(fixture.jdbc.queryForObject("show TimeZone", String.class)).isEqualTo("Asia/Shanghai");
                assertThatThrownBy(() -> fixture.managed.authorize(new StorageCredentialExecution.Session(fixture.user), proof, fixture.target))
                        .hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
                var wrongRole = new ReadAppSharedFileContentCommand(fixture.user, 1L, BOUNDED_CODE, FileAccessAction.DOWNLOAD,
                        new ExpectedFileBinding("ORDER", "A-101", "OTHER"), Set.of("text/plain"));
                assertThatThrownBy(() -> service.readAppSharedContentForAccessBounded(wrongRole, CONTENT.length))
                        .hasMessageContaining("not bound to requested business object");
                var wrongOwner = new ReadAppSharedFileContentCommand(fixture.user, 72L, BOUNDED_CODE, FileAccessAction.DOWNLOAD,
                        new ExpectedFileBinding("ORDER", "A-101", "SOURCE"), Set.of("text/plain"));
                assertThatThrownBy(() -> service.readAppSharedContentForAccessBounded(wrongOwner, CONTENT.length))
                        .isInstanceOf(io.saasforge.file.application.FileNotFoundException.class);
                app.getBean(ManagedStorageApplicationPostgresTest.CustomerDirectory.class).enroll(12L, 1L, 99101L);
                var wrongApp = fixture.customerSession(12L, 1L, 99101L);
                assertThat(fixture.files.findBindingsByFileId(1L, 12L, FILE)).singleElement()
                        .satisfies(binding -> assertThat(binding.matchesRole("ORDER", "A-101", "SOURCE")).isTrue());
                assertThatThrownBy(() -> fixture.managed.authorize(new StorageCredentialExecution.Session(wrongApp), proof, proof.target()))
                        .hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
                assertBeforeOperationDenials(jdbc, fixture, service, operation, wrongApp);

                var credential = proof.legacyRead().pin().credentialId();
                fixture.credentials.changeStatus(fixture.user, CredentialScope.global(), credential, 0, CredentialStatus.DISABLED);
                assertThatThrownBy(() -> service.readContentForAccess(read)).hasMessage("CREDENTIAL_INACTIVE");
                fixture.credentials.changeStatus(fixture.user, CredentialScope.global(), credential, 1, CredentialStatus.ACTIVE);
                revokeRole.set(true);
                assertThatThrownBy(() -> service.readContentForAccess(read)).hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
                assertThat(operation.get().validatedBinding().bindingId()).isEqualTo(BINDING);
                assertThat(fixture.files.findBindingsByFileId(1L, 1L, FILE)).extracting(binding -> binding.bizRole()).containsExactly("OTHER");
                assertThat(admitted(jdbc)).isEqualTo(2);
                assertHoldChangesAcrossAdmission(jdbc, fixture, service, scheduler);
                revokeRole.set(false);
                assertOwnedEsignLegacyRead(jdbc, fixture, service, operation, signingSource);
                assertThat(fixture.wires).hasValue(0);
                assertThat(jdbc.queryForObject("select count(*) from file_storage_write_obligation", Long.class)).isZero();
            } finally {
                scheduler.shutdown();
            }
        }
    }

    private static void assertOwnedEsignLegacyRead(JdbcTemplate jdbc, ManagedStorageApplicationPostgresTest.Fixture fixture,
            FileApplicationService files, AtomicReference<FileStorageOperation> observed, byte[] source) {
        var adapter = new FileModuleEsignFilePort(files, fixture.files);
        var app = fixture.app.getBean(AppContextResolver.class).requireAppContext(1L);
        var clock = fixture.app.getBean(Clock.class);
        var jobs = fixture.app.getBean(AsyncJobRepository.class);
        Long flow = MybatisPlusIdGenerator.nextId();
        jdbc.update("""
                insert into esign_flow(id,tenant_id,source_app_id,provider,flow_no,biz_type,biz_id,source_file_code,
                    status,idempotency_key,expires_at,created_at,updated_at,version_no)
                values(?,1,1,'ESIGNBAO',?,'ORDER','A-101',?,'PREPARING',?,now()+interval '10 minutes',now(),now(),0)
                """, flow, "LEGACY-SIGN-" + flow, ESIGN_CODE, "legacy-sign:" + flow);
        String jobType = EsignPrepareFlowJobHandler.JOB_TYPE;
        var request = AsyncJob.create(1L, 1L, MybatisPlusIdGenerator.nextId(), jobType, "esign_flow", flow.toString(),
                Map.of("flowId", flow.toString()), 3, jobType + ":" + flow, AsyncJobTriggerMode.THREAD, 0,
                Duration.ofMinutes(2), "esign-legacy-source", clock.instant());
        var running = fixture.tx.execute(status -> {
            jobs.insert(request);
            return jobs.claimById(request.jobId(), clock.instant()).orElseThrow();
        });
        var context = SecurityContext.systemExecution(fixture.user.tenantContext(), app, "esign-legacy-source", "fixture");
        long before = admitted(jdbc);
        var claim = JobClaim.from(running);
        var stale = new JobClaim(1L, 1L, claim.jobId(), claim.attempt() + 1, claim.deadline());
        assertThatThrownBy(() -> adapter.openOwnedPreparationSource(context,
                new EsignPrepareStorageProof.FlowSource(stale, flow, 0, EsignProvider.ESIGNBAO, ESIGN_CODE, "ORDER", "A-101")))
                .hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
        assertThat(admitted(jdbc)).isEqualTo(before);
        assertThat(adapter.openOwnedPreparationSource(context,
                new EsignPrepareStorageProof.FlowSource(claim, flow, 0, EsignProvider.ESIGNBAO, ESIGN_CODE, "ORDER", "A-101"))
                .content()).isEqualTo(source);
        var proof = observed.get();
        assertThat(proof.legacyRead().pin().fileId()).isEqualTo(FILE + 2);
        assertThat(proof.systemProof()).isInstanceOf(EsignPrepareStorageProof.class);
        assertThat(admitted(jdbc)).isEqualTo(before + 1);
        assertThat(jdbc.queryForMap("""
                select actor_type,actor_id,source_app_id,execution_tenant_id,execution_reference from credential_use_log
                where consumer_id=? and admission_phase='DISPATCH_ADMITTED' and actor_type='SYSTEM'
                """, REVISION)).containsEntry("actor_type", "SYSTEM").containsEntry("actor_id", null)
                .containsEntry("source_app_id", 1L).containsEntry("execution_tenant_id", 1L)
                .containsEntry("execution_reference", ((EsignPrepareStorageProof) proof.systemProof()).reference());
    }

    private static void assertBeforeOperationDenials(JdbcTemplate jdbc, ManagedStorageApplicationPostgresTest.Fixture fixture,
            FileApplicationService service, AtomicReference<FileStorageOperation> operation, SecurityContext wrongApp) {
        var review = new SoftAssertions();
        operation.set(null);
        var before = useFacts(jdbc);
        review.assertThat(catchThrowable(() -> service.readContentForAccess(read(wrongApp, CODE))))
                .as("normal read by a real second App with a valid current binding").isInstanceOf(FileAccessDeniedException.class);
        review.assertThat(operation).hasValue(null);
        review.assertThat(useFacts(jdbc)).isEqualTo(before);

        operation.set(null);
        before = useFacts(jdbc);
        jdbc.update("update file_binding set biz_role='CHANGED_ORIGIN_ROLE' where id=?", BINDING);
        try {
            review.assertThat(catchThrowable(() -> service.readContentForAccess(read(fixture.user, CODE))))
                    .as("historical binding role drift before File proof").isInstanceOf(FileAccessDeniedException.class);
            review.assertThat(operation).hasValue(null);
            review.assertThat(useFacts(jdbc)).isEqualTo(before);
        } finally {
            jdbc.update("update file_binding set biz_role='SOURCE' where id=?", BINDING);
        }

        operation.set(null);
        before = useFacts(jdbc);
        Long originalActor = fixture.user.actor().actorId();
        fixture.tx.executeWithoutResult(status -> {
            jdbc.update("update file_asset set created_by_id=? where id=?", originalActor + 90, FILE);
            jdbc.update("update file_binding set bound_by_id=? where id=?", originalActor + 90, BINDING);
        });
        try {
            review.assertThat(catchThrowable(() -> service.readContentForAccess(read(fixture.user, CODE))))
                    .as("consistent-looking original actor drift before File proof").isInstanceOf(FileAccessDeniedException.class);
            review.assertThat(operation).hasValue(null);
            review.assertThat(useFacts(jdbc)).isEqualTo(before);
        } finally {
            fixture.tx.executeWithoutResult(status -> {
                jdbc.update("update file_asset set created_by_id=? where id=?", originalActor, FILE);
                jdbc.update("update file_binding set bound_by_id=? where id=?", originalActor, BINDING);
            });
        }
        operation.set(null);
        before = useFacts(jdbc);
        fixture.tx.executeWithoutResult(status -> {
            jdbc.update("update file_asset set created_at=created_at+interval '1 millisecond' where id=?", FILE);
            jdbc.update("update file_binding set bound_at=bound_at+interval '1 millisecond' where id=?", BINDING);
        });
        try {
            review.assertThat(catchThrowable(() -> service.readContentForAccess(read(fixture.user, CODE))))
                    .as("consistent-looking original creation time drift before File proof").isInstanceOf(FileAccessDeniedException.class);
            review.assertThat(operation).hasValue(null);
            review.assertThat(useFacts(jdbc)).isEqualTo(before);
        } finally {
            fixture.tx.executeWithoutResult(status -> {
                jdbc.update("update file_asset set created_at=created_at-interval '1 millisecond' where id=?", FILE);
                jdbc.update("update file_binding set bound_at=bound_at-interval '1 millisecond' where id=?", BINDING);
            });
        }
        review.assertAll();
    }

    private static void assertHoldChangesAcrossAdmission(JdbcTemplate jdbc,
            ManagedStorageApplicationPostgresTest.Fixture fixture, FileApplicationService service,
            BeforeWireScheduler scheduler) throws Exception {
        var pins = fixture.app.getBean(ObservedLegacyReadPins.class);
        var pin = pins.find(1L, FILE + 1, false).orElseThrow();
        var originalBindings = fixture.files.findBindingsByFileId(pin.tenantId(), pin.sourceAppId(), pin.fileId());
        var read = read(fixture.user, BOUNDED_CODE);
        var holds = fixture.app.getBean(RetentionHoldService.class);
        var physical = fixture.app.getBean(RetentionPhysicalCleanupGuard.class);
        var target = InternalFileUploadRetentionContributor.TARGET_CODE;
        var job = fixture.retentionJob();
        var cleanup = new RetentionCleanupContext(pin.tenantId(), pin.sourceAppId(), job.jobId(),
                job.startedAt(), job.startedAt(), false, RetentionResourceScope.APP);
        long dispatches = admitted(jdbc);
        long uses = useFacts(jdbc);
        var lockedLookups = new AtomicInteger();
        var finalSnapshot = new CountDownLatch(1);
        var proceedToRoot = new CountDownLatch(1);
        pins.afterLockedLookup.set(observed -> {
            assertThat(observed).isEqualTo(pin);
            // Material admission has already committed when final dispatch reaches its own lookup.
            if (lockedLookups.incrementAndGet() == 2) {
                finalSnapshot.countDown();
                await(proceedToRoot);
            }
        });

        try (var reader = Executors.newSingleThreadExecutor()) {
            var pending = reader.submit(() -> service.readContentForAccessBounded(read, CONTENT.length));
            try {
                await(finalSnapshot);
                var result = PostgresLockBarrier.duringWait(fixture.jdbc,
                        "select id from credential where id=" + pin.credentialId() + " for update",
                        () -> {
                            proceedToRoot.countDown();
                            return pending.get(15, TimeUnit.SECONDS);
                        },
                        () -> {
                            assertThat(admitted(jdbc)).isEqualTo(dispatches);
                            assertThat(useFacts(jdbc)).isEqualTo(uses + 1);
                            var hold = holds.create(fixture.user, new CreateRetentionHoldCommand(pin.sourceAppId(),
                                    pin.tenantId(), target, pin.fileId(), "controlled read boundary", null));
                            assertThat(hold.status()).isEqualTo(RetentionHoldStatus.ACTIVE);
                            assertFreshReadDeniedBySnapshot(jdbc, service, read, uses + 1);

                            scheduler.beforeWire.set(() -> {
                                assertThat(admitted(jdbc)).isEqualTo(dispatches + 1);
                                assertThat(jdbc.queryForMap("""
                                        select credential_id,binding_id,binding_generation,material_version,source_app_id,
                                            execution_tenant_id,actor_id
                                        from credential_use_log where consumer_id=? and admission_phase='DISPATCH_ADMITTED'
                                        order by id desc limit 1
                                        """, pin.target().revisionId()))
                                        .containsEntry("credential_id", pin.credentialId())
                                        .containsEntry("binding_id", pin.credentialBindingId())
                                        .containsEntry("binding_generation", pin.bindingGeneration())
                                        .containsEntry("material_version", pin.materialVersion())
                                        .containsEntry("source_app_id", pin.sourceAppId())
                                        .containsEntry("execution_tenant_id", pin.tenantId())
                                        .containsEntry("actor_id", fixture.user.actor().actorId());
                                assertThat(physical.executeIfNotHeld(cleanup, target, pin.fileId(), () -> {
                                    throw new AssertionError("active Hold allowed a physical cleanup callback");
                                })).isFalse();
                                assertThat(holds.release(fixture.user, hold.id()).status()).isEqualTo(RetentionHoldStatus.RELEASED);
                                assertFreshReadDeniedBySnapshot(jdbc, service, read, uses + 2);
                            });
                        });
                assertThat(result.bytes()).containsExactly(CONTENT);
                assertThat(scheduler.beforeWire).hasValue(null);
                assertThat(lockedLookups).hasValue(2);
                assertThat(admitted(jdbc)).isEqualTo(dispatches + 1);
                assertThat(useFacts(jdbc)).isEqualTo(uses + 2);
                assertThat(fixture.files.findBindingsByFileId(pin.tenantId(), pin.sourceAppId(), pin.fileId()))
                        .isEqualTo(originalBindings);
                assertThat(jdbc.queryForObject("select status from file_asset where id=?", String.class, pin.fileId()))
                        .isEqualTo("AVAILABLE");
            } finally {
                proceedToRoot.countDown();
                pins.afterLockedLookup.set(null);
                scheduler.beforeWire.set(null);
            }
        }
    }

    private static void assertFreshReadDeniedBySnapshot(JdbcTemplate jdbc, FileApplicationService service,
            ReadFileContentForAccessCommand read, long uses) {
        assertThatThrownBy(() -> service.readContentForAccessBounded(read, CONTENT.length))
                .isInstanceOf(FileAccessDeniedException.class).hasMessage("Predecessor source snapshot changed");
        assertThat(useFacts(jdbc)).isEqualTo(uses);
    }

    private static void await(CountDownLatch barrier) {
        try {
            assertThat(barrier.await(10, TimeUnit.SECONDS)).as("legacy read race barrier").isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    private static long useFacts(JdbcTemplate jdbc) {
        return jdbc.queryForObject("select count(*) from credential_use_log where consumer_id in (?,?)", Long.class, REVISION, REVISION + 1);
    }

    private static void seedAdditionalBinding(JdbcTemplate jdbc, long binding, long app, String role) {
        jdbc.update("""
                insert into file_binding(id,tenant_id,file_id,biz_type,biz_id,biz_role,visibility,sort_order,
                    bound_by_type,bound_by_id,bound_at,source_app_id)
                select ?,tenant_id,file_id,biz_type,biz_id,?,visibility,1,
                    bound_by_type,bound_by_id,bound_at+interval '1 second',? from file_binding where id=?
                """, binding, role, app, BINDING);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class LegacyReadsFixtureConfiguration {
        @Bean ObservedLegacyReadPins controlledVerifiedReadPins(JdbcTemplate jdbc, PlatformTransactionManager manager,
                @Value("${test.verified-storage-attempt}") Long attempt, ObjectProvider<ManagedStorageCredentials> credentials) {
            return new ObservedLegacyReadPins(new JdbcVerifiedLegacyStorageReadPins(jdbc, manager, attempt, credentials));
        }
    }

    private static final class ObservedLegacyReadPins implements LegacyStorageReadPins {
        private final LegacyStorageReadPins delegate;
        private final AtomicReference<Consumer<LegacyStorageReadPin>> afterLockedLookup = new AtomicReference<>();

        private ObservedLegacyReadPins(LegacyStorageReadPins delegate) {
            this.delegate = delegate;
        }

        @Override public Optional<LegacyStorageReadPin> find(Long ownerTenantId, Long fileId, boolean lock) {
            var pin = delegate.find(ownerTenantId, fileId, lock);
            var observer = afterLockedLookup.get();
            if (lock && observer != null) pin.ifPresent(observer);
            return pin;
        }
    }

    private static final class BeforeWireScheduler extends ThreadPoolTaskScheduler {
        private final AtomicReference<Runnable> beforeWire = new AtomicReference<>();

        @Override public ScheduledFuture<?> schedule(Runnable task, Instant startTime) {
            var observer = beforeWire.getAndSet(null);
            if (observer != null) observer.run();
            return super.schedule(task, startTime);
        }
    }

    private static long admitted(JdbcTemplate jdbc) {
        return jdbc.queryForObject("""
                select count(*) from credential_use_log where consumer_id in (?,?) and admission_phase='DISPATCH_ADMITTED'
                """, Long.class, REVISION, REVISION + 1);
    }

    private static ReadFileContentForAccessCommand read(SecurityContext caller, String code) {
        return new ReadFileContentForAccessCommand(caller, code, FileAccessAction.DOWNLOAD, "ORDER", "A-101", Set.of("text/plain"));
    }

    private static void seedLegacyFile(JdbcTemplate jdbc, String bucket, long file, long binding, String code, String key) {
        jdbc.update("""
                insert into file_asset(id,tenant_id,file_code,original_filename,content_type,extension,size_bytes,
                    storage_provider,storage_bucket,object_key,upload_mode,idempotency_key,status,sensitivity_level,
                    created_by_type,created_by_id,created_at,updated_at)
                select ?,1,?,'historic.txt','text/plain','txt',?,'minio',?,?,'DIRECT',?,'AVAILABLE','NORMAL',
                    'SYS_USER',id,now(),now() from sys_user where username='admin'
                """, file, code, CONTENT.length, bucket, key, "historic-request-" + file);
        jdbc.update("""
                insert into file_binding(id,tenant_id,file_id,biz_type,biz_id,biz_role,visibility,bound_by_type,bound_by_id,bound_at,source_app_id)
                select ?,tenant_id,id,'ORDER','A-101','SOURCE','INTERNAL',created_by_type,created_by_id,created_at,1
                from file_asset where id=?
                """, binding, file);
    }
}
