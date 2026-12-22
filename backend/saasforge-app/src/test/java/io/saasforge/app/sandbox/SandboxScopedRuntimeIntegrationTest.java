package io.saasforge.app.sandbox;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.sandbox.application.CreateSandboxCommand;
import io.saasforge.sandbox.application.InspectSandboxCommand;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxInstanceView;
import io.saasforge.sandbox.core.metadata.SandboxProfile;
import io.saasforge.sandbox.core.metadata.SandboxProviderRoute;
import io.saasforge.sandbox.core.metadata.SandboxTemplate;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxOperationNotFoundException;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxGlobalMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxProfileRepository;
import io.saasforge.sandbox.port.SandboxProviderRouteRepository;
import io.saasforge.sandbox.port.SandboxTemplateRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "saasforge.redis.enabled=false",
                "saasforge.messaging.enabled=false",
                "saasforge.ocr.enabled=false",
                "saasforge.ai.enabled=false",
                "saasforge.sandbox.enabled=true",
                "saasforge.sandbox.opensandbox.enabled=true",
                "saasforge.sandbox.credentials.active-key-version=v1",
                "saasforge.sandbox.credentials.keys-by-version.v1="
                        + "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
        }
)
@Import(SandboxApplicationTestConfiguration.class)
class SandboxScopedRuntimeIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final AtomicLong IDS = new AtomicLong(9_000_000L);

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private SandboxGateway gateway;

    @Autowired
    private SandboxTemplateRepository templates;

    @Autowired
    private SandboxProfileRepository profiles;

    @Autowired
    private SandboxProviderRouteRepository routes;

    @Autowired
    private SandboxInstanceRepository instances;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactions;

    @Autowired
    private io.saasforge.sandbox.port.SandboxOperationRepository operations;

    @Autowired
    private io.saasforge.sandbox.application.SandboxOperationAcceptanceService acceptance;

    @Autowired
    private io.saasforge.sandbox.application.management.SandboxInteractionService interactions;

    // This suite drives acceptance explicitly; persist delivery jobs without racing a real worker.
    @MockitoBean(name = "sandboxDeliveryExecutor")
    private ThreadPoolTaskExecutor sandboxDeliveryExecutor;

    @org.junit.jupiter.api.BeforeEach
    void seedRuntimeScopes() throws Exception {
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 1L, 10L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 2L, 10L);
    }

    @Test
    void reconciliationPersistsTheEffectPhaseBeforeTheNextDeliveryAndRollsBackAtomically() {
        var instance = persistedRunningInstance();
        var actor = SandboxActorRef.sysUser(99L);
        Instant now = Instant.now();
        var operation = io.saasforge.sandbox.core.runtime.SandboxOperation.pending(nextId(), instance.scope(), instance.id(),
                io.saasforge.sandbox.core.runtime.SandboxOperationType.FILE_LIST, digest('b'),
                "original-directory-list-" + instance.id(), now);
        operation.markInFlight(now, operation.fencingToken());
        operation.markUnknown(now, operation.fencingToken(), new io.saasforge.sandbox.core.runtime.SandboxError(
                "SANDBOX_DECODE_UNKNOWN", io.saasforge.sandbox.core.runtime.SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                "original response could not be decoded", false));
        operations.insert(operation, "{}");
        assertThat(operations.advanceProviderEffect(instance.scope(), operation.id(), 0,
                io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.NOT_STARTED,
                io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.DATA_PLANE_PENDING, digest('d'), now)).isTrue();
        var command = new io.saasforge.sandbox.application.ReconcileSandboxOperationCommand(instance.scope(), actor, operation.id());

        assertThatThrownBy(() -> gateway.reconcile(new io.saasforge.sandbox.application.ReconcileSandboxOperationCommand(
                new SandboxRuntimeScope(instance.scope().tenantId(), 2L), actor, operation.id())))
                .isInstanceOf(SandboxOperationNotFoundException.class);
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            gateway.reconcile(command);
            throw new IllegalStateException("rollback reconciliation");
        })).hasMessage("rollback reconciliation");
        var rolledBack = operations.findById(instance.scope(), operation.id()).orElseThrow();
        assertThat(rolledBack.status()).isEqualTo(io.saasforge.sandbox.core.runtime.SandboxOperationStatus.UNKNOWN);
        assertThat(rolledBack.providerEffect().phase())
                .isEqualTo(io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.DATA_PLANE_PENDING);
        assertThat(rolledBack.providerEffect().version()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from async_job where idempotency_key like ?", Long.class,
                "sandbox-reconcile-" + operation.id() + "-%")).isZero();

        gateway.reconcile(command);

        var recovered = operations.findById(instance.scope(), operation.id()).orElseThrow();
        assertThat(recovered.status()).isEqualTo(io.saasforge.sandbox.core.runtime.SandboxOperationStatus.PENDING);
        assertThat(recovered.providerEffect().phase())
                .isEqualTo(io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.RECONCILING);
        assertThat(recovered.providerEffect().version()).isEqualTo(2);
        assertThat(recovered.providerEffect().providerReferenceDigest()).isEqualTo(digest('d'));
        assertThat(recovered.canonicalRequestDigest()).isEqualTo(digest('b'));
        assertThat(recovered.idempotencyKey()).isEqualTo(operation.idempotencyKey());
        assertThat(recovered.fencingToken()).isEqualTo(operation.fencingToken() + 1);
        assertThat(new io.saasforge.sandbox.application.PersistentSandboxProviderEffectRecorder(
                operations, instance.scope(), operation.id(), java.time.Clock.systemUTC()).current())
                .isEqualTo(recovered.providerEffect());
        assertThat(jdbc.queryForObject("select count(*) from async_job where idempotency_key like ?", Long.class,
                "sandbox-reconcile-" + operation.id() + "-%")).isEqualTo(1L);
    }

    @Test
    void providerSessionCasPersistsExpiryOnceAndOrdinaryReadbackCanRefreshIt() {
        var instance = persistedRunningInstance();
        long previousVersion = instance.versionNo();
        long previousSessionVersion = instance.providerSessionVersion();
        Instant now = Instant.now();
        Instant physicalExpiry = now.plusSeconds(1800).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        instance.replaceProtectedProviderSession("application/json", "{\"content\":\"session fixture\"}",
                digest('d'), instance.fencingToken(), now);
        instance.recordProviderSessionExpiresAt(physicalExpiry, instance.fencingToken(), now);
        assertThat(instances.updateProviderSessionIfMatches(instance, previousVersion, instance.fencingToken(),
                previousSessionVersion, null)).isTrue();
        var stored = instances.findById(instance.scope(), instance.id()).orElseThrow();
        assertThat(stored.providerSessionExpiresAt()).contains(physicalExpiry);
        assertThat(stored.providerSessionVersion()).isEqualTo(previousSessionVersion + 1);
        assertThat(instances.updateProviderSessionIfMatches(instance, previousVersion, instance.fencingToken(),
                previousSessionVersion, null)).isFalse();
        Instant renewedExpiry = physicalExpiry.plusSeconds(300);
        stored.recordProviderSessionExpiresAt(renewedExpiry, stored.fencingToken(), now.plusSeconds(1));
        assertThat(instances.updateIfVersionMatches(stored, stored.versionNo())).isTrue();
        assertThat(instances.findById(instance.scope(), instance.id()).orElseThrow().providerSessionExpiresAt())
                .contains(renewedExpiry);
        assertThat(instances.findById(new SandboxRuntimeScope(instance.scope().tenantId(), 2L), instance.id())).isEmpty();
    }

    @Test
    void completedEmptyKillPersistsTerminalInstanceAndOperationTogether() {
        var instance = persistedRunningInstance();
        gateway.requestTerminate(new io.saasforge.sandbox.application.RequestSandboxTerminateCommand(
                instance.scope(), SandboxActorRef.sysUser(99L), instance.id(), "USER_REQUESTED", "empty-kill-" + instance.id()));
        var terminating = instances.findById(instance.scope(), instance.id()).orElseThrow();
        var kill = operations.findLatestByType(instance.scope(), instance.id(),
                io.saasforge.sandbox.core.runtime.SandboxOperationType.SANDBOX_KILL).orElseThrow();
        var completion = new io.saasforge.sandbox.application.SandboxProviderOperationCompletion(instance.scope(),
                instance.providerCode(), instance.providerBindingDigest(), instance.id(), kill.id(), kill.operationType(),
                kill.canonicalRequestDigest(), terminating.fencingToken(),
                new io.saasforge.sandbox.provider.SandboxProviderOperationResult.Completed(
                        new io.saasforge.sandbox.provider.SandboxProviderResultPayload.Empty(),
                        new io.saasforge.sandbox.provider.SandboxProviderReceipt("kill-receipt", Instant.now()),
                        new io.saasforge.sandbox.provider.SandboxProviderSessionUpdate.Clear()), Instant.now(), false);
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            acceptance.accept(completion);
            throw new IllegalStateException("rollback kill acceptance");
        })).hasMessage("rollback kill acceptance");
        assertThat(instances.findById(instance.scope(), instance.id()).orElseThrow().status())
                .isEqualTo(io.saasforge.sandbox.core.runtime.SandboxInstanceStatus.TERMINATING);
        assertThat(operations.findById(instance.scope(), kill.id()).orElseThrow().status())
                .isEqualTo(io.saasforge.sandbox.core.runtime.SandboxOperationStatus.PENDING);

        acceptance.accept(completion);

        assertThat(instances.findById(instance.scope(), instance.id()).orElseThrow().status())
                .isEqualTo(io.saasforge.sandbox.core.runtime.SandboxInstanceStatus.TERMINATED);
        assertThat(operations.findById(instance.scope(), kill.id()).orElseThrow().status())
                .isEqualTo(io.saasforge.sandbox.core.runtime.SandboxOperationStatus.SUCCEEDED);
        assertThat(instances.findById(new SandboxRuntimeScope(instance.scope().tenantId(), 2L), instance.id())).isEmpty();
    }

    @Test
    void rejectedTerminationIsEligibleForRecoveryButPendingRetryIsNot() {
        var instance = persistedRunningInstance();
        var actor = SandboxActorRef.sysUser(99L);
        gateway.requestTerminate(new io.saasforge.sandbox.application.RequestSandboxTerminateCommand(
                instance.scope(), actor, instance.id(), "USER_REQUESTED", "kill-first-" + instance.id()));
        var terminating = instances.findById(instance.scope(), instance.id()).orElseThrow();
        var kill = operations.findLatestByType(instance.scope(), instance.id(),
                io.saasforge.sandbox.core.runtime.SandboxOperationType.SANDBOX_KILL).orElseThrow();
        Instant scanAt = instance.expiresAt().plusSeconds(1);
        assertThat(instances.findExpiredLive(scanAt, 100)).extracting(SandboxInstance::id).doesNotContain(instance.id());
        acceptance.accept(new io.saasforge.sandbox.application.SandboxProviderOperationCompletion(instance.scope(),
                instance.providerCode(), instance.providerBindingDigest(), instance.id(), kill.id(), kill.operationType(),
                kill.canonicalRequestDigest(), terminating.fencingToken(), new io.saasforge.sandbox.provider.SandboxProviderOperationResult.Rejected(
                        new io.saasforge.sandbox.core.runtime.SandboxError("SANDBOX_REFUSED",
                                io.saasforge.sandbox.core.runtime.SandboxErrorCategory.PERMANENT, "refused", false)), Instant.now(), false));
        assertThat(instances.findExpiredLive(scanAt, 100)).extracting(SandboxInstance::id).contains(instance.id());
        gateway.requestTerminate(new io.saasforge.sandbox.application.RequestSandboxTerminateCommand(
                instance.scope(), actor, instance.id(), "USER_REQUESTED", "kill-retry-" + instance.id()));
        assertThat(instances.findExpiredLive(scanAt, 100)).extracting(SandboxInstance::id).doesNotContain(instance.id());
    }

    @Test
    void lowerIdUnresolvedKillSuppressesExpiryRegardlessOfOtherAppOperations() {
        var instance = persistedRunningInstance();
        var actor = SandboxActorRef.sysUser(99L);
        gateway.requestTerminate(new io.saasforge.sandbox.application.RequestSandboxTerminateCommand(
                instance.scope(), actor, instance.id(), "USER_REQUESTED", "high-kill-" + instance.id()));
        var terminating = instances.findById(instance.scope(), instance.id()).orElseThrow();
        var refused = operations.findLatestByType(instance.scope(), instance.id(),
                io.saasforge.sandbox.core.runtime.SandboxOperationType.SANDBOX_KILL).orElseThrow();
        acceptance.accept(new io.saasforge.sandbox.application.SandboxProviderOperationCompletion(instance.scope(),
                instance.providerCode(), instance.providerBindingDigest(), instance.id(), refused.id(), refused.operationType(),
                refused.canonicalRequestDigest(), terminating.fencingToken(), new io.saasforge.sandbox.provider.SandboxProviderOperationResult.Rejected(
                        new io.saasforge.sandbox.core.runtime.SandboxError("SANDBOX_REFUSED",
                                io.saasforge.sandbox.core.runtime.SandboxErrorCategory.PERMANENT, "refused", false)), Instant.now(), false));
        Instant scanAt = instance.expiresAt().plusSeconds(1);
        Long lowerId = jdbc.queryForObject("select min(id) - 1 from sandbox_operation", Long.class);
        assertThat(lowerId).isPositive().isLessThan(refused.id());
        var pending = io.saasforge.sandbox.core.runtime.SandboxOperation.pending(lowerId, instance.scope(), instance.id(),
                io.saasforge.sandbox.core.runtime.SandboxOperationType.SANDBOX_KILL, digest('b'), "low-kill-" + instance.id(), Instant.now());
        operations.insert(pending, "{}");
        assertThat(instances.findExpiredLive(scanAt, 100)).extracting(SandboxInstance::id).doesNotContain(instance.id());
        assertThatThrownBy(() -> gateway.requestTerminate(new io.saasforge.sandbox.application.RequestSandboxTerminateCommand(
                instance.scope(), actor, instance.id(), "USER_REQUESTED", "third-kill-" + instance.id())))
                .isInstanceOf(io.saasforge.sandbox.core.runtime.SandboxException.class);
        jdbc.update("update sandbox_operation set source_app_id = 2 where id = ?", lowerId);
        assertThat(instances.findExpiredLive(scanAt, 100)).extracting(SandboxInstance::id).contains(instance.id());
    }

    @Test
    void actualAcceptancePersistsOneMeasuredUsageAcrossDuplicateDelivery() {
        var instance = persistedRunningInstance();
        var operation = io.saasforge.sandbox.core.runtime.SandboxOperation.pending(nextId(), instance.scope(), instance.id(),
                io.saasforge.sandbox.core.runtime.SandboxOperationType.FILE_READ, digest('a'), "read-" + instance.id(), Instant.now());
        operation.recordOrigin(new io.saasforge.sandbox.core.runtime.SandboxOperationOrigin("CUSTOMER", 99L, null, "FILE_READ"));
        operations.insert(operation, "{}");
        var result = new io.saasforge.sandbox.provider.SandboxProviderOperationResult.Completed(
                new io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult(new byte[]{1, 2, 3}, 0, true, digest('b')),
                new io.saasforge.sandbox.provider.SandboxProviderReceipt("read-receipt", Instant.now()),
                new io.saasforge.sandbox.provider.SandboxProviderSessionUpdate.Unchanged());
        var completion = new io.saasforge.sandbox.application.SandboxProviderOperationCompletion(instance.scope(),
                instance.providerCode(), instance.providerBindingDigest(), instance.id(), operation.id(), operation.operationType(),
                operation.canonicalRequestDigest(), instance.fencingToken(), result, Instant.now(), false);
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            acceptance.accept(completion);
            throw new IllegalStateException("rollback acceptance");
        })).hasMessage("rollback acceptance");
        assertThat(jdbc.queryForObject("select count(*) from usage_record where source_type='SANDBOX' and execution_reference_type='SANDBOX_OPERATION' and execution_reference_id = ?::text", Long.class, operation.id()))
                .isZero();
        assertThat(operations.findById(instance.scope(), operation.id()).orElseThrow().status())
                .isEqualTo(io.saasforge.sandbox.core.runtime.SandboxOperationStatus.PENDING);
        acceptance.accept(completion);
        acceptance.accept(completion);
        assertThat(jdbc.queryForObject("select count(*) from usage_record where source_type='SANDBOX' and execution_reference_type='SANDBOX_OPERATION' and execution_reference_id = ?::text", Long.class, operation.id()))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("select m.quantity::text from usage_record u join usage_measurement m on m.record_id=u.id and m.source_app_id=u.source_app_id and m.tenant_id=u.tenant_id where u.source_type='SANDBOX' and u.execution_reference_type='SANDBOX_OPERATION' and u.execution_reference_id = ?::text and m.metric_code='fileReadBytes'", String.class,
                operation.id())).isEqualTo("3");
        assertThat(jdbc.queryForObject("select requested_by_type from usage_record where execution_reference_id=?::text", String.class, operation.id())).isEqualTo("CUSTOMER");
        assertThat(jdbc.queryForObject("select requested_by_id from usage_record where execution_reference_id=?::text", Long.class, operation.id())).isEqualTo(99L);
        assertThat(jdbc.queryForObject("select request_session_id from usage_record where execution_reference_id=?::text", Long.class, operation.id())).isNull();
        assertThat(operations.findById(new SandboxRuntimeScope(instance.scope().tenantId(), 2L), operation.id())).isEmpty();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(longs = {1, 2})
    void authorizedResultReadsUseNativeFactsAcrossAppsWhenCentralWritesAreRejected(long app) {
        var scope = new SandboxRuntimeScope(10L, app);
        var instance = persistedRunningInstance(scope);
        var operation = io.saasforge.sandbox.core.runtime.SandboxOperation.pending(nextId(), scope, instance.id(),
                io.saasforge.sandbox.core.runtime.SandboxOperationType.FILE_READ, digest('a'), "management-read-" + instance.id(), Instant.now());
        operation.recordOrigin(new io.saasforge.sandbox.core.runtime.SandboxOperationOrigin("CUSTOMER", 99L, null, "FILE_READ"));
        operations.insert(operation, "{}");
        var result = new io.saasforge.sandbox.provider.SandboxProviderOperationResult.Completed(
                new io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult(new byte[]{1, 2, 3}, 0, true, digest('b')),
                new io.saasforge.sandbox.provider.SandboxProviderReceipt("management-read-receipt-" + operation.id(), Instant.now()),
                new io.saasforge.sandbox.provider.SandboxProviderSessionUpdate.Unchanged());
        acceptance.accept(new io.saasforge.sandbox.application.SandboxProviderOperationCompletion(scope,
                instance.providerCode(), instance.providerBindingDigest(), instance.id(), operation.id(), operation.operationType(),
                operation.canonicalRequestDigest(), instance.fencingToken(), result, Instant.now(), false));
        long auditBefore = jdbc.queryForObject("select count(*) from audit_log", Long.class);
        jdbc.execute("alter table audit_log add constraint sandbox_result_test_no_central_write check(false) not valid");
        try {
            var caller = managementContext(app);
            var read = interactions.result(caller, instance.id(), operation.id());
            assertThat(read.operation().status()).isEqualTo(io.saasforge.sandbox.core.runtime.SandboxOperationStatus.SUCCEEDED);
            assertThat(read.result().scope()).isEqualTo(scope);
            assertThat(read.result().payload()).containsEntry("bytesBase64", "AQID");
            assertThatThrownBy(() -> interactions.result(managementContext(app == 1L ? 2L : 1L), instance.id(), operation.id()))
                    .isInstanceOf(io.saasforge.sandbox.core.runtime.SandboxException.class);
            assertThatThrownBy(() -> interactions.result(caller.withSessionId(null), instance.id(), operation.id()))
                    .isInstanceOf(io.saasforge.error.ApplicationException.class);
            assertThat(jdbc.queryForObject("select count(*) from audit_log", Long.class)).isEqualTo(auditBefore);
            assertThat(operations.findById(scope, operation.id()).orElseThrow().status())
                    .isEqualTo(io.saasforge.sandbox.core.runtime.SandboxOperationStatus.SUCCEEDED);
            assertThat(jdbc.queryForObject("select count(*) from usage_record where source_type='SANDBOX' and execution_reference_id=?::text", Long.class, operation.id())).isOne();
        } finally { jdbc.execute("alter table audit_log drop constraint sandbox_result_test_no_central_write"); }
    }

    private static io.saasforge.security.SecurityContext managementContext(Long app) {
        return new io.saasforge.security.SecurityContext(
                new io.saasforge.security.TenantContext(10L, "sandbox", "BUSINESS", "Sandbox tenant", 1),
                new io.saasforge.security.AppContext(app, "sandbox-app-" + app, "Sandbox App", 1),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 99L, "Manager", "INTERNAL"),
                java.util.Set.of(), java.util.Set.of("sandbox:instance:operate"),
                java.util.List.of(new io.saasforge.security.SecurityDataScope("sandbox:instance", io.saasforge.security.DataScopeType.ALL, null)),
                "sandbox-result-test").withSessionId(41L);
    }

    private SandboxInstance persistedRunningInstance() {
        return persistedRunningInstance(new SandboxRuntimeScope(10L, 1L));
    }

    private SandboxInstance persistedRunningInstance(SandboxRuntimeScope scope) {
        String code = "lifecycle-" + nextId();
        seedMetadata(new SandboxGlobalMetadataScope(), code, code, code, digest('1'), digest('2'), digest('3'));
        var created = gateway.create(createCommand(scope, code, code, code, code));
        var instance = instances.findById(scope, created.sandboxId()).orElseThrow();
        instance.protectProviderBinding("application/json", "{\"content\":\"binding fixture\"}", digest('a'),
                Instant.now(), "test-scope", instance.fencingToken());
        instance.acceptProviderInstanceReference("provider-" + instance.id(), instance.fencingToken(), Instant.now());
        instance.transitionTo(io.saasforge.sandbox.core.runtime.SandboxInstanceStatus.PROVISIONING, Instant.now(), instance.fencingToken());
        instance.transitionTo(io.saasforge.sandbox.core.runtime.SandboxInstanceStatus.RUNNING, Instant.now(), instance.fencingToken());
        assertThat(instances.updateIfVersionMatches(instance, instance.versionNo())).isTrue();
        assertThat(instances.countPlatformInstances(instance.providerCode()))
                .containsKey(io.saasforge.sandbox.core.runtime.SandboxInstanceStatus.RUNNING);
        return instance;
    }

    @Test
    void concurrentCreationCommitsOneIdentityOperationAndDeliveryAndPreservesAppScope() throws Exception {
        String suffix = Long.toString(nextId());
        String code = "creation-race-" + suffix;
        seedMetadata(new SandboxGlobalMetadataScope(), code, code, code, digest('1'), digest('2'), digest('3'));
        var scope = new SandboxRuntimeScope(10L, 1L);
        var command = createCommand(scope, code, code, code, "same-key-" + suffix);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            var start = new java.util.concurrent.CountDownLatch(1);
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<SandboxInstanceView>>();
            for (int index = 0; index < 4; index++) {
                tasks.add(executor.submit(() -> { start.await(); return gateway.create(command); }));
            }
            start.countDown();
            var ids = new java.util.HashSet<Long>();
            for (var task : tasks) {
                ids.add(task.get(20, java.util.concurrent.TimeUnit.SECONDS).sandboxId());
            }
            assertThat(ids).hasSize(1);
            long id = ids.iterator().next();
            assertThat(jdbc.queryForObject("select count(*) from sandbox_operation where sandbox_id = ?", Long.class, id))
                    .isEqualTo(1L);
            assertThat(jdbc.queryForObject("select count(*) from sandbox_creation_request where sandbox_id = ?", Long.class, id))
                    .isEqualTo(1L);
            assertThat(jdbc.queryForObject("select requested_by_id from sandbox_creation_request where sandbox_id = ?", Long.class, id))
                    .isEqualTo(99L);
            assertThat(jdbc.queryForObject("select count(*) from async_job where idempotency_key in "
                    + "(select 'sandbox-delivery-' || id from sandbox_operation where sandbox_id = ?)", Long.class, id)).isEqualTo(1L);
            var other = gateway.create(createCommand(new SandboxRuntimeScope(10L, 2L), code, code, code, command.idempotencyKey()));
            assertThat(other.sandboxId()).isNotEqualTo(id);
            assertThat(instances.findById(scope, other.sandboxId())).isEmpty();
            var changed = new CreateSandboxCommand(scope, command.actor(), "TEST", "different",
                    code, 1, code, 1, code, 1, command.idempotencyKey());
            assertThatThrownBy(() -> gateway.create(changed)).hasMessageContaining("idempotency");
        }
    }

    @Test
    void rolledBackCreationDoesNotReserveKeyOrLeaveOrphanDelivery() {
        String code = "creation-rollback-" + nextId();
        seedMetadata(new SandboxGlobalMetadataScope(), code, code, code, digest('1'), digest('2'), digest('3'));
        var command = createCommand(new SandboxRuntimeScope(10L, 1L), code, code, code, code);
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        var rolledBackId = new AtomicLong();
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            rolledBackId.set(gateway.create(command).sandboxId());
            throw new IllegalStateException("force rollback");
        })).hasMessage("force rollback");
        assertThat(jdbc.queryForObject("select count(*) from sandbox_creation_request where sandbox_id = ?", Long.class,
                rolledBackId.get())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sandbox_operation where sandbox_id = ?", Long.class,
                rolledBackId.get())).isZero();
        assertThat(instances.findById(command.scope(), rolledBackId.get())).isEmpty();
        assertThat(gateway.create(command).sandboxId()).isNotEqualTo(rolledBackId.get());
    }

    @Test
    @Transactional
    void appContextUsesGlobalMetadataFallbackAndRejectsCrossSourceAppRuntimeReads() {
        String suffix = Long.toString(nextId());
        String templateCode = "global-template-" + suffix;
        String profileCode = "global-profile-" + suffix;
        String routeCode = "global-route-" + suffix;
        seedMetadata(new SandboxGlobalMetadataScope(), templateCode, profileCode, routeCode, digest('1'), digest('2'), digest('3'));
        SandboxRuntimeScope scope = new SandboxRuntimeScope(10L, 2L);

        SandboxInstanceView created = gateway.create(createCommand(scope, templateCode, profileCode, routeCode, "global-" + suffix));

        SandboxInstance persisted = instances.findById(scope, created.sandboxId()).orElseThrow();
        assertThat(persisted.templateDigest()).isEqualTo(digest('1'));
        assertThat(persisted.profileDigest()).isEqualTo(digest('2'));
        assertThat(persisted.providerRouteDigest()).isEqualTo(digest('3'));
        assertThatThrownBy(() -> gateway.inspect(new InspectSandboxCommand(
                new SandboxRuntimeScope(scope.tenantId(), 3L),
                SandboxActorRef.sysUser(99L),
                created.sandboxId()
        )))
                .isInstanceOf(SandboxOperationNotFoundException.class);
    }

    @Test
    @Transactional
    void appContextKeepsSameMetadataCodesAndRuntimeInstancesScopedBySourceApp() {
        String suffix = Long.toString(nextId());
        String templateCode = "app-template-" + suffix;
        String profileCode = "app-profile-" + suffix;
        String routeCode = "app-route-" + suffix;
        seedMetadata(new SandboxAppMetadataScope(1L), templateCode, profileCode, routeCode, digest('a'), digest('b'), digest('c'));
        seedMetadata(new SandboxAppMetadataScope(2L), templateCode, profileCode, routeCode, digest('d'), digest('e'), digest('f'));
        SandboxRuntimeScope scopeA = new SandboxRuntimeScope(10L, 1L);
        SandboxRuntimeScope scopeB = new SandboxRuntimeScope(10L, 2L);

        SandboxInstanceView instanceA = gateway.create(createCommand(scopeA, templateCode, profileCode, routeCode, "app-a-" + suffix));
        SandboxInstanceView instanceB = gateway.create(createCommand(scopeB, templateCode, profileCode, routeCode, "app-b-" + suffix));

        SandboxInstance persistedA = instances.findById(scopeA, instanceA.sandboxId()).orElseThrow();
        SandboxInstance persistedB = instances.findById(scopeB, instanceB.sandboxId()).orElseThrow();
        assertThat(persistedA.templateDigest()).isEqualTo(digest('a'));
        assertThat(persistedB.templateDigest()).isEqualTo(digest('d'));
        assertThat(gateway.inspect(new InspectSandboxCommand(scopeA, SandboxActorRef.sysUser(99L), instanceA.sandboxId())).sandboxId())
                .isEqualTo(instanceA.sandboxId());
        assertThat(gateway.inspect(new InspectSandboxCommand(scopeB, SandboxActorRef.sysUser(99L), instanceB.sandboxId())).sandboxId())
                .isEqualTo(instanceB.sandboxId());
        assertThatThrownBy(() -> gateway.inspect(new InspectSandboxCommand(scopeB, SandboxActorRef.sysUser(99L), instanceA.sandboxId())))
                .isInstanceOf(SandboxOperationNotFoundException.class);
    }

    private void seedMetadata(
            SandboxMetadataScope scope,
            String templateCode,
            String profileCode,
            String routeCode,
            String templateDigest,
            String profileDigest,
            String routeDigest
    ) {
        templates.insert(new SandboxTemplate(nextId(), scope, templateCode, 1, templateDigest,
                "{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"GENERIC\"}", true, NOW));
        profiles.insert(new SandboxProfile(nextId(), scope, profileCode, 1, profileDigest,
                Duration.ofHours(1), true, true, true, NOW));
        routes.insert(new SandboxProviderRoute(
                nextId(),
                scope,
                routeCode,
                1,
                scope,
                templateCode,
                1,
                templateDigest,
                "fake-sandbox",
                "v1",
                routeDigest,
                "{\"route\":\"test\"}",
                true,
                NOW
        ));
    }

    private static CreateSandboxCommand createCommand(
            SandboxRuntimeScope scope,
            String templateCode,
            String profileCode,
            String routeCode,
            String idempotencyKey
    ) {
        return new CreateSandboxCommand(
                scope,
                SandboxActorRef.sysUser(99L),
                "TEST",
                "sandbox-test-" + idempotencyKey,
                templateCode,
                1,
                profileCode,
                1,
                routeCode,
                1,
                idempotencyKey
        );
    }

    private static long nextId() {
        return IDS.incrementAndGet();
    }

    private static String digest(char value) {
        return "sha256:" + String.valueOf(value).repeat(64);
    }
}
