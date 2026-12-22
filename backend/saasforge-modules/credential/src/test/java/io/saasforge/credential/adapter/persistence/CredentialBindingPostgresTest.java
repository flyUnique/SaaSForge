package io.saasforge.credential.adapter.persistence;

import io.saasforge.credential.adapter.crypto.CredentialMaterialCodec;
import io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialBindingMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialUseLogMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialBindingRepository;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.PinnedCredentialLifecycle;
import io.saasforge.credential.core.service.RegisteredCredentialConsumers;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.credential.port.CredentialConsumerAuthorizationPort;
import io.saasforge.credential.testsupport.CredentialPostgresFixture;
import io.saasforge.credential.testsupport.CredentialTestContexts;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.dao.DataAccessException;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

class CredentialBindingPostgresTest {
    @Test
    void keepsNativeAndStandardSigningBindingsCompatibleAcrossRotation() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var scope = new CredentialScope(1L, 1L);
            var user = CredentialTestContexts.user(scope);
            var ids = new AtomicLong(19000);
            var clock = Clock.systemUTC();
            var codec = new CredentialMaterialCodec(new JsonMapper());
            var cipher = new KeyringCredentialCipher(Map.of("v1", new byte[32]), "v1");
            var bindings = new MybatisCredentialBindingRepository(db.sql.getMapper(CredentialBindingMapper.class),
                    db.sql.getMapper(CredentialUseLogMapper.class), new JsonMapper());
            var management = new CredentialManagementService(db.records, cipher, codec, db.transactions, ids::incrementAndGet,
                    clock, new PinnedCredentialLifecycle(bindings, null),
                    new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(clock)));
            var service = new CredentialBindingService(db.records, bindings, new RegisteredCredentialConsumers(List.of(new FixtureProvider())),
                    db.transactions, ids::incrementAndGet, clock);
            var nativeKey = new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256,
                    Base64.getEncoder().encodeToString(new byte[16]));
            var standardKey = new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.HMAC_SHA256,
                    Base64.getEncoder().encodeToString(new byte[32]));
            var nativeRoot = management.create(user, new CreateCredentialCommand(scope, "native", "Native", nativeKey, null));
            var httpRoot = management.create(user, new CreateCredentialCommand(scope, "standard", "Standard", standardKey, null));

            assertThatThrownBy(() -> service.bind(user, signingBinding(scope, nativeRoot.id(), 81L,
                    CredentialAuthenticationScheme.HTTP_MESSAGE_SIGNATURE))).hasMessage("CREDENTIAL_SIGNING_ALGORITHM_MISMATCH");
            assertThatThrownBy(() -> service.bind(user, signingBinding(scope, httpRoot.id(), 82L,
                    CredentialAuthenticationScheme.NATIVE_HMAC_SHA256))).hasMessage("CREDENTIAL_SIGNING_ALGORITHM_MISMATCH");
            var nativeBinding = service.bind(user, signingBinding(scope, nativeRoot.id(), 81L, CredentialAuthenticationScheme.NATIVE_HMAC_SHA256));
            service.bind(user, signingBinding(scope, httpRoot.id(), 82L, CredentialAuthenticationScheme.HTTP_MESSAGE_SIGNATURE));
            assertThatThrownBy(() -> management.rotate(user, new RotateCredentialCommand(scope, nativeRoot.id(), 0, standardKey, null)))
                    .hasMessage("CREDENTIAL_SIGNING_ALGORITHM_MISMATCH");
            assertThatThrownBy(() -> management.rotate(user, new RotateCredentialCommand(scope, httpRoot.id(), 0, nativeKey, null)))
                    .hasMessage("CREDENTIAL_SIGNING_ALGORITHM_MISMATCH");
            assertThat(db.records.versions(scope, nativeRoot.id())).hasSize(1);
            assertThat(db.records.versions(scope, httpRoot.id())).hasSize(1);
            assertThat(management.rotate(user, new RotateCredentialCommand(scope, nativeRoot.id(), 0, nativeKey, null)).currentVersion()).isEqualTo(2);
            service.unbind(user, scope, nativeBinding.id(), 0);
            assertThat(management.rotate(user, new RotateCredentialCommand(scope, nativeRoot.id(), 1, standardKey, null)).currentVersion()).isEqualTo(3);
        }
    }

    private static BindCredentialCommand signingBinding(CredentialScope scope, Long id, Long consumerId,
            CredentialAuthenticationScheme scheme) {
        return new BindCredentialCommand(scope, id, new CredentialConsumerRef("PG_RESOURCE", consumerId), "SIGN",
                URI.create("https://partner.example"), scheme, null, Set.of(), null);
    }

    @Test
    void serializesConcurrentBindingAndRevocationAndPreservesScopedAdmissionFacts() throws Exception {
        try (var db = new CredentialPostgresFixture(); var pool = Executors.newFixedThreadPool(2)) {
            var scope = new CredentialScope(1L, 1L);
            var user = CredentialTestContexts.user(scope);
            var ids = new AtomicLong(15000);
            var cipher = new KeyringCredentialCipher(Map.of("v1", new byte[32]), "v1");
            var codec = new CredentialMaterialCodec(new JsonMapper());
            var clock = Clock.systemUTC();
            var management = new CredentialManagementService(db.records, cipher, codec, db.transactions, ids::incrementAndGet, clock, new io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator(new io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory(clock)));
            var root = management.create(user, new CreateCredentialCommand(scope, "binding-pg", "Binding test",
                    new CredentialMaterial.ApiKey("never-log-this-secret"), null));
            var repository = new MybatisCredentialBindingRepository(db.sql.getMapper(CredentialBindingMapper.class),
                    db.sql.getMapper(CredentialUseLogMapper.class), new JsonMapper());
            var consumers = new RegisteredCredentialConsumers(List.of(new FixtureProvider()));
            var service = new CredentialBindingService(db.records, repository, consumers, db.transactions, ids::incrementAndGet, clock);
            var access = new CredentialAccessService(db.records, repository, consumers, cipher, codec, db.transactions,
                    ids::incrementAndGet, clock);
            var ref = new CredentialConsumerRef("PG_RESOURCE", 77L);
            var target = URI.create("https://partner.example:443/api");
            var command = new BindCredentialCommand(scope, root.id(), ref, "AUTHENTICATION", target,
                    CredentialAuthenticationScheme.API_KEY, null, Set.of("read"), "urn:test");
            var start = new CountDownLatch(1);
            var attempts = java.util.stream.IntStream.range(0, 2).mapToObj(i -> pool.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                try { return service.bind(user, command); }
                catch (io.saasforge.credential.core.service.CredentialException ex) {
                    assertThat(ex.errorCode()).isEqualTo("CREDENTIAL_BINDING_EXISTS");
                    return null;
                }
            })).toList();
            start.countDown();
            var first = attempts.get(0).get(10, TimeUnit.SECONDS);
            var second = attempts.get(1).get(10, TimeUnit.SECONDS);
            assertThat((first == null) != (second == null)).isTrue();
            var binding = first == null ? second : first;
            assertThat(repository.find(new CredentialScope(2L, 1L), binding.id())).isEmpty();
            assertThat(repository.find(new CredentialScope(1L, 2L), binding.id())).isEmpty();
            assertThat(repository.find(scope, binding.id()).orElseThrow().allowedScopes()).containsExactly("read");
            var system = SecurityContext.systemExecution(user.tenantContext(), user.appContext(), "trace", "job:pg-715");
            access.withMaterial(new CredentialUseContext(system, ref, "AUTHENTICATION", target,
                    Instant.now().plusSeconds(30), "job:pg-715", 0), binding.id(), (material, permit) -> {
                        permit.consume();
                        return null;
                    });
            assertThat(db.jdbc.queryForObject("select count(*) from credential_use_log where actor_type='SYSTEM' "
                    + "and actor_id is null and execution_reference='job:pg-715'", Integer.class)).isEqualTo(2);
            var use = new CredentialUseContext(user, ref, "AUTHENTICATION", target, Instant.now().plusSeconds(30), "request:pg-1", 0);
            var prepared = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var pending = pool.submit(() -> access.withMaterial(use, binding.id(), (material, permit) -> {
                prepared.countDown();
                try { assertThat(release.await(5, TimeUnit.SECONDS)).isTrue(); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException(ex); }
                assertThatThrownBy(permit::consume).hasMessageContaining("CREDENTIAL_INACTIVE");
                return null;
            }));
            assertThat(prepared.await(5, TimeUnit.SECONDS)).isTrue();
            management.changeStatus(user, scope, root.id(), 0, CredentialStatus.REVOKED);
            release.countDown();
            pending.get(10, TimeUnit.SECONDS);
            assertThat(db.jdbc.queryForObject("select count(*) from credential_use_log where admission_phase='DISPATCH_ADMITTED' "
                    + "and execution_reference='request:pg-1'", Integer.class)).isZero();
            assertThat(db.jdbc.queryForObject("select count(*) from credential_use_log where admission_phase='DENIED' "
                    + "and execution_reference='request:pg-1'", Integer.class)).isEqualTo(1);
            assertThatThrownBy(() -> db.jdbc.update("delete from credential_use_log where app_id=1"))
                    .isInstanceOf(DataAccessException.class);
            assertThat(db.transactions.required(() -> repository.unbind(new CredentialBinding(binding.id(), scope,
                    binding.credentialId(), binding.consumer(), binding.purpose(), binding.targetOrigin(), binding.scheme(),
                    binding.policyGeneration(), binding.bindingGeneration(), null, binding.allowedScopes(), binding.audience(),
                    CredentialBinding.Status.UNBOUND, 101, binding.boundBy(), binding.boundAt(), binding.boundBy(), Instant.now()), 100))).isFalse();
            service.unbind(user, scope, binding.id(), 0);
            var reread = repository.find(scope, binding.id()).orElseThrow();
            assertThat(reread.status()).isEqualTo(CredentialBinding.Status.UNBOUND);
            assertThat(reread.boundBy()).isEqualTo(binding.boundBy());
            assertThat(reread.unboundBy().id()).isEqualTo(101L);
        }
    }

    @Test
    void createsAConsumerWithANonnullBindingReferenceAndRollsBothBackWhenAuthorizationFails() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            db.jdbc.execute("create table credential_fixture_consumer(id bigint primary key, binding_id bigint not null)");
            var scope = new CredentialScope(1L, 1L);
            var user = CredentialTestContexts.user(scope);
            var ids = new AtomicLong(25000);
            var clock = Clock.systemUTC();
            var codec = new CredentialMaterialCodec(new JsonMapper());
            var cipher = new KeyringCredentialCipher(Map.of("v1", new byte[32]), "v1");
            var management = new CredentialManagementService(db.records, cipher, codec, db.transactions, ids::incrementAndGet, clock,
                    new io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator(new io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory(clock)));
            var root = management.create(user, new CreateCredentialCommand(scope, "create-consumer", "Consumer creation", new CredentialMaterial.ApiKey("synthetic-only"), null));
            var repository = new MybatisCredentialBindingRepository(db.sql.getMapper(CredentialBindingMapper.class), db.sql.getMapper(CredentialUseLogMapper.class), new JsonMapper());
            var allow = new java.util.concurrent.atomic.AtomicBoolean(true);
            var provider = new CredentialConsumerAuthorizationPort() {
                public String consumerType() { return "CREATION_FIXTURE"; }
                public void authorizeBinding(SecurityContext context, BindCredentialCommand command) {
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                    assertThat(db.jdbc.queryForObject("select binding_id from credential_fixture_consumer where id=?", Long.class, command.consumer().id())).isPositive();
                    if (!allow.get()) throw new io.saasforge.credential.core.service.CredentialException(io.saasforge.error.ErrorType.FORBIDDEN, "CREATION_DENIED");
                }
                public void authorizeUnbinding(SecurityContext context, CredentialBinding binding) { }
                public void authorizeUse(CredentialUseContext context, CredentialBinding binding) { }
            };
            var service = new CredentialBindingService(db.records, repository, new RegisteredCredentialConsumers(List.of(provider)), db.transactions, ids::incrementAndGet, clock);
            java.util.function.LongFunction<BindCredentialCommand> command = id -> new BindCredentialCommand(scope, root.id(),
                    new CredentialConsumerRef("CREATION_FIXTURE", id), "AUTH", URI.create("https://registered.example"), CredentialAuthenticationScheme.API_KEY, null, Set.of(), null);
            var binding = service.bindCreatingConsumer(user, command.apply(77L), value -> db.jdbc.update(
                    "insert into credential_fixture_consumer(id,binding_id) values(?,?)", value.consumer().id(), value.id()));
            assertThat(repository.find(scope, binding.id())).contains(binding);
            assertThat(db.jdbc.queryForObject("select binding_id from credential_fixture_consumer where id=77", Long.class)).isEqualTo(binding.id());
            allow.set(false);
            assertThatThrownBy(() -> service.bindCreatingConsumer(user, command.apply(78L), value -> db.jdbc.update(
                    "insert into credential_fixture_consumer(id,binding_id) values(?,?)", value.consumer().id(), value.id())))
                    .hasMessageContaining("CREATION_DENIED");
            assertThat(db.jdbc.queryForObject("select count(*) from credential_fixture_consumer where id=78", Integer.class)).isZero();
            assertThat(repository.forCredential(scope, root.id())).hasSize(1);
        }
    }

    @ParameterizedTest
    @EnumSource(value = MetadataScope.class, names = {"APP", "GLOBAL"})
    void rejectsSharedCredentialBeforeStagingATenantConsumer(MetadataScope owner) throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            boolean global = owner == MetadataScope.GLOBAL;
            var scope = global ? CredentialScope.global() : CredentialScope.app(1L);
            var admin = CredentialTestContexts.admin(1L, global, Set.of(
                    "credential:app-record:write", "credential:platform-record:write",
                    "credential:binding:write", "credential:material:use"));
            var ids = new AtomicLong(35000);
            var clock = Clock.systemUTC();
            var codec = new CredentialMaterialCodec(new JsonMapper());
            var cipher = new KeyringCredentialCipher(Map.of("v1", new byte[32]), "v1");
            var management = new CredentialManagementService(db.records, cipher, codec, db.transactions,
                    ids::incrementAndGet, clock, new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(clock)));
            var root = management.create(admin, new CreateCredentialCommand(scope, "shared-binding", "Shared material",
                    new CredentialMaterial.ApiKey("synthetic-only"), null));
            var repository = new MybatisCredentialBindingRepository(db.sql.getMapper(CredentialBindingMapper.class),
                    db.sql.getMapper(CredentialUseLogMapper.class), new JsonMapper());
            var service = new CredentialBindingService(db.records, repository,
                    new RegisteredCredentialConsumers(List.of(new FixtureProvider())), db.transactions, ids::incrementAndGet, clock);
            var command = new BindCredentialCommand(scope, root.id(), new CredentialConsumerRef("PG_RESOURCE", 77L),
                    "AUTHENTICATION", URI.create("https://partner.example/api"), CredentialAuthenticationScheme.API_KEY,
                    null, Set.of(), null);
            var staged = new AtomicBoolean();

            var failure = catchThrowable(() -> service.bindCreatingConsumer(admin, command, binding -> staged.set(true)));

            assertThat(staged).as("consumer staging for %s material", owner).isFalse();
            assertThat(failure).isInstanceOf(CredentialException.class).hasMessage("CREDENTIAL_SCOPE_MISMATCH");
        }
    }

    private static final class FixtureProvider implements CredentialConsumerAuthorizationPort {
        @Override public String consumerType() { return "PG_RESOURCE"; }
        @Override public void authorizeBinding(SecurityContext context, BindCredentialCommand command) { }
        @Override public void authorizeUnbinding(SecurityContext context, CredentialBinding binding) { }
        @Override public void authorizeUse(CredentialUseContext context, CredentialBinding binding) { }
    }
}
