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
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialQuery;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.CredentialMaterialLease;
import io.saasforge.credential.core.service.PinnedCredentialLifecycle;
import io.saasforge.credential.core.service.RegisteredCredentialConsumers;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.credential.testsupport.CredentialPostgresFixture;
import io.saasforge.credential.testsupport.CredentialTestContexts;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScopedCredentialBindingPostgresTest {
    private static final CredentialScope GLOBAL = CredentialScope.global();
    private static final CredentialScope APP = CredentialScope.app(1L);
    private static final String PURPOSE = "CONNECT";
    private static final CredentialConsumerRef CONSUMER = new CredentialConsumerRef("SCOPED_FIXTURE", 77L);
    private static final CredentialConsumerPolicy POLICY = new CredentialConsumerPolicy(
            new CredentialTarget(CredentialTarget.Kind.BROKER, "a".repeat(64)), 7, "b".repeat(64));
    private static final Instant NOW = Instant.parse("2026-11-09T03:00:00Z");

    @Test
    void activeConsumerLookupKeepsBothAppsAndGlobalSeparateAndRejectsAmbiguousTargets() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var first = fixture.bind(APP, APP, fixture.create(APP, "same-code", null), 1L);
            var otherApp = CredentialScope.app(2L);
            var otherAdmin = CredentialTestContexts.admin(2L, true, Set.of());
            var root = fixture.management.create(otherAdmin, new CreateCredentialCommand(otherApp, "same-code", "Other App",
                    new CredentialMaterial.ApiKey("other-synthetic"), null));
            var second = fixture.bindingService.bindScoped(otherAdmin, new BindCredentialCommand(otherApp, root.id(), otherApp,
                    CONSUMER, PURPOSE, POLICY, CredentialAuthenticationScheme.API_KEY, 1L));
            var global = fixture.bind(GLOBAL, GLOBAL, fixture.create(GLOBAL, "same-code", null), 1L);
            assertThat(fixture.repository.findActiveConsumer(APP, CONSUMER, PURPOSE)).contains(first);
            assertThat(fixture.repository.findActiveConsumer(otherApp, CONSUMER, PURPOSE)).contains(second);
            assertThat(fixture.repository.findActiveConsumer(GLOBAL, CONSUMER, PURPOSE)).contains(global);
            assertThat(fixture.repository.findActiveConsumer(CredentialScope.app(3L), CONSUMER, PURPOSE)).isEmpty();
            assertThat(fixture.repository.findActiveConsumer(APP, CONSUMER, "WRONG")).isEmpty();
            fixture.provider.targetPolicy = new CredentialConsumerPolicy(
                    new CredentialTarget(CredentialTarget.Kind.BROKER, "c".repeat(64)), 7, "d".repeat(64));
            fixture.bindingService.bindScoped(fixture.admin, new BindCredentialCommand(APP, first.credentialId(), APP,
                    CONSUMER, PURPOSE, fixture.provider.targetPolicy, CredentialAuthenticationScheme.API_KEY, 1L));
            assertThatThrownBy(() -> fixture.repository.findActiveConsumer(APP, CONSUMER, PURPOSE))
                    .hasMessage("CREDENTIAL_CONSUMER_BINDING_AMBIGUOUS");
            assertThat(fixture.repository.findActiveConsumer(otherApp, CONSUMER, PURPOSE)).contains(second);
        }
    }

    @Test
    void verifiesExactExecutionAndLogsActualOriginOfSharedMaterialUse() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var root = fixture.create(GLOBAL, "global-use", NOW.plusSeconds(35));
            var binding = fixture.bind(GLOBAL, GLOBAL, root, null);
            assertThat(fixture.repository.find(GLOBAL, binding.id())).contains(binding);
            assertThat(fixture.repository.find(APP, binding.id())).isEmpty();

            var app = fixture.appExecution(2L, 2L, "job:91:attempt:2");
            try (var lease = fixture.open(binding, POLICY, app, NOW.plusSeconds(40), 1)) {
                assertThat(lease.permit().expiresAt()).isEqualTo(NOW.plusSeconds(35));
                lease.permit().consume();
            }
            assertThat(db.jdbc.queryForMap("""
                    select owner_scope, app_id, tenant_id, consumer_owner_scope, execution_scope, source_app_id,
                        execution_tenant_id, actor_type, actor_id, execution_reference
                    from credential_use_log where admission_phase='DISPATCH_ADMITTED'
                    """)).containsEntry("owner_scope", "GLOBAL").containsEntry("app_id", null)
                    .containsEntry("tenant_id", null).containsEntry("consumer_owner_scope", "GLOBAL")
                    .containsEntry("execution_scope", "APP").containsEntry("source_app_id", 2L)
                    .containsEntry("execution_tenant_id", 2L).containsEntry("actor_type", "SYSTEM")
                    .containsEntry("actor_id", null).containsEntry("execution_reference", "job:91:attempt:2");

            assertThatThrownBy(() -> fixture.open(binding, POLICY, fixture.appExecution(1L, 2L, "job:91:attempt:2"),
                    NOW.plusSeconds(40), 1)).hasMessage("FIXTURE_EXECUTION_DENIED");
            assertThatThrownBy(() -> fixture.open(binding, POLICY, fixture.appExecution(2L, 2L, "job:91:attempt:1"),
                    NOW.plusSeconds(40), 1)).isSameAs(fixture.provider.revokedAttempt);
            assertThatThrownBy(() -> fixture.open(binding, new CredentialConsumerPolicy(
                    new CredentialTarget(CredentialTarget.Kind.BROKER, "c".repeat(64)), 7, "b".repeat(64)),
                    app, NOW.plusSeconds(40), 1)).hasMessage("CREDENTIAL_BINDING_MISMATCH");
            assertThatThrownBy(() -> fixture.open(binding, POLICY, app, NOW.plusSeconds(40), 2))
                    .hasMessage("CREDENTIAL_BINDING_MISMATCH");
            assertThatThrownBy(() -> fixture.open(binding, POLICY, new CredentialExecution.Platform(1L, "node:fake"),
                    NOW.plusSeconds(40), 1)).hasMessage("FIXTURE_EXECUTION_DENIED");

            try (var lease = fixture.open(binding, POLICY, new CredentialExecution.Platform(1L, "node:live"),
                    NOW.plusSeconds(40), 1)) {
                lease.permit().consume();
            }
            assertThat(db.jdbc.queryForMap("""
                    select execution_scope, source_app_id, execution_tenant_id, actor_type, actor_id, execution_reference
                    from credential_use_log where admission_phase='DISPATCH_ADMITTED' and execution_scope='PLATFORM'
                    """)).containsEntry("source_app_id", null).containsEntry("execution_tenant_id", 1L)
                    .containsEntry("actor_type", "SYSTEM").containsEntry("actor_id", null)
                    .containsEntry("execution_reference", "node:live");
            assertThat(db.jdbc.queryForObject("select count(*) from credential_use_log", Integer.class)).isEqualTo(4);
        }
    }

    @Test
    void appOwnedInfrastructureRequiresAnExplicitPlatformVerifierAndKeepsItsAppOwnership() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var binding = fixture.bind(APP, APP, fixture.create(APP, "app-platform", null), null);
            assertThatThrownBy(() -> fixture.open(binding, POLICY, new CredentialExecution.Platform(1L, "node:fake"),
                    NOW.plusSeconds(10), 1)).hasMessage("FIXTURE_EXECUTION_DENIED");
            assertThatThrownBy(() -> fixture.open(binding, POLICY, fixture.appExecution(2L, 2L, "job:91:attempt:2"),
                    NOW.plusSeconds(10), 1)).hasMessage("CREDENTIAL_SCOPE_MISMATCH");
            var platform = new CredentialExecution.Platform(1L, "node:live");
            fixture.provider.platformEnabled = false;
            assertThatThrownBy(() -> fixture.open(binding, POLICY, platform, NOW.plusSeconds(10), 1))
                    .hasMessage("CREDENTIAL_PLATFORM_EXECUTION_UNREGISTERED");
            fixture.provider.platformEnabled = true;
            try (var lease = fixture.open(binding, POLICY, platform, NOW.plusSeconds(10), 1)) {
                lease.permit().consume();
            }
            assertThat(db.jdbc.queryForMap("""
                    select owner_scope, app_id, tenant_id, consumer_owner_scope, consumer_app_id,
                        execution_scope, source_app_id, execution_tenant_id
                    from credential_use_log where admission_phase='DISPATCH_ADMITTED'
                    """)).containsEntry("owner_scope", "APP").containsEntry("app_id", 1L).containsEntry("tenant_id", null)
                    .containsEntry("consumer_owner_scope", "APP").containsEntry("consumer_app_id", 1L)
                    .containsEntry("execution_scope", "PLATFORM").containsEntry("source_app_id", null)
                    .containsEntry("execution_tenant_id", 1L);
        }
    }

    @Test
    void grantsAnOperatorUseThroughTheResourceWithoutRequiringMaterialManagement() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var root = fixture.create(GLOBAL, "operator-use", null);
            var binding = fixture.bind(GLOBAL, GLOBAL, root, null);
            var operator = CredentialTestContexts.readOnly(new CredentialScope(2L, 2L));
            assertThat(operator.hasPermission("credential:material:use")).isFalse();
            try (var lease = fixture.open(binding, POLICY, new CredentialExecution.App(operator, "request:operator"),
                    NOW.plusSeconds(20), 1)) {
                lease.permit().consume();
            }
            assertThat(db.jdbc.queryForMap("""
                    select execution_scope, source_app_id, execution_tenant_id, actor_type, actor_id
                    from credential_use_log where admission_phase='DISPATCH_ADMITTED'
                    """)).containsEntry("execution_scope", "APP").containsEntry("source_app_id", 2L)
                    .containsEntry("execution_tenant_id", 2L).containsEntry("actor_type", "SYS_USER")
                    .containsEntry("actor_id", 101L);
        }
    }

    @Test
    void usesLiveOwningAuthorityAndOriginalDeadlineAtDispatch() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var binding = fixture.bind(GLOBAL, GLOBAL, fixture.create(GLOBAL, "deadline", null), null);
            var app = fixture.appExecution(2L, 2L, "job:91:attempt:2");
            var deniedPermits = new ArrayList<Long>();
            try (var lease = fixture.open(binding, POLICY, app, NOW.plusSeconds(5), 1)) {
                assertThat(lease.permit().expiresAt()).isEqualTo(NOW.plusSeconds(5));
                fixture.clock.now = NOW.plusSeconds(5);
                assertThatThrownBy(lease.permit()::consume).hasMessage("CREDENTIAL_PERMIT_EXPIRED");
            }
            fixture.clock.now = NOW;
            try (var lease = fixture.open(binding, POLICY, app, NOW.plusSeconds(600), 1)) {
                assertThat(lease.permit().expiresAt()).isEqualTo(NOW.plusSeconds(60));
                db.jdbc.update("update credential_fixture_owner set attempt=3 where id=77");
                var permit = lease.permit();
                deniedPermits.add(permit.id());
                assertThatThrownBy(permit::consume).isSameAs(fixture.provider.revokedAttempt);
                assertThatThrownBy(permit::consume).hasMessage("CREDENTIAL_PERMIT_CONSUMED");
            }
            db.jdbc.update("update credential_fixture_owner set attempt=2 where id=77");
            try (var lease = fixture.open(binding, POLICY, app, NOW.plusSeconds(30), 1)) {
                db.jdbc.update("update credential_fixture_owner set revision=8 where id=77");
                var permit = lease.permit();
                deniedPermits.add(permit.id());
                assertThatThrownBy(permit::consume).hasMessage("CREDENTIAL_CONSUMER_POLICY_MISMATCH");
                assertThatThrownBy(permit::consume).hasMessage("CREDENTIAL_PERMIT_CONSUMED");
            }
            db.jdbc.update("update credential_fixture_owner set revision=7 where id=77");
            try (var lease = fixture.open(binding, POLICY, app, NOW.plusSeconds(30), 1)) {
                db.jdbc.update("update credential_fixture_owner set new_execution=false, outstanding=false where id=77");
                fixture.bindingService.unbindScoped(fixture.admin, GLOBAL, binding.id(), 0);
                var permit = lease.permit();
                deniedPermits.add(permit.id());
                assertThatThrownBy(permit::consume).hasMessage("CREDENTIAL_PERMIT_STALE");
                assertThatThrownBy(permit::consume).hasMessage("CREDENTIAL_PERMIT_CONSUMED");
            }
            assertThat(db.jdbc.queryForObject("""
                    select count(*) from credential_use_log where admission_phase='DISPATCH_ADMITTED'
                    """, Integer.class)).isZero();
            var denials = db.jdbc.queryForList("""
                    select permit_id, owner_scope, credential_id, material_version, binding_id, binding_generation,
                        consumer_owner_scope, consumer_id, execution_scope, source_app_id, execution_tenant_id,
                        actor_type, actor_id, execution_reference, outcome_code
                    from credential_use_log where admission_phase='DENIED' order by id
                    """);
            assertThat(denials).extracting(row -> row.get("permit_id")).containsExactlyElementsOf(deniedPermits);
            assertThat(denials).allSatisfy(row -> assertThat(row)
                    .containsEntry("owner_scope", "GLOBAL").containsEntry("credential_id", binding.credentialId())
                    .containsEntry("material_version", 1L).containsEntry("binding_id", binding.id())
                    .containsEntry("binding_generation", 1L).containsEntry("consumer_owner_scope", "GLOBAL")
                    .containsEntry("consumer_id", CONSUMER.id()).containsEntry("execution_scope", "APP")
                    .containsEntry("source_app_id", 2L).containsEntry("execution_tenant_id", 2L)
                    .containsEntry("actor_type", "SYSTEM").containsEntry("actor_id", null)
                    .containsEntry("execution_reference", "job:91:attempt:2")
                    .containsEntry("outcome_code", "CREDENTIAL_USE_DENIED"));
        }
    }

    @Test
    void operationalVerifierErrorsRetainTheirExceptionAndDoNotCreateDenialFacts() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var binding = fixture.bind(GLOBAL, GLOBAL, fixture.create(GLOBAL, "verifier-error", null), null);
            var app = fixture.appExecution(2L, 2L, "job:91:attempt:2");
            var failures = List.of(
                    new ApplicationException(ErrorType.INTERNAL, "FIXTURE_BACKEND_ERROR", "Owning storage is unavailable"),
                    new CredentialException(ErrorType.INTERNAL, "FIXTURE_CREDENTIAL_BACKEND_ERROR"),
                    new CredentialException(ErrorType.BUSINESS, "CREDENTIAL_KEYRING_UNAVAILABLE"),
                    new IllegalStateException("The execution verifier is unavailable"));
            for (var failure : failures) {
                fixture.provider.operationalFailure = null;
                try (var lease = fixture.open(binding, POLICY, app, NOW.plusSeconds(30), 1)) {
                    fixture.provider.operationalFailure = failure;
                    assertThatThrownBy(lease.permit()::consume).isSameAs(failure);
                    assertThat(db.jdbc.queryForList("""
                            select admission_phase from credential_use_log where permit_id=? order by id
                            """, String.class, lease.permit().id())).as(failure.getMessage()).containsExactly("ADMITTED");
                }
            }
        }
    }

    @Test
    void typedAdmissionAndDispatchRequireTheirOwnCommittedTransactions() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var binding = fixture.bind(GLOBAL, GLOBAL, fixture.create(GLOBAL, "transaction", null), null);
            var app = fixture.appExecution(2L, 2L, "job:91:attempt:2");
            assertThatThrownBy(() -> db.transactions.required(() -> fixture.open(binding, POLICY, app,
                    NOW.plusSeconds(30), 1))).hasMessage("CREDENTIAL_NETWORK_TRANSACTION_ACTIVE");
            try (var lease = fixture.open(binding, POLICY, app, NOW.plusSeconds(30), 1)) {
                assertThatThrownBy(() -> db.transactions.required(() -> {
                    lease.permit().consume();
                    return null;
                })).hasMessage("CREDENTIAL_NETWORK_TRANSACTION_ACTIVE");
            }
            assertThat(db.jdbc.queryForList("select admission_phase from credential_use_log", String.class))
                    .containsExactly("ADMITTED");
        }
    }

    @Test
    void fixedVersionBlocksRotationUntilOwnerProvesOriginalRevisionIsDrained() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            long appRoot = fixture.create(APP, "pinned", null);
            var binding = fixture.bind(APP, APP, appRoot, 1L);
            var rotate = new RotateCredentialCommand(APP, appRoot, 0, new CredentialMaterial.ApiKey("replacement"), null);
            assertThatThrownBy(() -> fixture.management.rotate(fixture.admin, rotate)).hasMessage("CREDENTIAL_MATERIAL_PINNED");
            assertThatThrownBy(() -> fixture.bindingService.unbindScoped(fixture.admin, APP, binding.id(), 0))
                    .hasMessage("FIXTURE_REVISION_STILL_ELIGIBLE");
            db.jdbc.update("update credential_fixture_owner set new_execution=false where id=77");
            assertThatThrownBy(() -> fixture.bindingService.unbindScoped(fixture.admin, APP, binding.id(), 0))
                    .hasMessage("FIXTURE_REVISION_STILL_ELIGIBLE");
            db.jdbc.update("update credential_fixture_owner set outstanding=false where id=77");
            assertThat(fixture.bindingService.unbindScoped(fixture.admin, APP, binding.id(), 0).status())
                    .isEqualTo(CredentialBinding.Status.UNBOUND);
            assertThat(fixture.management.rotate(fixture.admin, rotate).currentVersion()).isEqualTo(2);

            var pinnedAgain = fixture.bind(APP, APP, appRoot, 2L);
            assertThat(pinnedAgain.bindingGeneration()).isEqualTo(2);
            assertThat(fixture.management.changeStatus(fixture.admin, APP, appRoot, 1, CredentialStatus.REVOKED).status())
                    .isEqualTo(CredentialStatus.REVOKED);
        }
    }

    @Test
    void consumerGenerationSurvivesChangeOfMaterialOwner() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var tenant = new CredentialScope(1L, 1L);
            var first = fixture.bind(tenant, tenant, fixture.create(tenant, "tenant-material", null), null);
            var appRoot = fixture.create(APP, "shared-material", null);
            assertThatThrownBy(() -> fixture.bind(APP, tenant, appRoot, null)).hasMessage("CREDENTIAL_BINDING_EXISTS");
            db.jdbc.update("update credential_fixture_owner set new_execution=false, outstanding=false where id=77");
            fixture.bindingService.unbindScoped(fixture.admin, tenant, first.id(), 0);
            var second = fixture.bind(APP, tenant, appRoot, null);
            assertThat(second.bindingGeneration()).isEqualTo(2);
            assertThat(fixture.repository.find(tenant, second.id())).isEmpty();
            assertThat(fixture.repository.find(APP, second.id())).contains(second);
        }
    }

    @Test
    void owningResourceLockPrecedesCredentialLockDuringTypedBind() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var root = fixture.create(GLOBAL, "lock-order-bind", null);
            var binding = verifyOwnerLockFirst(db, root, null, () -> fixture.bind(GLOBAL, GLOBAL, root, 1L));
            assertThat(binding.fixedMaterialVersion()).isEqualTo(1L);
        }
    }

    @Test
    void owningResourceLockPrecedesCredentialAndBindingLocksDuringTypedAdmission() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var root = fixture.create(GLOBAL, "lock-order-admission", null);
            var binding = fixture.bind(GLOBAL, GLOBAL, root, null);
            var execution = fixture.appExecution(2L, 2L, "job:91:attempt:2");
            try (var lease = verifyOwnerLockFirst(db, root, binding.id(),
                    () -> fixture.open(binding, POLICY, execution, NOW.plusSeconds(30), 1))) {
                assertThat(lease.binding()).isEqualTo(binding);
                assertThat(db.jdbc.queryForList("""
                        select admission_phase from credential_use_log where permit_id=?
                        """, String.class, lease.permit().id())).containsExactly("ADMITTED");
            }
        }
    }

    @Test
    void owningResourceLockPrecedesCredentialAndBindingLocksDuringTypedDispatch() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var root = fixture.create(GLOBAL, "lock-order-dispatch", null);
            var binding = fixture.bind(GLOBAL, GLOBAL, root, null);
            var execution = fixture.appExecution(2L, 2L, "job:91:attempt:2");
            try (var lease = fixture.open(binding, POLICY, execution, NOW.plusSeconds(30), 1)) {
                var permit = lease.permit();
                verifyOwnerLockFirst(db, root, binding.id(), () -> {
                    permit.consume();
                    return null;
                });
                assertThat(db.jdbc.queryForList("""
                        select admission_phase from credential_use_log where permit_id=? order by id
                        """, String.class, permit.id())).containsExactly("ADMITTED", "DISPATCH_ADMITTED");
                assertThatThrownBy(permit::consume).hasMessage("CREDENTIAL_PERMIT_CONSUMED");
            }
        }
    }

    @Test
    void owningResourceLockPrecedesCredentialAndBindingLocksDuringTypedDetach() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var root = fixture.create(GLOBAL, "lock-order-detach", null);
            var binding = fixture.bind(GLOBAL, GLOBAL, root, 1L);
            db.jdbc.update("update credential_fixture_owner set new_execution=false, outstanding=false where id=77");
            var detached = verifyOwnerLockFirst(db, root, binding.id(),
                    () -> fixture.bindingService.unbindScoped(fixture.admin, GLOBAL, binding.id(), 0));
            assertThat(detached.status()).isEqualTo(CredentialBinding.Status.UNBOUND);
        }
    }

    @Test
    void cloudDispatchRequiresTheExactVendorAndCapsPreclaimedUseAtStsExpiry() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var aliyun = CredentialAuthenticationScheme.ALIYUN_ACCESS_KEY;
            var tencent = CredentialAuthenticationScheme.TENCENT_ACCESS_KEY;
            var endpoint = URI.create("https://native.example/service");
            var policy = nativePolicy(CredentialTarget.nativeProvider(aliyun, "CLOUD_SERVICE", "v1", List.of(endpoint)));
            fixture.provider.targetPolicy = policy;
            var material = new CredentialMaterial.CloudAccessKey(CloudVendor.ALIYUN, "synthetic-native-id",
                    "synthetic-native-key", "synthetic-native-sts", NOW.plusSeconds(5));
            var expired = new CredentialMaterial.CloudAccessKey(CloudVendor.ALIYUN, "synthetic-native-id",
                    "synthetic-native-key", "synthetic-native-sts", NOW);
            assertThatThrownBy(() -> fixture.management.create(fixture.admin,
                    new CreateCredentialCommand(GLOBAL, "expired-sts", "Expired cloud STS", expired, null)))
                    .hasMessage("CREDENTIAL_EXPIRY_INVALID");
            var root = fixture.management.create(fixture.admin, new CreateCredentialCommand(GLOBAL, "native-sts", "Cloud STS",
                    material, NOW.plusSeconds(25)));
            assertThatThrownBy(() -> fixture.management.rotate(fixture.admin,
                    new RotateCredentialCommand(GLOBAL, root.id(), 0, expired, null)))
                    .hasMessage("CREDENTIAL_EXPIRY_INVALID");
            assertThat(root.expiresAt()).isEqualTo(NOW.plusSeconds(5));
            assertThat(db.records.find(GLOBAL, root.id())).contains(root);
            assertThat(db.records.page(new CredentialQuery(GLOBAL, null, null, null, 1, 20, CloudVendor.ALIYUN)).items())
                    .containsExactly(root);
            assertThat(db.records.page(new CredentialQuery(GLOBAL, null, null, null, 1, 20, CloudVendor.TENCENT)).total()).isZero();
            assertThat(db.records.page(new CredentialQuery(APP, null, null, null, 1, 20, CloudVendor.ALIYUN)).total()).isZero();
            var version = db.records.version(GLOBAL, root.id(), 1).orElseThrow();
            assertThat(version.materialFacts().cloudVendor()).isEqualTo(CloudVendor.ALIYUN);
            assertThat(version.materialFacts().expiresAt()).isEqualTo(NOW.plusSeconds(5));

            var otherPolicy = nativePolicy(CredentialTarget.nativeProvider(tencent, "CLOUD_SERVICE", "v1", List.of(endpoint)));
            fixture.provider.targetPolicy = otherPolicy;
            assertThatThrownBy(() -> fixture.bindingService.bindScoped(fixture.admin,
                    new BindCredentialCommand(GLOBAL, root.id(), GLOBAL, CONSUMER, PURPOSE, otherPolicy, tencent, 1L)))
                    .hasMessage("CREDENTIAL_CLOUD_VENDOR_MISMATCH");
            assertThatThrownBy(() -> new BindCredentialCommand(GLOBAL, root.id(), GLOBAL, CONSUMER, PURPOSE,
                    nativePolicy(new CredentialTarget(CredentialTarget.Kind.NATIVE_PROVIDER, policy.target().identity())), aliyun, 1L))
                    .hasMessage("CREDENTIAL_SCOPED_BINDING_INVALID");
            assertThatThrownBy(() -> fixture.bindingService.bindScoped(fixture.admin,
                    new BindCredentialCommand(GLOBAL, root.id(), APP, CONSUMER, PURPOSE, policy, aliyun, 1L)))
                    .hasMessage("CREDENTIAL_SCOPE_MISMATCH");
            var wrongVendor = new CredentialMaterial.CloudAccessKey(CloudVendor.TENCENT, "synthetic-id", "synthetic-key", null, null);
            assertThatThrownBy(() -> fixture.management.rotate(fixture.admin,
                    new RotateCredentialCommand(GLOBAL, root.id(), 0, wrongVendor, null)))
                    .hasMessage("CREDENTIAL_CLOUD_VENDOR_MISMATCH");

            fixture.provider.targetPolicy = policy;
            var binding = fixture.bindingService.bindScoped(fixture.admin,
                    new BindCredentialCommand(GLOBAL, root.id(), GLOBAL, CONSUMER, PURPOSE, policy, aliyun, 1L));
            assertThat(fixture.repository.find(GLOBAL, binding.id())).contains(binding);
            assertThatThrownBy(() -> fixture.management.rotate(fixture.admin,
                    new RotateCredentialCommand(GLOBAL, root.id(), 0, material, null))).hasMessage("CREDENTIAL_MATERIAL_PINNED");
            var execution = fixture.appExecution(2L, 2L, "job:91:attempt:2");
            try (var lease = fixture.open(binding, policy, execution, NOW.plusSeconds(60), 1)) {
                assertThat(lease.material()).isEqualTo(material);
                assertThat(lease.permit().expiresAt()).isEqualTo(NOW.plusSeconds(5));
                lease.permit().consume();
            }
            try (var lease = fixture.open(binding, policy, execution, NOW.plusSeconds(60), 1)) {
                fixture.clock.now = NOW.plusSeconds(5);
                assertThatThrownBy(lease.permit()::consume).hasMessage("CREDENTIAL_PERMIT_EXPIRED");
            }
            assertThatThrownBy(() -> fixture.open(binding, policy, execution, NOW.plusSeconds(60), 1))
                    .hasMessage("CREDENTIAL_INACTIVE");
            assertThat(db.jdbc.queryForList("""
                    select admission_phase from credential_use_log where credential_id=? order by id
                    """, String.class, root.id())).containsExactly("ADMITTED", "DISPATCH_ADMITTED", "ADMITTED", "DENIED");
            assertThat(db.jdbc.queryForObject("""
                    select to_jsonb(l)::text from credential_use_log l
                    where credential_id=? and admission_phase='DISPATCH_ADMITTED'
                    """, String.class, root.id())).contains("job:91:attempt:2")
                    .doesNotContain("synthetic-native", "native.example");
            assertThat(new JsonMapper().writeValueAsString(List.of(root, version, binding)))
                    .doesNotContain("synthetic-native", "native.example", policy.target().identity());
        }
    }

    @Test
    void nativeDispatchRejectsAnOwningRouteWithADifferentRawPath() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var scheme = CredentialAuthenticationScheme.ALIYUN_ACCESS_KEY;
            var policy = nativePolicy(CredentialTarget.nativeProvider(scheme, "CLOUD_SERVICE", "v1",
                    List.of(URI.create("https://native.example/v1/resource"))));
            fixture.provider.targetPolicy = policy;
            var root = fixture.management.create(fixture.admin, new CreateCredentialCommand(GLOBAL, "native-route",
                    "Cloud route", new CredentialMaterial.CloudAccessKey(CloudVendor.ALIYUN, "fixture-id", "fixture-key",
                            null, null), null));
            var binding = fixture.bindingService.bindScoped(fixture.admin, new BindCredentialCommand(GLOBAL,
                    root.id(), GLOBAL, CONSUMER, PURPOSE, policy, scheme, 1L));
            var execution = fixture.appExecution(2L, 2L, "job:91:attempt:2");
            try (var lease = fixture.open(binding, policy, execution, NOW.plusSeconds(30), 1)) {
                fixture.provider.targetPolicy = nativePolicy(CredentialTarget.nativeProvider(scheme, "CLOUD_SERVICE", "v1",
                        List.of(URI.create("https://native.example/v1//resource"))));
                assertThatThrownBy(lease.permit()::consume).hasMessage("CREDENTIAL_CONSUMER_POLICY_MISMATCH");
            }
            assertThat(db.jdbc.queryForList("select admission_phase from credential_use_log order by id", String.class))
                    .containsExactly("ADMITTED", "DENIED");
        }
    }

    @Test
    void rocketAclRequiresTheTypedBrokerProtocolAndItsExactEndpointSet() throws Exception {
        try (var db = new CredentialPostgresFixture()) {
            var fixture = new Fixture(db);
            var scheme = CredentialAuthenticationScheme.ROCKETMQ_ACL;
            var target = CredentialTarget.rocketMq("remoting-v1",
                    List.of(URI.create("tcp://Rocket-A.example:9876"), URI.create("tls://rocket-b.example:9876")));
            assertThat(target).isEqualTo(CredentialTarget.rocketMq("remoting-v1", List.of(
                    URI.create("tls://rocket-b.example:9876"), URI.create("tcp://rocket-a.example:9876"),
                    URI.create("tcp://rocket-a.example:9876"))));
            assertThat(target).isNotEqualTo(CredentialTarget.rocketMq("remoting-v2", List.of(
                    URI.create("tls://rocket-b.example:9876"), URI.create("tcp://rocket-a.example:9876"))));
            assertThatThrownBy(() -> CredentialTarget.rocketMq("remoting-v1", List.of(URI.create("kafka://rocket-a.example:9876"))))
                    .hasMessage("CREDENTIAL_NATIVE_TARGET_INVALID");
            assertThatThrownBy(() -> CredentialTarget.rocketMq("remoting-v1", List.of(URI.create("tcp://id:secret@rocket-a.example:9876"))))
                    .hasMessage("CREDENTIAL_NATIVE_TARGET_INVALID");
            assertThat(target.toString()).doesNotContain("rocket-a.example", "rocket-b.example");

            var policy = nativePolicy(target);
            fixture.provider.targetPolicy = policy;
            var material = new CredentialMaterial.RocketMqAcl("synthetic-acl-id", "synthetic-acl-key");
            var root = fixture.management.create(fixture.admin,
                    new CreateCredentialCommand(APP, "rocket-acl", "RocketMQ ACL", material, null));
            assertThatThrownBy(() -> new BindCredentialCommand(APP, root.id(), APP, CONSUMER, PURPOSE,
                    nativePolicy(new CredentialTarget(CredentialTarget.Kind.BROKER, target.identity())), scheme, 1L))
                    .hasMessage("CREDENTIAL_SCOPED_BINDING_INVALID");
            assertThatThrownBy(() -> new BindCredentialCommand(new CredentialScope(1L, 1L), root.id(), CONSUMER, PURPOSE,
                    URI.create("https://rocket-a.example"), scheme, null, Set.of(), null))
                    .hasMessage("CREDENTIAL_LEGACY_BINDING_INVALID");
            assertThatThrownBy(() -> fixture.bindingService.bindScoped(fixture.admin, new BindCredentialCommand(APP,
                    fixture.create(APP, "passwordless-fixture", null), APP, CONSUMER, PURPOSE, policy, scheme, 1L)))
                    .hasMessage("CREDENTIAL_KIND_MISMATCH");
            var binding = fixture.bindingService.bindScoped(fixture.admin,
                    new BindCredentialCommand(APP, root.id(), APP, CONSUMER, PURPOSE, policy, scheme, 1L));
            assertThat(fixture.repository.find(APP, binding.id())).contains(binding);
            var platform = new CredentialExecution.Platform(1L, "node:live");
            try (var lease = fixture.open(binding, policy, platform, NOW.plusSeconds(30), 1)) {
                assertThat(lease.material()).isEqualTo(material);
                fixture.provider.targetPolicy = nativePolicy(CredentialTarget.rocketMq("remoting-v1",
                        List.of(URI.create("tcp://rocket-c.example:9876"))));
                assertThatThrownBy(lease.permit()::consume).hasMessage("CREDENTIAL_CONSUMER_POLICY_MISMATCH");
            }
            assertThat(db.jdbc.queryForList("select admission_phase from credential_use_log order by id", String.class))
                    .containsExactly("ADMITTED", "DENIED");
        }
    }

    @Test
    void aWaitingNativeAdmissionReadsTheVersionCommittedWithTheLockedRoot() throws Exception {
        try (var db = new CredentialPostgresFixture(); var executor = Executors.newFixedThreadPool(2)) {
            var fixture = new Fixture(db);
            var scheme = CredentialAuthenticationScheme.ALIYUN_ACCESS_KEY;
            var policy = nativePolicy(CredentialTarget.nativeProvider(scheme, "CLOUD_SERVICE", "v1",
                    List.of(URI.create("https://native.example/service"))));
            fixture.provider.targetPolicy = policy;
            var material = new CredentialMaterial.CloudAccessKey(CloudVendor.ALIYUN, "fixture-id", "first-key", null, null);
            var replacement = new CredentialMaterial.CloudAccessKey(CloudVendor.ALIYUN, "fixture-id", "second-key", null, null);
            var root = fixture.management.create(fixture.admin, new CreateCredentialCommand(GLOBAL,
                    "concurrent-cloud", "Concurrent cloud", material, null));
            var binding = fixture.bindingService.bindScoped(fixture.admin, new BindCredentialCommand(GLOBAL,
                    root.id(), GLOBAL, CONSUMER, PURPOSE, policy, scheme, null));
            var rotated = new CountDownLatch(1);
            var commit = new CountDownLatch(1);
            var rotation = executor.submit(() -> db.transactions.required(() -> {
                fixture.management.rotate(fixture.admin, new RotateCredentialCommand(GLOBAL, root.id(), 0, replacement, null));
                rotated.countDown();
                try {
                    if (!commit.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Rotation fixture timed out");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                return null;
            }));
            try {
                assertThat(rotated.await(5, TimeUnit.SECONDS)).isTrue();
                var waiting = executor.submit(() -> {
                    var execution = fixture.appExecution(2L, 2L, "job:91:attempt:2");
                    try (var lease = fixture.open(binding, policy, execution, NOW.plusSeconds(30), 1)) {
                        lease.permit().consume();
                        return lease.material();
                    }
                });
                long stopAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                boolean blocked;
                do {
                    blocked = Boolean.TRUE.equals(db.jdbc.queryForObject("""
                            select exists(select 1 from pg_stat_activity where wait_event_type='Lock'
                              and query ilike '%from credential %' and query ilike '%for update%')
                            """, Boolean.class));
                    if (!blocked) Thread.sleep(10);
                } while (!blocked && !waiting.isDone() && System.nanoTime() < stopAt);
                assertThat(blocked).as("native admission waits on the rotating credential").isTrue();
                commit.countDown();
                rotation.get(5, TimeUnit.SECONDS);
                assertThat(waiting.get(5, TimeUnit.SECONDS)).isEqualTo(replacement);
            } finally {
                commit.countDown();
            }
        }
    }

    private static CredentialConsumerPolicy nativePolicy(CredentialTarget target) {
        return new CredentialConsumerPolicy(target, POLICY.revision(), POLICY.securityConfigurationDigest());
    }

    private static <T> T verifyOwnerLockFirst(CredentialPostgresFixture db, long root, Long bindingId,
            Callable<T> operation) throws Exception {
        try (var executor = Executors.newSingleThreadExecutor(); var owner = db.source.getConnection()) {
            owner.setAutoCommit(false);
            int ownerPid;
            try (var lock = owner.createStatement(); var locked = lock.executeQuery(
                    "select pg_backend_pid() from credential_fixture_owner where id=77 for update")) {
                assertThat(locked.next()).isTrue();
                ownerPid = locked.getInt(1);
            }
            var pending = executor.submit(operation);
            try {
                long stopAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                boolean waiting;
                do {
                    waiting = Boolean.TRUE.equals(db.jdbc.queryForObject("""
                            select exists(select 1 from pg_stat_activity where wait_event_type='Lock'
                              and ?=any(pg_blocking_pids(pid))
                              and query='select * from credential_fixture_owner where id=$1 for update')
                            """, Boolean.class, ownerPid));
                    if (!waiting) Thread.sleep(10);
                } while (!waiting && !pending.isDone() && System.nanoTime() < stopAt);
                assertThat(waiting).as("worker is blocked by the owning resource lock").isTrue();
                verifyNowaitLock(owner, "select id from credential where id=? for update nowait", root);
                if (bindingId != null) {
                    verifyNowaitLock(owner, "select id from credential_binding where id=? for update nowait", bindingId);
                }
            } finally {
                owner.rollback();
            }
            return pending.get(5, TimeUnit.SECONDS);
        }
    }

    private static void verifyNowaitLock(Connection connection, String sql, long id) throws Exception {
        try (var query = connection.prepareStatement(sql)) {
            query.setLong(1, id);
            try (var locked = query.executeQuery()) {
                assertThat(locked.next()).isTrue();
            }
        }
    }

    private static final class Fixture {
        final MutableClock clock = new MutableClock();
        final SecurityContext admin = CredentialTestContexts.admin(1L, true, Set.of());
        final MybatisCredentialBindingRepository repository;
        final CredentialManagementService management;
        final CredentialBindingService bindingService;
        final CredentialAccessService access;
        final FixtureConsumer provider;

        Fixture(CredentialPostgresFixture db) {
            db.jdbc.execute("""
                    create table credential_fixture_owner(id bigint primary key, revision bigint not null,
                        attempt integer not null, new_execution boolean not null, outstanding boolean not null)
                    """);
            db.jdbc.update("insert into credential_fixture_owner values(77,7,2,true,true)");
            db.jdbc.update("""
                    insert into sys_tenant_app(id, tenant_id, app_id, status, enabled_at, created_at, updated_at)
                    values(77001, 2, 2, 'ACTIVE', now(), now(), now())
                    """);
            var ids = new AtomicLong(55_000);
            var json = new JsonMapper();
            var codec = new CredentialMaterialCodec(json);
            var cipher = new KeyringCredentialCipher(Map.of("v1", new byte[32]), "v1");
            repository = new MybatisCredentialBindingRepository(db.sql.getMapper(CredentialBindingMapper.class),
                    db.sql.getMapper(CredentialUseLogMapper.class), json);
            provider = new FixtureConsumer(db);
            var consumers = new RegisteredCredentialConsumers(List.of(), List.of(provider));
            management = new CredentialManagementService(db.records, cipher, codec, db.transactions, ids::incrementAndGet,
                    clock, new PinnedCredentialLifecycle(repository, null),
                    new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(clock)));
            bindingService = new CredentialBindingService(db.records, repository, consumers, db.transactions,
                    ids::incrementAndGet, clock);
            access = new CredentialAccessService(db.records, repository, consumers, cipher, codec, db.transactions,
                    ids::incrementAndGet, clock);
        }

        long create(CredentialScope scope, String code, Instant expiry) {
            return management.create(admin, new CreateCredentialCommand(scope, code, code,
                    new CredentialMaterial.ApiKey("synthetic-test-material"), expiry)).id();
        }

        CredentialBinding bind(CredentialScope material, CredentialScope consumer, Long id, Long pin) {
            return bindingService.bindScoped(admin, new BindCredentialCommand(material, id, consumer, CONSUMER, PURPOSE,
                    POLICY, CredentialAuthenticationScheme.API_KEY, pin));
        }

        CredentialExecution.App appExecution(long appId, long tenantId, String reference) {
            var user = CredentialTestContexts.user(new CredentialScope(appId, tenantId));
            return new CredentialExecution.App(SecurityContext.systemExecution(user.tenantContext(), user.appContext(),
                    "trace", reference), reference);
        }

        CredentialMaterialLease open(CredentialBinding binding,
                CredentialConsumerPolicy policy, CredentialExecution execution, Instant deadline, long generation) {
            return access.openMaterial(new CredentialUseContext(binding.scope(), binding.consumerScope(), CONSUMER,
                    PURPOSE, policy, deadline, execution, generation), binding.id());
        }
    }

    private static final class FixtureConsumer implements ScopedCredentialConsumerPort {
        private final CredentialPostgresFixture db;
        final ApplicationException revokedAttempt = new ApplicationException(ErrorType.FORBIDDEN,
                "FIXTURE_EXECUTION_DENIED", "Owning module refused the execution",
                Map.of("internalDetail", "synthetic-verifier-detail"));
        boolean platformEnabled = true;
        RuntimeException operationalFailure;
        CredentialConsumerPolicy targetPolicy = POLICY;

        FixtureConsumer(CredentialPostgresFixture db) {
            this.db = db;
        }

        @Override public String consumerType() { return CONSUMER.type(); }

        @Override public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
            return policy(lock(command.consumer().id()));
        }

        @Override public void lockForUnbinding(SecurityContext context, CredentialBinding binding) {
            var owner = lock(binding.consumer().id());
            if ((boolean) owner.get("new_execution") || (boolean) owner.get("outstanding")) {
                throw new CredentialException(ErrorType.CONFLICT, "FIXTURE_REVISION_STILL_ELIGIBLE");
            }
        }

        @Override public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
                CredentialExecution.App execution) {
            return db.transactions.required(() -> {
                var owner = lock(binding.consumer().id());
                if (operationalFailure != null) throw operationalFailure;
                if (execution.sourceAppId() != 2L || execution.tenantId() != 2L) throw denied();
                if (execution.securityContext().authMethod() == AuthenticationMethod.SYSTEM_EXECUTION) {
                    if (!execution.reference().equals("job:91:attempt:" + owner.get("attempt"))) throw revokedAttempt;
                } else if (!Long.valueOf(901).equals(execution.securityContext().sessionId())
                        || !execution.reference().equals("request:operator")) {
                    throw denied();
                }
                return policy(owner);
            });
        }

        @Override public CredentialConsumerPolicy lockForPlatformUse(CredentialUseContext context, CredentialBinding binding,
                CredentialExecution.Platform execution) {
            if (!platformEnabled) return ScopedCredentialConsumerPort.super.lockForPlatformUse(context, binding, execution);
            var owner = lock(binding.consumer().id());
            if (execution.tenantId() != 1L || !execution.reference().equals("node:live")) throw denied();
            return policy(owner);
        }

        private Map<String, Object> lock(long id) {
            return db.jdbc.queryForMap("select * from credential_fixture_owner where id=? for update", id);
        }

        private CredentialConsumerPolicy policy(Map<String, Object> owner) {
            return new CredentialConsumerPolicy(targetPolicy.target(), (long) owner.get("revision"),
                    targetPolicy.securityConfigurationDigest());
        }

        private static CredentialException denied() {
            return new CredentialException(ErrorType.FORBIDDEN, "FIXTURE_EXECUTION_DENIED");
        }
    }

    private static final class MutableClock extends Clock {
        Instant now = NOW;
        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
    }
}
