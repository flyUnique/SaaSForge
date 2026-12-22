package io.saasforge.app.credential.storage;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.sun.net.httpserver.HttpServer;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.minio.BucketExistsArgs;
import io.minio.MinioClient;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static io.saasforge.app.credential.storage.PlatformStorageBucketBootstrap.Result.ALREADY_EXISTS;
import static io.saasforge.app.credential.storage.PlatformStorageBucketBootstrap.Result.CREATED;
import static io.saasforge.app.credential.storage.PlatformStorageTargetManagement.Provider.COS;
import static io.saasforge.app.credential.storage.PlatformStorageTargetManagement.Provider.MINIO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlatformStorageBucketBootstrapPostgresTest {
    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void actualPlatformUsesOnlyItsExactPinnedBootstrapBinding(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            try (var app = new SpringApplicationBuilder(SaaSForgeApplication.class, BootstrapClockConfiguration.class).web(WebApplicationType.NONE).run(
                    "--spring.datasource.url=" + database.getJdbcUrl(),
                    "--spring.datasource.username=" + database.getUsername(),
                    "--spring.datasource.password=" + database.getPassword(),
                    "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                    "--saasforge.bootstrap.admin.enabled=true", "--saasforge.bootstrap.admin.execution-id=storage-platform-bootstrap-fixture",
                    "--saasforge.bootstrap.admin.username=admin", "--saasforge.bootstrap.admin.password=Synthetic-Storage-Admin-Only",
                    "--saasforge.credential.keyring.active-version=test",
                    "--saasforge.credential.keyring.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                    "--saasforge.verification.code-secret=synthetic-test-verification-code-secret")) {
                assertThat(app.containsBean("platformStorageBucketBootstrap")).isTrue();
                var fixture = new Fixture(app);
                fixture.bootstrapAgainstOwnedMinio();
                fixture.refusalsAndFollowupsDoNotDispatch();
                fixture.admissionAfterTheOriginalCutoffCannotStartPut();
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class BootstrapClockConfiguration {
        @Bean @Primary
        MinioBucketBootstrapTransportTest.AdjustableClock bootstrapFixtureClock() {
            return new MinioBucketBootstrapTransportTest.AdjustableClock();
        }
    }

    private static final class Fixture {
        private static final CredentialScope GLOBAL = CredentialScope.global();
        private static final String REGION = "bootstrap-region";
        private final JdbcTemplate jdbc;
        private final TransactionTemplate transaction;
        private final MinioBucketBootstrapTransportTest.AdjustableClock clock;
        private final PlatformStorageTargetManagement targets;
        private final PlatformStorageBucketBootstrap bootstrap;
        private final CredentialManagementService credentials;
        private final CredentialAccessService access;
        private final SecurityContext manager;
        private final Long objectCredential;
        private volatile PlatformStorageTargetManagement.StorageTargetSelectionView selection;

        Fixture(ConfigurableApplicationContext app) {
            jdbc = app.getBean(JdbcTemplate.class);
            transaction = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
            clock = app.getBean(MinioBucketBootstrapTransportTest.AdjustableClock.class);
            targets = app.getBean(PlatformStorageTargetManagement.class);
            bootstrap = app.getBean(PlatformStorageBucketBootstrap.class);
            credentials = app.getBean(CredentialManagementService.class);
            access = app.getBean(CredentialAccessService.class);
            Long admin = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
            var context = app.getBean(IamAuthenticationService.class).createSecurityContext(admin, 1L,
                    app.getBean(AppContextResolver.class).requireAppContext(1L));
            var session = app.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(context,
                    RefreshClientType.ADMIN_WEB, "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
            manager = context.withSessionId(session.sessionId());
            objectCredential = credential("storage-objects-fixture", "synthetic-object-only", "synthetic-object-secret");
            selection = new PlatformStorageTargetManagement.StorageTargetSelectionView("0", null);
        }

        void bootstrapAgainstOwnedMinio() throws Exception {
            String accessKey = "bootstrap-" + UUID.randomUUID();
            String secret = UUID.randomUUID().toString() + UUID.randomUUID();
            String bucket = "owned-" + UUID.randomUUID();
            try (var minio = new GenericContainer<>("minio/minio:RELEASE.2025-09-07T16-13-09Z")
                    .withEnv("MINIO_ROOT_USER", accessKey).withEnv("MINIO_ROOT_PASSWORD", secret)
                    .withEnv("MINIO_SITE_REGION", REGION).withCommand("server", "/data").withExposedPorts(9000)
                    .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                            new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1", 0), new ExposedPort(9000))))
                    .waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000))) {
                minio.start();
                String endpoint = "http://127.0.0.1:" + minio.getMappedPort(9000);
                long revision = register(bucket, endpoint);
                var ownedCredential = credential("storage-bootstrap-owned", accessKey, secret);
                var binding = bootstrap.bind(manager, revision, ownedCredential);
                var probeArgs = BucketExistsArgs.builder().bucket(bucket).region(REGION).build();
                try (var probe = MinioClient.builder().endpoint(endpoint).region(REGION).credentials(accessKey, secret).build()) {
                    assertThat(probe.bucketExists(probeArgs)).isFalse();
                    deny(new PlatformStorageBucketBootstrap.Command(revision, 0, binding.id()));
                    select(revision);
                    assertThat(probe.bucketExists(probeArgs)).isFalse();
                    assertThat(bootstrap.initialize(command(revision, binding.id()))).isEqualTo(CREATED);
                    assertThat(probe.bucketExists(probeArgs)).isTrue();
                    assertThat(bootstrap.initialize(command(revision, binding.id()))).isEqualTo(ALREADY_EXISTS);
                }

                assertThat(binding.fixedMaterialVersion()).isEqualTo(1);
                var dispatch = jdbc.queryForList("""
                        select execution_scope,execution_tenant_id,source_app_id,actor_type,actor_id,
                               execution_reference,credential_id,material_version,consumer_id
                        from credential_use_log where binding_id=? and admission_phase='DISPATCH_ADMITTED' order by id
                        """, binding.id());
                assertThat(dispatch).hasSize(3).allSatisfy(row -> assertThat(row)
                        .containsEntry("execution_scope", "PLATFORM")
                        .containsEntry("execution_tenant_id", 1L)
                        .containsEntry("source_app_id", null)
                        .containsEntry("actor_type", "SYSTEM")
                        .containsEntry("actor_id", null)
                        .containsEntry("credential_id", ownedCredential)
                        .containsEntry("material_version", 1L)
                        .containsEntry("consumer_id", revision));
                assertThat(dispatch.get(0).get("execution_reference")).asString().startsWith("file-storage-bootstrap:" + revision + ":");
                assertThat(dispatch.get(1).get("execution_reference")).isEqualTo(dispatch.get(0).get("execution_reference"));
                assertThat(dispatch.get(2).get("execution_reference")).isNotEqualTo(dispatch.get(0).get("execution_reference"));
                assertThat(jdbc.queryForMap("""
                        select use_purpose,owner_scope,consumer_owner_scope,bound_by_type,bound_by_id
                        from credential_binding where id=?
                        """, binding.id())).containsEntry("use_purpose", "FILE_STORAGE_BUCKET_BOOTSTRAP")
                        .containsEntry("owner_scope", "GLOBAL").containsEntry("consumer_owner_scope", "GLOBAL")
                        .containsEntry("bound_by_type", "SYS_USER").containsEntry("bound_by_id", manager.actor().actorId());
                assertThatThrownBy(() -> credentials.rotate(manager, new RotateCredentialCommand(GLOBAL, ownedCredential, 0,
                        new CredentialMaterial.AwsAccessKey("replacement", "replacement-secret", null, null), null)))
                        .hasMessageContaining("CREDENTIAL_MATERIAL_PINNED");
                rejectCredentialExecution(binding, new CredentialExecution.App(manager, "app-cannot-bootstrap"));
                rejectCredentialExecution(binding, new CredentialExecution.Platform(1L, "unproved-platform-reference"));
                assertThat(dispatchCount(binding)).isEqualTo(3);
            }
        }

        void refusalsAndFollowupsDoNotDispatch() throws Exception {
            var wire = new CopyOnWriteArrayList<String>();
            var signatures = new CopyOnWriteArrayList<String>();
            var afterHead = new AtomicReference<Runnable>();
            var handlerFailure = new AtomicReference<Throwable>();
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try (exchange) {
                    String method = exchange.getRequestMethod();
                    wire.add(method + " " + exchange.getRequestURI());
                    signatures.add(exchange.getRequestHeaders().getFirst("Authorization"));
                    exchange.getRequestBody().readAllBytes();
                    if ("HEAD".equals(method)) {
                        var hook = afterHead.getAndSet(null);
                        if (hook != null) hook.run();
                        exchange.sendResponseHeaders(404, -1);
                    } else {
                        exchange.getResponseHeaders().add("Retry-After", "0");
                        exchange.sendResponseHeaders(503, -1);
                    }
                } catch (RuntimeException failure) {
                    handlerFailure.set(failure);
                    throw failure;
                }
            });
            server.start();
            try {
                String endpoint = "http://127.0.0.1:" + server.getAddress().getPort();
                long revision = register("controlled-bootstrap", endpoint);
                long other = register("wrong-bootstrap", endpoint);
                long cos = Long.parseLong(targets.register(manager, COS, "bootstrap-fixture-1250000000",
                        "https://cos.ap-guangzhou.myqcloud.com", "ap-guangzhou", null).revisionId());
                long material = credential("storage-bootstrap-wire", "synthetic-platform-bootstrap", "synthetic-controlled-secret");
                assertThatThrownBy(() -> bootstrap.bind(manager, cos, material)).hasMessage("FILE_STORAGE_AUTHORITY_DENIED");

                var objectBinding = select(revision);
                deny(command(revision, objectBinding));
                var binding = bootstrap.bind(manager, revision, material);
                var unrelatedBinding = bootstrap.bind(manager, other, material);
                deny(command(revision, unrelatedBinding.id()));
                deny(command(other, unrelatedBinding.id()));
                deny(new PlatformStorageBucketBootstrap.Command(revision, 1, binding.id()));
                assertThat(wire).isEmpty();

                afterHead.set(() -> select(other));
                deny(command(revision, binding.id()));
                assertThat(handlerFailure.get()).isNull();
                assertThat(wire).containsExactly("HEAD /controlled-bootstrap");
                assertThat(dispatchCount(binding)).isEqualTo(1);

                select(revision);
                assertThatThrownBy(() -> bootstrap.initialize(command(revision, binding.id())))
                        .isInstanceOf(FileStorageException.class).hasMessage("Managed MinIO bucket bootstrap failed").hasNoCause();
                assertThat(wire).containsExactly("HEAD /controlled-bootstrap", "HEAD /controlled-bootstrap", "PUT /controlled-bootstrap");
                assertThat(signatures).allSatisfy(signature -> assertThat(signature)
                        .contains("Credential=synthetic-platform-bootstrap/", "/" + REGION + "/s3/aws4_request"));
                assertThat(dispatchCount(binding)).isEqualTo(3);

                afterHead.set(() -> credentials.changeStatus(manager, GLOBAL, material, 0, CredentialStatus.REVOKED));
                assertThatThrownBy(() -> bootstrap.initialize(command(revision, binding.id()))).hasMessage("CREDENTIAL_INACTIVE");
                assertThat(handlerFailure.get()).isNull();
                assertThat(wire).hasSize(4).endsWith("HEAD /controlled-bootstrap");
                assertThatThrownBy(() -> bootstrap.initialize(command(revision, binding.id()))).hasMessage("CREDENTIAL_INACTIVE");
                bootstrap.unbind(manager, revision, binding.id(), binding.versionNo());
                deny(command(revision, binding.id()));
                assertThat(wire).hasSize(4);
                assertThat(dispatchCount(binding)).isEqualTo(4);
            } finally {
                server.stop(0);
            }
        }

        void admissionAfterTheOriginalCutoffCannotStartPut() throws Exception {
            var wire = new CopyOnWriteArrayList<String>();
            var blocked = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var heldTransaction = new AtomicReference<Future<?>>();
            var handlerFailure = new AtomicReference<Throwable>();
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            try (var worker = Executors.newVirtualThreadPerTaskExecutor();
                    var timer = Executors.newSingleThreadScheduledExecutor()) {
                server.createContext("/", exchange -> {
                    try (exchange) {
                        String method = exchange.getRequestMethod();
                        wire.add(method);
                        exchange.getRequestBody().readAllBytes();
                        if ("HEAD".equals(method)) {
                            heldTransaction.set(worker.submit(() -> transaction.executeWithoutResult(status -> {
                                jdbc.queryForObject("select id from sys_tenant where id=1 for update", Long.class);
                                blocked.countDown();
                                await(release, 6);
                            })));
                            await(blocked, 3);
                            timer.schedule(release::countDown, 2200, TimeUnit.MILLISECONDS);
                            clock.offset = Duration.ofMinutes(-1);
                            exchange.sendResponseHeaders(404, -1);
                        } else {
                            exchange.sendResponseHeaders(200, -1);
                        }
                    } catch (RuntimeException failure) {
                        handlerFailure.set(failure);
                        throw failure;
                    }
                });
                server.start();
                try {
                    String endpoint = "http://127.0.0.1:" + server.getAddress().getPort();
                    long revision = register("late-admission", endpoint);
                    long material = credential("storage-bootstrap-late", "fixture-late-key", "fixture-late-secret");
                    var binding = bootstrap.bind(manager, revision, material);
                    select(revision);

                    assertThatThrownBy(() -> bootstrap.initialize(command(revision, binding.id()), Duration.ofMillis(1500)))
                            .isInstanceOfAny(DataAccessException.class, CredentialException.class);
                    assertThat(handlerFailure.get()).isNull();
                    assertThat(wire).containsExactly("HEAD");
                    assertThat(dispatchCount(binding)).isEqualTo(1);
                    heldTransaction.get().get(5, TimeUnit.SECONDS);
                } finally {
                    release.countDown();
                    clock.offset = Duration.ZERO;
                    server.stop(0);
                }
            }
        }

        private static void await(CountDownLatch latch, long seconds) {
            try {
                if (!latch.await(seconds, TimeUnit.SECONDS)) throw new IllegalStateException("Fixture lock did not advance");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }

        private Long credential(String code, String key, String secret) {
            return credentials.create(manager, new CreateCredentialCommand(GLOBAL, code, code,
                    new CredentialMaterial.AwsAccessKey(key, secret, null, null), null)).id();
        }

        private long register(String bucket, String endpoint) {
            return Long.parseLong(targets.register(manager, MINIO, bucket, endpoint, REGION, "independent-read-region").revisionId());
        }

        private long select(long revision) {
            var binding = targets.list(manager).revisions().stream()
                    .filter(view -> view.revisionId().equals(Long.toString(revision))).findFirst().orElseThrow().binding();
            long id = Long.parseLong((binding != null ? binding : targets.bind(manager, revision, objectCredential)).id());
            Long previous = selection.currentRevisionId() == null ? null : Long.valueOf(selection.currentRevisionId());
            selection = targets.select(manager, revision, id, previous, Long.parseLong(selection.selectionVersion()));
            return id;
        }

        private PlatformStorageBucketBootstrap.Command command(long revision, Long binding) {
            return new PlatformStorageBucketBootstrap.Command(revision, Long.parseLong(selection.selectionVersion()), binding);
        }

        private void deny(PlatformStorageBucketBootstrap.Command command) {
            assertThatThrownBy(() -> bootstrap.initialize(command)).hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
        }

        private void rejectCredentialExecution(CredentialBinding binding, CredentialExecution execution) {
            var use = new CredentialUseContext(binding.scope(), binding.consumerScope(), binding.consumer(), binding.purpose(),
                    binding.consumerPolicy(), Instant.now().plusSeconds(10), execution, binding.bindingGeneration());
            assertThatThrownBy(() -> access.openMaterial(use, binding.id())).hasMessage("FILE_STORAGE_AUTHORITY_DENIED");
        }

        private long dispatchCount(CredentialBinding binding) {
            return jdbc.queryForObject("select count(*) from credential_use_log where binding_id=? and admission_phase='DISPATCH_ADMITTED'",
                    Long.class, binding.id());
        }
    }
}
