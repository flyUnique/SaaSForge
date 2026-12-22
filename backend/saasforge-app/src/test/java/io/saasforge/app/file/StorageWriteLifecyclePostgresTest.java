package io.saasforge.app.file;

import io.saasforge.file.adapter.persistence.jdbc.JdbcStorageWriteRepository;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.StorageWriteObligation.Ownership;
import io.saasforge.file.domain.StorageWriteObligation.WireResult;
import io.saasforge.file.domain.StorageWriteObligation.Dispatch;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Identity;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.ObjectMetadata;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Own PG containers; fixture visibility table deliberately isolates the unactivated persistence contract. */
class StorageWriteLifecyclePostgresTest {
    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void persistsOriginalTargetAndEffectAcrossRollbackUnknownPresignAndExactCleanup(String image) {
        try (var fixture = new Fixture(image)) {
            var lifecycle = fixture.lifecycle;
            var first = fixture.identity(Mode.DIRECT, null);
            fixture.transaction.executeWithoutResult(status -> {
                lifecycle.reserve(first, fixture.actor);
                fixture.jdbc.update("insert into storage_test_owner values(?,true,false)", first.fileId());
                status.setRollbackOnly();
            });
            assertThat(fixture.jdbc.queryForObject("select count(*) from storage_test_owner", Long.class)).isZero();
            assertThat(lifecycle.find(first).identity()).isEqualTo(first);
            assertThat(lifecycle.find(first).target().endpoint()).isEqualTo("https://old.storage.test");
            assertThat(lifecycle.find(first).target().boundedReadRegion()).isEqualTo("read-region");
            assertThatThrownBy(() -> lifecycle.registerTarget(new Target(10L, "MINIO", "old-bucket", "https://new.storage.test", "old-region", "read-region"), fixture.platform))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> fixture.jdbc.update("update file_storage_target_revision set region='new' where id=10"))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> fixture.jdbc.update("update file_storage_write_obligation set object_key='different' where id=?", first.obligationId()))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            var otherApp = new Identity(first.obligationId(), first.ownerTenantId(), 12L, first.fileId(), first.bindingId(), first.targetRevisionId(),
                    first.objectKey(), first.fileCode(), first.bizType(), first.bizId(), first.bizRole(), first.contentType(), first.sizeBytes(), first.checksumSha256(), first.mode(), first.presignExpiresAt(), first.idempotencyKey());
            assertThatThrownBy(() -> lifecycle.find(otherApp)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> lifecycle.reserve(first, Execution.system(72L, 12L, "job:wrong"))).isInstanceOf(IllegalArgumentException.class);
            var dispatch = lifecycle.admit(first, fixture.actor, Duration.ofSeconds(1));
            lifecycle.requireWriteDispatch(dispatch, fixture.actor);
            lifecycle.unknown(dispatch);
            assertThatThrownBy(() -> lifecycle.admit(first, fixture.actor, Duration.ofSeconds(1))).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> lifecycle.claimCleanup(first, 900L)).isInstanceOf(IllegalStateException.class);
            // Expiring a wire lease cannot turn uncertain remote execution into proof of drainage.
            try { Thread.sleep(1100); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new AssertionError(interrupted); }
            assertThatThrownBy(() -> lifecycle.claimCleanup(first, 900L)).isInstanceOf(IllegalStateException.class);
            lifecycle.drained(dispatch, fixture.reconciler, "provider:exact-request-drained");
            var claim = lifecycle.claimCleanup(first, 900L);
            assertThat(claim.target().endpoint()).isEqualTo("https://old.storage.test");
            assertThat(claim.identity().objectKey()).isEqualTo(first.objectKey());
            assertThatThrownBy(() -> fixture.transaction.executeWithoutResult(status -> lifecycle.adopt(first, fixture.actor, () -> {})))
                    .isInstanceOf(IllegalStateException.class);
            lifecycle.returned(dispatch); // late original return is a fact; it does not undo cleanup ownership
            assertThat(lifecycle.find(first).wireResult()).isEqualTo(WireResult.UNKNOWN);
            assertThat(lifecycle.find(first).returnedAt()).isNotNull();
            lifecycle.completeCleanup(claim);
            lifecycle.completeCleanup(claim);
            assertThat(lifecycle.find(first).ownership()).isEqualTo(Ownership.CLEANED);
            assertThat(fixture.jdbc.queryForObject("select requested_by_id from file_storage_write_obligation where id=?", Long.class, first.obligationId())).isNull();
            assertThat(fixture.jdbc.queryForObject("select requested_execution_reference from file_storage_write_obligation where id=?", String.class, first.obligationId())).isEqualTo("job:original");

            var pendingUrl = fixture.identity(Mode.PRESIGNED, Instant.now().plusSeconds(300));
            lifecycle.reserve(pendingUrl, fixture.actor);
            var urlDispatch = lifecycle.admit(pendingUrl, fixture.actor, Duration.ofSeconds(30));
            lifecycle.returned(urlDispatch);
            assertThatThrownBy(() -> lifecycle.drained(urlDispatch, fixture.reconciler, "not-expired"))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> lifecycle.claimCleanup(pendingUrl, 901L)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> fixture.transaction.executeWithoutResult(status -> lifecycle.adopt(pendingUrl, fixture.actor, () -> {})))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> lifecycle.observed(urlDispatch, new ObjectMetadata("wrong-key", "application/pdf", 3L, "a".repeat(64)), fixture.reconciler))
                    .isInstanceOf(IllegalArgumentException.class);
            lifecycle.observed(urlDispatch, new ObjectMetadata(pendingUrl.objectKey(), "application/pdf", 3L, "a".repeat(64)), fixture.reconciler);
            fixture.transaction.executeWithoutResult(status -> lifecycle.adopt(pendingUrl, fixture.actor,
                    () -> fixture.jdbc.update("insert into storage_test_owner values(?,true,false)", pendingUrl.fileId())));
            assertThat(lifecycle.find(pendingUrl).ownership()).isEqualTo(Ownership.ADOPTED);
            assertThatThrownBy(() -> lifecycle.claimCleanup(pendingUrl, 901L)).isInstanceOf(IllegalStateException.class);

            var rolledBack = fixture.identity(Mode.DIRECT, null);
            lifecycle.reserve(rolledBack, fixture.actor);
            var success = lifecycle.admit(rolledBack, fixture.actor, Duration.ofSeconds(30));
            lifecycle.requireWriteDispatch(success, fixture.actor);
            fixture.transaction.executeWithoutResult(status -> {
                lifecycle.outsideTransaction(() -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    lifecycle.returned(success);
                    return null;
                });
                lifecycle.adopt(rolledBack, fixture.actor, () -> fixture.jdbc.update("insert into storage_test_owner values(?,true,false)", rolledBack.fileId()));
                status.setRollbackOnly();
            });
            assertThat(lifecycle.find(rolledBack).ownership()).isEqualTo(Ownership.UNADOPTED);
            assertThat(lifecycle.find(rolledBack).wireResult()).isEqualTo(WireResult.RETURNED);
            fixture.jdbc.update("insert into storage_test_owner values(?,false,true)", rolledBack.fileId());
            assertThatThrownBy(() -> lifecycle.claimCleanup(rolledBack, 902L)).isInstanceOf(IllegalStateException.class);
            fixture.jdbc.update("delete from storage_test_owner where id=?", rolledBack.fileId());
            var retry = lifecycle.claimCleanup(rolledBack, 902L);
            var retryExecution = lifecycle.claimCleanup(rolledBack, 903L);
            assertThat(retryExecution.token()).isEqualTo(retry.token());
            assertThat(retryExecution.claimJobId()).isEqualTo(902L);
            assertThat(retryExecution.executionJobId()).isEqualTo(903L);
            fixture.jdbc.update("insert into storage_test_owner values(?,false,true)", rolledBack.fileId());
            assertThatThrownBy(() -> lifecycle.requireCleanupDispatch(retry)).isInstanceOf(IllegalStateException.class);
            fixture.jdbc.update("delete from storage_test_owner where id=?", rolledBack.fileId());
            lifecycle.requireCleanupDispatch(retry);
            lifecycle.completeCleanup(retryExecution);
            assertThat(fixture.jdbc.queryForObject("select cleaned_job_id from file_storage_write_obligation where id=?", Long.class, rolledBack.obligationId())).isEqualTo(903L);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void serializesAdoptionAndCleanupWhileKeepingIndependentScopesUnblocked(String image) throws Exception {
        // The first two transactions are deliberately blocked. Give the independent probe its own worker.
        try (var fixture = new Fixture(image); var pool = Executors.newFixedThreadPool(3)) {
            var first = fixture.ready();
            var other = fixture.ready();
            var published = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var attempted = new CountDownLatch(1);
            var cleanupFinished = new CountDownLatch(1);
            var adoption = pool.submit(() -> fixture.transaction.executeWithoutResult(status ->
                    fixture.lifecycle.adopt(first, fixture.actor, () -> {
                        fixture.jdbc.update("insert into storage_test_owner values(?,true,false)", first.fileId());
                        published.countDown();
                        await(release);
                    })));
            assertThat(published.await(10, TimeUnit.SECONDS)).isTrue();
            var cleanup = pool.submit(() -> {
                attempted.countDown();
                try { assertThatThrownBy(() -> fixture.lifecycle.claimCleanup(first, 904L)).isInstanceOf(IllegalStateException.class); }
                finally { cleanupFinished.countDown(); }
            });
            try {
                assertThat(attempted.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(cleanupFinished.await(250, TimeUnit.MILLISECONDS)).isFalse();
                assertThat(pool.submit(() -> fixture.lifecycle.claimCleanup(other, 905L)).get(5, TimeUnit.SECONDS).identity()).isEqualTo(other);
            } finally { release.countDown(); }
            adoption.get(10, TimeUnit.SECONDS);
            cleanup.get(10, TimeUnit.SECONDS);
            fixture.transaction.executeWithoutResult(status -> fixture.lifecycle.adopt(first, fixture.actor,
                    () -> { throw new AssertionError("idempotent adoption must not publish twice"); }));
            assertThat(fixture.lifecycle.find(first).ownership()).isEqualTo(Ownership.ADOPTED);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void preventsNewRevisionFromReusingAnObjectStillOwnedByOriginalCleanup(String image) {
        try (var fixture = new Fixture(image)) {
            var first = fixture.ready();
            fixture.lifecycle.claimCleanup(first, 950L);
            fixture.lifecycle.registerTarget(new Target(20L, "MINIO", "old-bucket", "https://old.storage.test", "new-signing-region", "new-read-region"), fixture.platform);
            var second = new Identity(999L, 71L, 11L, 1999L, 2999L, 20L, first.objectKey(), "NEWFILE",
                    "TEST", "resource", "OUTPUT", "application/pdf", 3L, "a".repeat(64), Mode.DIRECT, null, null);
            assertThatThrownBy(() -> fixture.lifecycle.reserve(second, fixture.actor))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void preservesIdempotencyScopeAuditAndBudgetedUploadProofs(String image) throws Exception {
        try (var fixture = new Fixture(image)) {
            var human = new Execution(71L, 11L, io.saasforge.file.domain.FileActorType.SYS_USER, 17L, 18L, null);
            var identity = new Identity(501L, 71L, 11L, 1501L, 2501L, 10L, "idempotent/501", "FILE501",
                    "TEST", "resource", "OUTPUT", "application/pdf", 3L, "a".repeat(64), Mode.DIRECT, null, "original-request");
            fixture.transaction.executeWithoutResult(status -> {
                fixture.lifecycle.reserve(identity, human);
                status.setRollbackOnly();
            });
            assertThat(fixture.lifecycle.findByIdempotency(human, "original-request").orElseThrow().identity()).isEqualTo(identity);
            assertThat(fixture.lifecycle.findByIdempotency(Execution.system(71L, 11L, "other-actor"), "original-request")).isEmpty();
            assertThat(fixture.lifecycle.findByIdempotency(new Execution(72L, 11L, human.actorType(), 17L, 18L, null), "original-request")).isEmpty();
            assertThat(fixture.lifecycle.findByIdempotency(new Execution(71L, 12L, human.actorType(), 17L, 18L, null), "original-request")).isEmpty();
            var collision = new Identity(502L, 71L, 11L, 1502L, 2502L, 10L, "idempotent/502", "FILE502",
                    "TEST", "resource", "OUTPUT", "application/pdf", 3L, "a".repeat(64), Mode.DIRECT, null, "original-request");
            assertThatThrownBy(() -> fixture.lifecycle.reserve(collision, human)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            var dispatch = fixture.lifecycle.admit(identity, human, Duration.ofSeconds(1));
            fixture.lifecycle.requireWriteDispatch(dispatch, human);
            assertThatThrownBy(() -> fixture.lifecycle.requireWriteDispatch(new Dispatch(identity, dispatch.target(), java.util.UUID.randomUUID()), human))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> fixture.lifecycle.requireWriteDispatch(dispatch, fixture.actor)).isInstanceOf(IllegalStateException.class);
            Thread.sleep(1100);
            assertThatThrownBy(() -> fixture.lifecycle.requireWriteDispatch(dispatch, human)).isInstanceOf(IllegalStateException.class);
            fixture.lifecycle.unknown(dispatch);
            fixture.lifecycle.drained(dispatch, fixture.reconciler, "exact-dispatch-confirmed-stopped");
            fixture.lifecycle.returned(dispatch);
            assertThat(fixture.lifecycle.find(identity).wireResult()).isEqualTo(WireResult.UNKNOWN);
            assertThat(fixture.jdbc.queryForObject("select drain_by_type from file_storage_write_obligation where id=501", String.class)).isEqualTo("SYSTEM");
            assertThat(fixture.jdbc.queryForObject("select drain_by_id from file_storage_write_obligation where id=501", Long.class)).isNull();
            assertThat(fixture.jdbc.queryForObject("select requested_by_id from file_storage_write_obligation where id=501", Long.class)).isEqualTo(17L);

            var scoped = new Identity(503L, 72L, 12L, 1503L, 2503L, 10L, "second/503", "FILE503", "TEST", "resource", "OUTPUT",
                    "application/pdf", 3L, "a".repeat(64), Mode.DIRECT, null, "original-request");
            var secondActor = Execution.system(72L, 12L, "second-App-job");
            fixture.lifecycle.reserve(scoped, secondActor);
            assertThat(fixture.lifecycle.findByIdempotency(secondActor, "original-request").orElseThrow().identity()).isEqualTo(scoped);
            assertThatThrownBy(() -> fixture.lifecycle.admit(scoped, fixture.actor, Duration.ofSeconds(1))).isInstanceOf(IllegalArgumentException.class);

            var bounded = new Identity(504L, 71L, 11L, 1504L, 2504L, 10L, "budget/504", "FILE504", "TEST", "resource", "OUTPUT",
                    "application/octet-stream", 10L, null, Mode.BOUNDED_PRESIGNED, Instant.now().plusMillis(800), null);
            fixture.lifecycle.reserve(bounded, fixture.actor);
            var url = fixture.lifecycle.admit(bounded, fixture.actor, Duration.ofSeconds(1));
            fixture.lifecycle.returned(url);
            assertThatThrownBy(() -> fixture.lifecycle.observed(url, new ObjectMetadata(bounded.objectKey(), "image/png", 11L, "b".repeat(64)), fixture.reconciler))
                    .isInstanceOf(IllegalArgumentException.class);
            fixture.lifecycle.observed(url, new ObjectMetadata(bounded.objectKey(), "image/png", 4L, "b".repeat(64)), fixture.reconciler);
            assertThatThrownBy(() -> fixture.lifecycle.observed(url, new ObjectMetadata(bounded.objectKey(), "image/png", 5L, "b".repeat(64)), fixture.reconciler))
                    .isInstanceOf(IllegalStateException.class);
            Thread.sleep(850);
            assertThatThrownBy(() -> fixture.lifecycle.claimCleanup(bounded, 960L)).isInstanceOf(IllegalStateException.class);
            fixture.lifecycle.drained(url, fixture.reconciler, "provider-upload-and-body-drained");
            assertThat(fixture.lifecycle.claimCleanup(bounded, 960L).identity()).isEqualTo(bounded);

            var optionalChecksum = new Identity(505L, 71L, 11L, 1505L, 2505L, 10L, "optional/505", "FILE505", "TEST", "resource", "OUTPUT",
                    "application/pdf", 3L, null, Mode.PRESIGNED, Instant.now().plusSeconds(30), null);
            fixture.lifecycle.reserve(optionalChecksum, fixture.actor);
            var optionalDispatch = fixture.lifecycle.admit(optionalChecksum, fixture.actor, Duration.ofSeconds(1));
            fixture.lifecycle.observed(optionalDispatch, new ObjectMetadata(optionalChecksum.objectKey(), "application/pdf", 3L, null), fixture.reconciler);
            assertThatThrownBy(() -> fixture.jdbc.update("update file_storage_write_obligation set observed_checksum_sha256=? where id=505", "c".repeat(64)))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(fixture.lifecycle.findPending(fixture.reconciler, Instant.now(), null, 10))
                    .extracting(row -> row.identity().obligationId()).containsExactly(501L, 504L, 505L);
            assertThat(fixture.lifecycle.findPending(secondActor, Instant.now(), null, 10))
                    .extracting(row -> row.identity().obligationId()).containsExactly(503L);
            assertThat(fixture.lifecycle.findPending(fixture.reconciler, Instant.now(), 501L, 1))
                    .extracting(row -> row.identity().obligationId()).containsExactly(504L);
            assertThatThrownBy(() -> fixture.lifecycle.findPending(human, Instant.now(), null, 10)).isInstanceOf(IllegalArgumentException.class);

            assertThatThrownBy(() -> fixture.jdbc.update("""
                    insert into file_storage_write_obligation select (jsonb_populate_record(null::file_storage_write_obligation,
                        to_jsonb(o) || '{"id":999,"file_id":1999,"binding_id":2999,"file_code":"BAD999","object_key":"bad/999",
                        "idempotency_key":null,"requested_by_type":"SYS_USER","requested_by_id":null,"requested_session_id":null}'::jsonb)).*
                    from file_storage_write_obligation o where id=501
                    """)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void onlyOneConcurrentHolderMayStartTheOriginalDirectPut(String image) throws Exception {
        try (var fixture = new Fixture(image)) {
            var identity = fixture.identity(Mode.DIRECT, null);
            fixture.lifecycle.reserve(identity, fixture.actor);
            var dispatch = fixture.lifecycle.admit(identity, fixture.actor, Duration.ofSeconds(30));
            var start = new CountDownLatch(1);
            var winners = new java.util.concurrent.atomic.AtomicInteger();
            var losers = new java.util.concurrent.atomic.AtomicInteger();
            Runnable contender = () -> {
                await(start);
                try { fixture.lifecycle.requireWriteDispatch(dispatch, fixture.actor); winners.incrementAndGet(); }
                catch (IllegalStateException rejected) { losers.incrementAndGet(); }
            };
            var first = CompletableFuture.runAsync(contender);
            var second = CompletableFuture.runAsync(contender);
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
            assertThat(winners).as("only one original PUT may reach the wire").hasValue(1);
            assertThat(fixture.lifecycle.find(identity).wireStartedAt()).isNotNull();
            assertThat(losers).hasValue(1);
            fixture.lifecycle.returned(dispatch);
            assertThatThrownBy(() -> fixture.lifecycle.requireWriteDispatch(dispatch, fixture.actor)).isInstanceOf(IllegalStateException.class);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void caughtPublicationFailureStillRollsBackTheParticipatingBusinessTransaction(String image) {
        try (var fixture = new Fixture(image)) {
            var identity = fixture.ready();
            assertThatThrownBy(() -> fixture.transaction.executeWithoutResult(status -> {
                try {
                    fixture.lifecycle.adopt(identity, fixture.actor, () -> {
                        fixture.jdbc.update("insert into storage_test_owner values(?,true,false)", identity.fileId());
                        throw new IllegalArgumentException("controlled publication failure");
                    });
                } catch (IllegalArgumentException expected) {
                    // Caller catches an ordinary application exception and tries to commit.
                }
            })).isInstanceOf(org.springframework.transaction.UnexpectedRollbackException.class);
            assertThat(fixture.jdbc.queryForObject("select count(*) from storage_test_owner where id=?", Long.class, identity.fileId())).isZero();
            assertThat(fixture.lifecycle.find(identity).ownership()).isEqualTo(Ownership.UNADOPTED);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void presignFinalHandoffCannotOutliveItsOriginalWindow(String image) throws Exception {
        try (var fixture = new Fixture(image)) {
            var expiry = fixture.jdbc.queryForObject("select clock_timestamp()+interval '600 milliseconds'", java.sql.Timestamp.class).toInstant();
            var identity = fixture.identity(Mode.PRESIGNED, expiry);
            fixture.lifecycle.reserve(identity, fixture.actor);
            var dispatch = fixture.lifecycle.admit(identity, fixture.actor, Duration.ofSeconds(30));
            Thread.sleep(650);
            org.junit.jupiter.api.Assertions.assertAll(
                    () -> assertThat(fixture.lifecycle.find(identity).dispatchDeadline()).isEqualTo(identity.presignExpiresAt()),
                    () -> assertThatThrownBy(() -> fixture.lifecycle.requireWriteDispatch(dispatch, fixture.actor)).isInstanceOf(IllegalStateException.class));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void directEffectsRequireDurableWireStartButPresignChecksRemainRepeatable(String image) {
        try (var fixture = new Fixture(image)) {
            var identity = fixture.identity(Mode.DIRECT, null);
            fixture.lifecycle.reserve(identity, fixture.actor);
            var dispatch = fixture.lifecycle.admit(identity, fixture.actor, Duration.ofSeconds(30));
            assertThatThrownBy(() -> fixture.lifecycle.returned(dispatch)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> fixture.lifecycle.drained(dispatch, fixture.reconciler, "not-started")).isInstanceOf(IllegalStateException.class);
            fixture.lifecycle.claimCleanup(identity, 963L);
            assertThatThrownBy(() -> fixture.lifecycle.requireWriteDispatch(dispatch, fixture.actor)).isInstanceOf(IllegalStateException.class);
            assertThat(fixture.lifecycle.find(identity).wireStartedAt()).isNull();
            assertThat(fixture.lifecycle.find(identity).wireResult()).isEqualTo(WireResult.NONE);
            var presign = fixture.identity(Mode.PRESIGNED, Instant.now().plusSeconds(60));
            fixture.lifecycle.reserve(presign, fixture.actor);
            var signature = fixture.lifecycle.admit(presign, fixture.actor, Duration.ofSeconds(30));
            fixture.lifecycle.requireWriteDispatch(signature, fixture.actor);
            fixture.lifecycle.returned(signature);
            fixture.lifecycle.requireWriteDispatch(signature, fixture.actor);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void finalDispatchParticipatesInTheCredentialAdmissionTransaction(String image) {
        try (var fixture = new Fixture(image)) {
            var identity = fixture.identity(Mode.DIRECT, null);
            fixture.lifecycle.reserve(identity, fixture.actor);
            var dispatch = fixture.lifecycle.admit(identity, fixture.actor, Duration.ofSeconds(30));
            fixture.transaction.executeWithoutResult(status -> {
                fixture.lifecycle.requireWriteDispatchInTransaction(dispatch, fixture.actor);
                status.setRollbackOnly();
            });
            assertThat(fixture.lifecycle.find(identity).wireStartedAt())
                    .as("a failed vault admission must not leave an independently committed owner wire start").isNull();
            assertThat(fixture.lifecycle.find(identity).wireResult()).isEqualTo(WireResult.NONE);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void participatingChecksRequireWritableTransactionsAndKeepExactSigningAndCleanupProofs(String image) {
        try (var fixture = new Fixture(image)) {
            var lifecycle = fixture.lifecycle;
            var direct = fixture.identity(Mode.DIRECT, null);
            lifecycle.reserve(direct, fixture.actor);
            var dispatch = lifecycle.admit(direct, fixture.actor, Duration.ofSeconds(30));
            var signed = fixture.identity(Mode.PRESIGNED, Instant.now().plusSeconds(300));
            lifecycle.reserve(signed, fixture.actor);
            var permit = lifecycle.authorizeSigning(signed, fixture.reconciler, signed.presignExpiresAt(), () -> {});
            var orphan = fixture.identity(Mode.DIRECT, null);
            lifecycle.reserve(orphan, fixture.actor);
            var claim = lifecycle.claimCleanup(orphan, 901L);
            var retry = lifecycle.claimCleanup(orphan, 902L);
            var adopted = fixture.ready();
            fixture.transaction.executeWithoutResult(status -> lifecycle.adopt(adopted, fixture.actor, () -> {}));
            var checks = java.util.List.<Runnable>of(
                    () -> lifecycle.requireWriteDispatchInTransaction(dispatch, fixture.actor),
                    () -> lifecycle.requireSigningDispatchInTransaction(permit, () -> {}),
                    () -> lifecycle.requireCleanupDispatchInTransaction(retry),
                    () -> lifecycle.requireAdoptedDeletionInTransaction(adopted));
            for (var check : checks) assertThatThrownBy(check::run).isInstanceOf(IllegalStateException.class);
            fixture.transaction.setReadOnly(true);
            for (var check : checks) assertThatThrownBy(() -> fixture.transaction.executeWithoutResult(status -> check.run()))
                    .isInstanceOf(IllegalStateException.class);
            fixture.transaction.setReadOnly(false);
            fixture.transaction.executeWithoutResult(status -> {
                fixture.jdbc.execute("set local statement_timeout='2s'");
                lifecycle.lockOwner(direct);
                lifecycle.requireWriteDispatchInTransaction(dispatch, fixture.actor);
                lifecycle.lockOwner(signed);
                var transactionId = fixture.jdbc.queryForObject("select txid_current()", Long.class);
                lifecycle.requireSigningDispatchInTransaction(permit, () ->
                        assertThat(fixture.jdbc.queryForObject("select txid_current()", Long.class)).isEqualTo(transactionId));
                lifecycle.requireSigningDispatchInTransaction(permit, () -> {});
                assertThat(lifecycle.find(signed).wireStartedAt()).isNull();
                assertThat(permit.execution()).isEqualTo(fixture.reconciler);
                assertThat(lifecycle.find(signed).requestedBy()).isEqualTo(fixture.actor);
                fixture.jdbc.queryForObject("select id from file_storage_write_obligation where id=? for update", Long.class, orphan.obligationId());
                lifecycle.requireCleanupDispatchInTransaction(retry);
                lifecycle.requireAdoptedDeletionInTransaction(adopted);
            });
            assertThat(retry.claimJobId()).isEqualTo(claim.claimJobId()).isEqualTo(901L);
            assertThat(retry.executionJobId()).isEqualTo(902L);
            fixture.jdbc.update("insert into storage_test_owner values(?,false,true)", orphan.fileId());
            assertThatThrownBy(() -> fixture.transaction.executeWithoutResult(status -> lifecycle.requireCleanupDispatchInTransaction(retry)))
                    .hasMessageContaining("Hold");
            fixture.jdbc.update("insert into storage_test_owner values(?,false,true)", adopted.fileId());
            assertThatThrownBy(() -> fixture.transaction.executeWithoutResult(status -> lifecycle.requireAdoptedDeletionInTransaction(adopted)))
                    .hasMessageContaining("Hold");
            assertThat(lifecycle.find(orphan).ownership()).isEqualTo(Ownership.CLEANUP_CLAIMED);
            assertThat(lifecycle.find(adopted).ownership()).isEqualTo(Ownership.ADOPTED);
        }
    }

    private static void await(CountDownLatch latch) {
        try { if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("barrier timed out"); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new AssertionError(interrupted); }
    }

    static final class Fixture implements AutoCloseable {
        final PostgreSQLContainer database;
        final JdbcTemplate jdbc;
        final TransactionTemplate transaction;
        final StorageWriteLifecycle lifecycle;
        final Execution actor = Execution.system(71L, 11L, "job:original");
        final Execution reconciler = Execution.system(71L, 11L, "retention-job:reconcile");
        final Execution platform = Execution.platform(70L, "storage-registration:node-test");
        final AtomicLong ids = new AtomicLong(100);
        Fixture(String image) {
            database = new PostgreSQLContainer(image);
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            Flyway.configure().dataSource(source).load().migrate();
            jdbc = new JdbcTemplate(source);
            jdbc.execute("create table storage_test_owner(id bigint primary key, available boolean not null, held boolean not null)");
            var manager = new DataSourceTransactionManager(source);
            transaction = new TransactionTemplate(manager);
            lifecycle = new StorageWriteLifecycle(new JdbcStorageWriteRepository(jdbc), manager, obligation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                if (jdbc.queryForObject("select count(*) from storage_test_owner where id=? and (available or held)", Long.class, obligation.identity().fileId()) != 0)
                    throw new IllegalStateException("committed owner or Hold protects object");
            });
            lifecycle.registerTarget(new Target(10L, "MINIO", "old-bucket", "https://old.storage.test", "old-region", "read-region"), platform);
        }
        Identity identity(Mode mode, Instant expiry) {
            long id = ids.incrementAndGet();
            return new Identity(id, 71L, 11L, id + 1000, id + 2000, 10L, "objects/" + id, "FILE" + id,
                    "TEST", "resource", "OUTPUT", "application/pdf", 3L, "a".repeat(64), mode, expiry, null);
        }
        Identity ready() {
            var identity = identity(Mode.DIRECT, null);
            lifecycle.reserve(identity, actor);
            var dispatch = lifecycle.admit(identity, actor, Duration.ofSeconds(30));
            lifecycle.requireWriteDispatch(dispatch, actor);
            lifecycle.returned(dispatch);
            return identity;
        }
        public void close() { database.close(); }
    }
}
