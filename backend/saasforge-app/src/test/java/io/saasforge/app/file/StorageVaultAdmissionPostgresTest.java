package io.saasforge.app.file;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.adapter.crypto.CredentialMaterialCodec;
import io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator;
import io.saasforge.credential.adapter.maintenance.JdbcCredentialEnvelopeStore;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialActionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialBindingMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialRecordMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialSecretMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialUseLogMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialVersionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialBindingRepository;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialRepository;
import io.saasforge.credential.adapter.transaction.SpringCredentialUnitOfWork;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.PinnedCredentialLifecycle;
import io.saasforge.credential.core.service.RegisteredCredentialConsumers;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ErrorType;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.StorageWriteObligation.Dispatch;
import io.saasforge.file.domain.StorageWriteObligation.Identity;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import com.sun.net.httpserver.HttpServer;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real vault and owner persistence; the narrowly registered consumer is a controlled execution fixture. */
class StorageVaultAdmissionPostgresTest {
    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void finalVaultAdmissionCommitsOneOwnerStartAndRevokeBeforeWireLeavesNoEffect(String image) throws Exception {
        try (var fixture = new VaultFixture(image)) {
            var denied = fixture.prepare();
            fixture.access.withMaterial(fixture.use(denied), fixture.binding.id(), (material, permit) -> {
                fixture.management.changeStatus(fixture.admin, CredentialScope.global(), fixture.binding.credentialId(),
                        0, CredentialStatus.DISABLED);
                assertThatThrownBy(permit::consume).hasMessageContaining("CREDENTIAL_INACTIVE");
                return null;
            });
            assertThat(fixture.db.lifecycle.find(denied.identity()).wireStartedAt()).isNull();
            assertThat(fixture.db.lifecycle.find(denied.identity()).wireResult()).isEqualTo(StorageWriteObligation.WireResult.NONE);
            assertThat(fixture.wires.get()).isZero();
            fixture.management.changeStatus(fixture.admin, CredentialScope.global(), fixture.binding.credentialId(),
                    1, CredentialStatus.ACTIVE);

            var accepted = fixture.prepare();
            fixture.access.withMaterial(fixture.use(accepted), fixture.binding.id(), (material, permit) -> {
                assertThat(material).isInstanceOf(CredentialMaterial.AwsAccessKey.class);
                permit.consume();
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                assertThat(fixture.db.lifecycle.find(accepted.identity()).wireStartedAt()).isNotNull();
                fixture.wire(accepted);
                assertThatThrownBy(permit::consume).hasMessageContaining("CREDENTIAL_PERMIT_CONSUMED");
                return null;
            });
            fixture.db.lifecycle.returned(accepted);
            assertThatThrownBy(() -> fixture.access.withMaterial(fixture.use(accepted), fixture.binding.id(),
                    (material, permit) -> { permit.consume(); fixture.wire(accepted); return null; }))
                    .hasMessageContaining("original write dispatch is no longer eligible");
            var revoked = fixture.prepare();
            fixture.access.withMaterial(fixture.use(revoked), fixture.binding.id(), (material, permit) -> {
                fixture.management.changeStatus(fixture.admin, CredentialScope.global(), fixture.binding.credentialId(),
                        2, CredentialStatus.REVOKED);
                assertThatThrownBy(permit::consume).hasMessageContaining("CREDENTIAL_INACTIVE");
                return null;
            });
            assertThat(fixture.db.lifecycle.find(revoked.identity()).wireStartedAt()).isNull();
            assertThat(fixture.db.lifecycle.find(revoked.identity()).wireResult()).isEqualTo(StorageWriteObligation.WireResult.NONE);
            assertThat(fixture.wires.get()).isOne();
            assertThat(fixture.db.jdbc.queryForObject("select count(*) from credential_use_log where admission_phase='DISPATCH_ADMITTED'", Long.class)).isOne();
            assertThat(fixture.db.jdbc.queryForMap("""
                    select owner_scope, consumer_owner_scope, execution_scope, source_app_id, execution_tenant_id,
                        actor_type, actor_id, execution_reference from credential_use_log where admission_phase='DISPATCH_ADMITTED'
                    """)).containsEntry("owner_scope", "GLOBAL").containsEntry("consumer_owner_scope", "GLOBAL")
                    .containsEntry("execution_scope", "APP").containsEntry("source_app_id", 11L)
                    .containsEntry("execution_tenant_id", 71L).containsEntry("actor_type", "SYSTEM")
                    .containsEntry("actor_id", null).containsEntry("execution_reference", "job:original");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void failureAfterConfirmRollsBackStartAndNoIndependentTransactionSelfLocks(String image) throws Exception {
        try (var fixture = new VaultFixture(image)) {
            var dispatch = fixture.prepare();
            fixture.access.withMaterial(fixture.use(dispatch), fixture.binding.id(), (material, permit) -> {
                fixture.expireAfterConfirm = true;
                assertThatThrownBy(permit::consume).hasMessageContaining("CREDENTIAL_PERMIT_EXPIRED");
                return null;
            });
            assertThat(fixture.confirms.get()).isOne();
            assertThat(fixture.db.lifecycle.find(dispatch.identity()).wireStartedAt()).isNull();
            assertThat(fixture.db.lifecycle.find(dispatch.identity()).wireResult()).isEqualTo(StorageWriteObligation.WireResult.NONE);
            assertThat(fixture.db.jdbc.queryForObject("select count(*) from credential_use_log where admission_phase='DISPATCH_ADMITTED'", Long.class)).isZero();
            assertThat(fixture.wires.get()).isZero();
            // A failed pre-wire transaction leaves the same original effect eligible; no new reservation is created.
            fixture.expireAfterConfirm = false;
            fixture.clock.offset = Duration.ZERO;
            fixture.access.withMaterial(fixture.use(dispatch), fixture.binding.id(), (material, permit) -> {
                permit.consume();
                fixture.wire(dispatch);
                return null;
            });
            assertThat(fixture.db.lifecycle.find(dispatch.identity()).wireStartedAt()).isNotNull();
            assertThat(fixture.wires.get()).isOne();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void concurrentVaultPermitsCannotReplayOneOriginalDirectEffect(String image) throws Exception {
        try (var fixture = new VaultFixture(image); var executor = Executors.newFixedThreadPool(2)) {
            var dispatch = fixture.prepare();
            var opened = new CountDownLatch(2);
            java.util.concurrent.Callable<Boolean> attempt = () -> fixture.access.withMaterial(fixture.use(dispatch),
                    fixture.binding.id(), (material, permit) -> {
                        opened.countDown();
                        try { assertThat(opened.await(10, TimeUnit.SECONDS)).isTrue(); }
                        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new AssertionError(interrupted); }
                        try { permit.consume(); }
                        catch (IllegalStateException rejected) {
                            assertThat(rejected).hasMessageContaining("original DIRECT wire permit already consumed");
                            return false;
                        }
                        fixture.wire(dispatch);
                        return true;
                    });
            var first = executor.submit(attempt);
            var second = executor.submit(attempt);
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            assertThat(fixture.wires.get()).isOne();
            assertThat(fixture.db.lifecycle.find(dispatch.identity()).wireStartedAt()).isNotNull();
            assertThat(fixture.db.jdbc.queryForObject("select count(*) from credential_use_log where admission_phase='DISPATCH_ADMITTED'", Long.class)).isOne();
        }
    }

    private record Proof(Dispatch dispatch) implements CredentialExecution.AppProof { }

    private static final class VaultFixture implements AutoCloseable, ScopedCredentialConsumerPort {
        final StorageWriteLifecyclePostgresTest.Fixture db;
        final HttpServer server;
        final URI endpoint;
        final AtomicInteger wires = new AtomicInteger();
        final AtomicInteger confirms = new AtomicInteger();
        final AdjustableClock clock = new AdjustableClock();
        final CredentialManagementService management;
        final CredentialAccessService access;
        final CredentialBinding binding;
        final CredentialConsumerPolicy policy;
        final CredentialConsumerRef consumer = new CredentialConsumerRef("STORAGE_ADMISSION_FIXTURE", 20L);
        final SecurityContext admin = new SecurityContext(new TenantContext(70L, "admin", "ADMIN", "Admin", 70L),
                new AppContext(11L, "fixture", "Fixture", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 17L, "Fixture maintainer", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN), Set.of(), List.of(), "storage-vault-fixture").withSessionId(18L);
        boolean expireAfterConfirm;

        VaultFixture(String image) throws Exception {
            db = new StorageWriteLifecyclePostgresTest.Fixture(image);
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                exchange.getRequestBody().readAllBytes();
                wires.incrementAndGet();
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            });
            try {
                server.start();
                endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
                // Only this disposable container's role: also bounds a mistakenly independent connection.
                db.jdbc.execute("alter role \"" + db.database.getUsername() + "\" set statement_timeout='5s'");
                var target = new Target(20L, "MINIO", "fixture-bucket", endpoint.toString(), "sdk-region", "read-region");
                db.lifecycle.registerTarget(target, db.platform);
                policy = new CredentialConsumerPolicy(new CredentialTarget(CredentialTarget.Kind.LOOPBACK_HTTP,
                        Sha256Digests.framed(endpoint.toString())), 20L, Sha256Digests.framed(target.provider(), target.bucket(),
                        target.endpoint(), target.region(), target.boundedReadRegion(), target.revisionId().toString()));
                var configuration = new MybatisConfiguration();
                configuration.setMapUnderscoreToCamelCase(true);
                configuration.setEnvironment(new Environment("storage-vault", new SpringManagedTransactionFactory(), db.jdbc.getDataSource()));
                for (var type : List.of(CredentialRecordMapper.class, CredentialVersionMapper.class, CredentialSecretMapper.class,
                        CredentialActionMapper.class, CredentialBindingMapper.class, CredentialUseLogMapper.class)) configuration.addMapper(type);
                var sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
                var records = new MybatisCredentialRepository(sql.getMapper(CredentialRecordMapper.class), sql.getMapper(CredentialVersionMapper.class),
                        sql.getMapper(CredentialSecretMapper.class), sql.getMapper(CredentialActionMapper.class), new JdbcCredentialEnvelopeStore(db.jdbc));
                var bindings = new MybatisCredentialBindingRepository(sql.getMapper(CredentialBindingMapper.class),
                        sql.getMapper(CredentialUseLogMapper.class), new JsonMapper());
                var tx = new SpringCredentialUnitOfWork(db.transaction.getTransactionManager());
                var codec = new CredentialMaterialCodec(new JsonMapper());
                var cipher = new KeyringCredentialCipher(Map.of("fixture", new byte[32]), "fixture");
                var consumers = new RegisteredCredentialConsumers(List.of(), List.of(this));
                var ids = new AtomicLong(50000);
                management = new CredentialManagementService(records, cipher, codec, tx, ids::incrementAndGet, clock,
                        new PinnedCredentialLifecycle(bindings, null), new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(clock)));
                access = new CredentialAccessService(records, bindings, consumers, cipher, codec, tx, ids::incrementAndGet, clock);
                var root = management.create(admin, new CreateCredentialCommand(CredentialScope.global(), "fixture-key", "Fixture",
                        new CredentialMaterial.AwsAccessKey("synthetic-id", "synthetic-secret", null, null), null));
                binding = new CredentialBindingService(records, bindings, consumers, tx, ids::incrementAndGet, clock).bindScoped(admin,
                        new BindCredentialCommand(CredentialScope.global(), root.id(), CredentialScope.global(), consumer, "STORAGE",
                                policy, CredentialAuthenticationScheme.AWS_SIGV4, 1L));
            } catch (Exception | Error failure) {
                server.stop(0);
                db.close();
                throw failure;
            }
        }

        Dispatch prepare() {
            var original = db.identity(Mode.DIRECT, null);
            var identity = new Identity(original.obligationId(), original.ownerTenantId(), original.sourceAppId(), original.fileId(),
                    original.bindingId(), 20L, original.objectKey(), original.fileCode(), original.bizType(), original.bizId(),
                    original.bizRole(), original.contentType(), original.sizeBytes(), original.checksumSha256(), Mode.DIRECT, null, null);
            db.lifecycle.reserve(identity, db.actor);
            return db.lifecycle.admit(identity, db.actor, Duration.ofSeconds(30));
        }

        CredentialUseContext use(Dispatch dispatch) {
            var security = SecurityContext.systemExecution(new TenantContext(71L, "owner", "ORGANIZATION", "Owner", 71L),
                    admin.appContext(), "fixture", db.actor.executionReference());
            return new CredentialUseContext(binding.scope(), binding.consumerScope(), consumer, "STORAGE", policy,
                    clock.instant().plusSeconds(20), new CredentialExecution.App(security, db.actor.executionReference(), new Proof(dispatch)),
                    binding.bindingGeneration());
        }

        void wire(Dispatch dispatch) {
            try (var client = HttpClient.newHttpClient()) {
                var response = client.send(HttpRequest.newBuilder(endpoint.resolve("/" + dispatch.identity().objectKey()))
                        .timeout(Duration.ofSeconds(5)).PUT(HttpRequest.BodyPublishers.ofString("abc")).build(), HttpResponse.BodyHandlers.discarding());
                assertThat(response.statusCode()).isEqualTo(204);
            } catch (Exception failure) { throw new IllegalStateException(failure); }
        }

        @Override public String consumerType() { return consumer.type(); }
        @Override public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
            if (!context.equals(admin) || !command.consumer().equals(consumer)) throw denied();
            return policy;
        }
        @Override public void lockForUnbinding(SecurityContext context, CredentialBinding selected) { throw denied(); }
        @Override public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding selected, CredentialExecution.App execution) {
            return lockForAppAdmission(context, selected, execution).policy();
        }
        @Override public AppAdmission lockForAppAdmission(CredentialUseContext context, CredentialBinding selected, CredentialExecution.App execution) {
            if (!(execution.proof() instanceof Proof proof) || !execution.reference().equals(db.actor.executionReference())
                    || !execution.sourceAppId().equals(db.actor.sourceAppId()) || !execution.tenantId().equals(db.actor.tenantId())) throw denied();
            // The timeout makes a REQUIRES_NEW regression fail promptly instead of hanging the suite.
            db.jdbc.execute("set local statement_timeout='2s'");
            db.lifecycle.lockOwner(proof.dispatch().identity());
            return new AppAdmission(policy, db.lifecycle.find(proof.dispatch().identity()).dispatchDeadline());
        }
        @Override public void confirmAppDispatch(CredentialUseContext context, CredentialBinding selected, CredentialExecution.App execution) {
            var proof = (Proof) execution.proof();
            db.lifecycle.requireWriteDispatchInTransaction(proof.dispatch(), db.actor);
            confirms.incrementAndGet();
            if (expireAfterConfirm) clock.offset = Duration.ofMinutes(2);
        }
        private CredentialException denied() { return new CredentialException(ErrorType.FORBIDDEN, "STORAGE_FIXTURE_DENIED"); }
        @Override public void close() { server.stop(0); db.close(); }
    }

    private static final class AdjustableClock extends Clock {
        Duration offset = Duration.ZERO;
        @Override public Instant instant() { return Clock.systemUTC().instant().plus(offset); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
    }
}
