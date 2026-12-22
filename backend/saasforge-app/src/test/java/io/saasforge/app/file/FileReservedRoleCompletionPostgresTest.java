package io.saasforge.app.file;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.ReserveFileUploadCommand;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/** Actual ordinary SYSTEM reservation and completion transactions; storage is the controlled external boundary. */
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "saasforge.env=test", "saasforge.ai.enabled=false", "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
        "saasforge.auth.token-secret=file-completion-acceptance-secret-32-bytes",
        "saasforge.verification.code-secret=file-completion-verification-test-only-secret",
        "saasforge.verification.grant.secret=file-completion-verification-grant-test-secret",
        "saasforge.metadata-release.credential-encryption-active-key-version=test-key",
        "saasforge.metadata-release.credential-encryption-keys-by-version.test-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "saasforge.ocr.enabled=false", "saasforge.external-automation.enabled=false", "saasforge.scheduled-task.bootstrap-enabled=false",
        "saasforge.security.api-key.pepper=file-completion-acceptance-test-only-pepper"})
class FileReservedRoleCompletionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final String BIZ_TYPE = "FILE_ROLE_COMPLETION_FIXTURE";
    private static final byte[] BYTES = new byte[] {7, 8, 9};
    @Autowired FileApplicationService service;
    @Autowired FileRepository repository;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager manager;
    @MockitoBean ObjectStoragePort storage;

    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
        properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
    }

    @BeforeEach void identitiesAndStorage() {
        jdbc.update("""
                insert into sys_app(id,app_code,app_name,app_type,status,config_payload,created_at,updated_at,version_no)
                values(2,'file-completion-app','Completion App','BUSINESS','ACTIVE','{}'::jsonb,now(),now(),0) on conflict do nothing
                """);
        jdbc.update("""
                insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)
                values(2,'file-completion-tenant','Completion Tenant','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing
                """);
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            var request = (io.saasforge.file.port.PutObjectRequest) call.getArgument(0);
            assertThat(request.inputStream().readAllBytes()).isEqualTo(BYTES);
            return null;
        }).when(storage).putObject(any());
    }

    @Test void pendingSiblingAndLaterOutputSurviveCompletionRetriesWithRealImmutableActorFacts() {
        String bizId = "completion:" + UUID.randomUUID();
        var reference = new ExpectedFileBinding(BIZ_TYPE, bizId, "CONTENT");
        var first = reservation(1L, 1L, reference);
        var second = reservation(1L, 1L, reference);
        assertThat(complete(first).isAvailable()).isTrue();
        assertThat(repository.findAssetById(1L, second.asset().fileId()).orElseThrow().status()).isEqualTo(FileAssetStatus.PENDING_UPLOAD);
        assertThat(active(1L, 1L, reference)).extracting(FileBinding::fileId).containsExactlyInAnyOrder(first.asset().fileId(), second.asset().fileId());
        assertThat(complete(first).fileId()).isEqualTo(first.asset().fileId());
        assertThat(active(1L, 1L, reference)).extracting(FileBinding::fileId).containsExactlyInAnyOrder(first.asset().fileId(), second.asset().fileId());
        assertThat(complete(second).isAvailable()).isTrue();
        assertThat(active(1L, 1L, reference)).extracting(FileBinding::fileId).containsExactly(second.asset().fileId());
        assertThatThrownBy(() -> complete(first)).isInstanceOf(FileAccessDeniedException.class);
        assertThat(active(1L, 1L, reference)).extracting(FileBinding::fileId).containsExactly(second.asset().fileId());
        var prior = jdbc.queryForMap("select unbound_by_type,unbound_by_id,unbound_execution_reference from file_binding where file_id=?", first.asset().fileId());
        assertThat(prior.get("unbound_by_type")).isEqualTo("SYSTEM");
        assertThat(prior.get("unbound_by_id")).isNull();
        assertThat(prior.get("unbound_execution_reference")).isEqualTo(second.context().executionReference());
    }

    @Test void concurrentCompletionsSerializeOnlyTheirExactAppTenantBusinessRole() throws Exception {
        String bizId = "completion:" + UUID.randomUUID();
        var reference = new ExpectedFileBinding(BIZ_TYPE, bizId, "CONTENT");
        var first = reservation(1L, 1L, reference);
        var second = reservation(1L, 1L, reference);
        var otherRole = reservation(1L, 1L, new ExpectedFileBinding(BIZ_TYPE, bizId, "SIGNED"));
        var otherApp = reservation(2L, 1L, reference);
        var otherTenant = reservation(1L, 2L, reference);
        var firstCompleted = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var secondStarted = new CountDownLatch(1);
        var secondCompleted = new CountDownLatch(1);
        // Two workers are intentionally blocked. Independent probes still need a thread
        // on CI hosts where the common pool has only two workers.
        boolean completedBeforeCommit;
        try (var pool = Executors.newFixedThreadPool(3)) {
            var firstFuture = pool.submit(() -> transaction().execute(status -> {
                var result = service.completeReservedInternalUploadReplacingActiveRole(
                        first.context(), first.asset().fileCode(), first.reference());
                firstCompleted.countDown();
                await(releaseFirst);
                return result;
            }));
            assertThat(firstCompleted.await(10, TimeUnit.SECONDS)).isTrue();
            var secondFuture = pool.submit(() -> {
                secondStarted.countDown();
                try { return complete(second); }
                finally { secondCompleted.countDown(); }
            });
            try {
                assertThat(secondStarted.await(10, TimeUnit.SECONDS)).isTrue();
                completedBeforeCommit = secondCompleted.await(500, TimeUnit.MILLISECONDS);
                for (var independent : List.of(otherRole, otherApp, otherTenant)) {
                    assertThat(pool.submit(() -> complete(independent)).get(5, TimeUnit.SECONDS).isAvailable()).isTrue();
                }
            } finally { releaseFirst.countDown(); }
            assertThat(firstFuture.get(10, TimeUnit.SECONDS).isAvailable()).isTrue();
            assertThat(secondFuture.get(10, TimeUnit.SECONDS).isAvailable()).isTrue();
        }
        assertThat(active(1L, 1L, reference)).extracting(FileBinding::fileId).containsExactly(second.asset().fileId());
        assertThat(completedBeforeCommit).isFalse();
        for (var independent : List.of(otherRole, otherApp, otherTenant))
            assertThat(active(independent.context().appId(), independent.context().tenantId(), independent.reference()))
                    .extracting(FileBinding::fileId).containsExactly(independent.asset().fileId());
        assertThat(repository.findAssetById(1L, first.asset().fileId()).orElseThrow().isAvailable()).isTrue();
        assertThatThrownBy(() -> complete(first)).isInstanceOf(FileAccessDeniedException.class);
        assertThat(active(1L, 1L, reference)).extracting(FileBinding::fileId).containsExactly(second.asset().fileId());
    }

    private record Reservation(SecurityContext context, ExpectedFileBinding reference, FileAsset asset) { }
    private Reservation reservation(Long app, Long tenant, ExpectedFileBinding reference) {
        String execution = "file-role-completion:" + UUID.randomUUID();
        var context = SecurityContext.systemExecution(new TenantContext(tenant, tenant == 1L ? "admin" : "file-completion-tenant",
                tenant == 1L ? "ADMIN" : "ORGANIZATION", "Completion Tenant", 0L),
                new AppContext(app, app == 1L ? "platform" : "file-completion-app", "Completion App", 0L), "file-completion-test", execution);
        var asset = transaction().execute(status -> service.reserveInternalDirectUpload(new ReserveFileUploadCommand(context,
                "result.pdf", "application/pdf", (long) BYTES.length, Sha256Digests.bytes(BYTES), "TEST_COMPLETION",
                reference, FileVisibility.INTERNAL, FileSensitivityLevel.NORMAL, execution)));
        service.writeReservedInternalUpload(context, asset.fileCode(), reference, BYTES);
        assertThat(asset.createdByType()).isEqualTo(FileActorType.SYSTEM);
        assertThat(asset.createdById()).isNull();
        return new Reservation(context, reference, asset);
    }
    private FileAsset complete(Reservation value) {
        return transaction().execute(status -> service.completeReservedInternalUploadReplacingActiveRole(value.context(), value.asset().fileCode(), value.reference()));
    }
    private List<FileBinding> active(Long app, Long tenant, ExpectedFileBinding reference) {
        return repository.findActiveBindingsByBizRef(tenant, app, reference.bizType(), reference.bizId()).stream()
                .filter(binding -> binding.matchesRole(reference.bizType(), reference.bizId(), reference.bizRole())).toList();
    }
    private TransactionTemplate transaction() {
        var transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setTimeout(15);
        return transaction;
    }
    private static void await(CountDownLatch latch) {
        try { if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("Completion transaction release timed out"); }
        catch (InterruptedException interruption) { Thread.currentThread().interrupt(); throw new IllegalStateException(interruption); }
    }
}
