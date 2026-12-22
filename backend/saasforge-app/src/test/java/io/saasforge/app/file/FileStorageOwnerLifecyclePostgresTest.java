package io.saasforge.app.file;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.file.adapter.persistence.mybatis.FileAssetMapper;
import io.saasforge.file.adapter.persistence.mybatis.FileBindingMapper;
import io.saasforge.file.adapter.persistence.mybatis.MybatisPlusFileRepository;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.apache.ibatis.mapping.Environment;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

class FileStorageOwnerLifecyclePostgresTest {
    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void ordinaryOwnerRollbackRetainsOriginalWriteAndNeverReplaysIt(String image) {
        try (var f = new Fixture(image)) {
            f.tx.executeWithoutResult(status -> {
                f.files.directUpload(f.command("original"));
                status.setRollbackOnly();
            });
            assertThat(f.jdbc.queryForObject("select count(*) from file_asset", Long.class)).isZero();
            assertThat(f.jdbc.queryForObject("select count(*) from file_storage_write_obligation", Long.class))
                    .as("normal owner must reserve independently before PUT").isEqualTo(1);
            assertThat(f.insideTransaction).containsExactly(false);
            assertThat(f.jdbc.queryForObject("select ownership from file_storage_write_obligation", String.class)).isEqualTo("UNADOPTED");
            assertThat(f.jdbc.queryForObject("select wire_result from file_storage_write_obligation", String.class)).isEqualTo("RETURNED");
            assertThatThrownBy(() -> f.tx.executeWithoutResult(status -> f.files.directUpload(f.command("original"))))
                    .isInstanceOf(RuntimeException.class);
            assertThat(f.writes).hasSize(1);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void unknownNormalWriteKeepsOriginalIdentityAcrossRetry(String image) {
        try (var f = new Fixture(image)) {
            f.fail = true;
            assertThatThrownBy(() -> f.tx.executeWithoutResult(status -> f.files.directUpload(f.command("unknown"))))
                    .isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> f.tx.executeWithoutResult(status -> f.files.directUpload(f.command("unknown"))))
                    .isInstanceOf(RuntimeException.class);
            assertThat(f.writes).as("uncertain PUT must not allocate and send a second object").hasSize(1);
            assertThat(f.jdbc.queryForObject("select wire_result from file_storage_write_obligation", String.class)).isEqualTo("UNKNOWN");
            assertThat(f.jdbc.queryForObject("select drained_at from file_storage_write_obligation", java.sql.Timestamp.class)).isNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void replacementRollbackKeepsOriginalRoleAndRetainsTheNewObjectObligation(String image) {
        try (var f = new Fixture(image)) {
            var original = f.tx.execute(status -> f.files.directUpload(f.command("first")));
            f.tx.executeWithoutResult(status -> {
                f.files.directUploadReplacingActiveRole(f.command("replacement"));
                status.setRollbackOnly();
            });
            assertThat(f.repository.findActiveBindingsByBizRef(71L, 11L, "TEST", "business"))
                    .extracting(io.saasforge.file.domain.FileBinding::fileId).containsExactly(original.fileId());
            assertThat(f.jdbc.queryForObject("select count(*) from file_storage_write_obligation", Long.class)).isEqualTo(2);
            assertThat(f.jdbc.queryForObject("select count(*) from file_asset", Long.class)).isEqualTo(1);
            assertThat(f.insideTransaction).containsExactly(false, false);
            assertThat(f.jdbc.queryForObject("select ownership from file_storage_write_obligation where idempotency_key='replacement'", String.class))
                    .isEqualTo("UNADOPTED");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void ordinaryPresignSurvivesRollbackWithoutInventingDrainage(String image) {
        try (var f = new Fixture(image)) {
            var direct = f.command("signed");
            f.tx.executeWithoutResult(status -> {
                f.files.createPresignedUpload(new io.saasforge.file.application.CreatePresignedFileUploadCommand(
                        direct.context(), direct.filename(), direct.contentType(), direct.sizeBytes(), direct.checksumSha256(),
                        direct.filePurpose(), direct.bizType(), direct.bizId(), direct.bizRole(), direct.visibility(), direct.sensitivityLevel(), direct.idempotencyKey()));
                status.setRollbackOnly();
            });
            assertThat(f.jdbc.queryForObject("select count(*) from file_storage_write_obligation", Long.class)).isEqualTo(1);
            assertThat(f.jdbc.queryForObject("select wire_result from file_storage_write_obligation", String.class)).isEqualTo("RETURNED");
            assertThat(f.jdbc.queryForObject("select drained_at from file_storage_write_obligation", java.sql.Timestamp.class)).isNull();
            assertThat(f.jdbc.queryForObject("select count(*) from file_asset", Long.class)).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void internalArtifactRollbackRetainsDurableOriginalInsteadOfBareKeyDelete(String image) {
        try (var f = new Fixture(image)) {
            var command = f.command("artifact");
            f.tx.executeWithoutResult(status -> {
                f.artifacts.createDirect(new io.saasforge.file.application.CreateInternalArtifactCommand(71L,
                        new io.saasforge.file.application.ExpectedFileBinding("TEST", "business", "OUTPUT"),
                        "application/pdf", 3L, command.checksumSha256(), command.inputStream(), "artifact", command.context().appContext(), "job:owned:attempt:1"));
                status.setRollbackOnly();
            });
            assertThat(f.jdbc.queryForObject("select count(*) from file_storage_write_obligation", Long.class)).isEqualTo(1);
            assertThat(f.jdbc.queryForObject("select requested_execution_reference from file_storage_write_obligation", String.class)).isEqualTo("job:owned:attempt:1");
            assertThat(f.jdbc.queryForObject("select count(*) from file_asset", Long.class)).isZero();
            assertThat(f.rawDeletes).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void reservedUploadUsesOneDurablePutAndAdoptsOnlyOnCompletion(String image) {
        try (var f = new Fixture(image)) {
            var source = f.command("reserved");
            var actor = SecurityContext.systemExecution(source.context().tenantContext(), source.context().appContext(), "reserved-test", "job:reserved:1");
            var expected = new io.saasforge.file.application.ExpectedFileBinding("TEST", "business", "OUTPUT");
            var asset = f.tx.execute(status -> f.files.reserveInternalDirectUpload(new io.saasforge.file.application.ReserveFileUploadCommand(
                    actor, source.filename(), source.contentType(), source.sizeBytes(), source.checksumSha256(), source.filePurpose(),
                    expected, FileVisibility.OWNER_API, FileSensitivityLevel.RESTRICTED, source.idempotencyKey())));
            assertThat(f.jdbc.queryForObject("select count(*) from file_storage_write_obligation", Long.class)).isEqualTo(1);
            f.files.writeReservedInternalUpload(actor, asset.fileCode(), expected, "abc".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertThatThrownBy(() -> f.files.writeReservedInternalUpload(actor, asset.fileCode(), expected, "abc".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                    .isInstanceOf(RuntimeException.class);
            assertThat(f.jdbc.queryForObject("select ownership from file_storage_write_obligation", String.class)).isEqualTo("UNADOPTED");
            f.tx.executeWithoutResult(status -> f.files.completeReservedInternalUpload(actor, asset.fileCode(), expected));
            assertThat(f.repository.findAssetById(71L, asset.fileId()).orElseThrow().isAvailable()).isTrue();
            assertThat(f.jdbc.queryForObject("select ownership from file_storage_write_obligation", String.class)).isEqualTo("ADOPTED");
            assertThat(f.writes).hasSize(1);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void ordinaryCompletionAdoptsObservedObjectWithoutTreatingValidUrlAsDrained(String image) {
        try (var f = new Fixture(image)) {
            var direct = f.command("complete-signed");
            var result = f.tx.execute(status -> f.files.createPresignedUpload(new io.saasforge.file.application.CreatePresignedFileUploadCommand(
                    direct.context(), direct.filename(), direct.contentType(), direct.sizeBytes(), direct.checksumSha256(),
                    direct.filePurpose(), direct.bizType(), direct.bizId(), direct.bizRole(), direct.visibility(), direct.sensitivityLevel(), direct.idempotencyKey())));
            f.tx.executeWithoutResult(status -> f.files.completeUpload(new io.saasforge.file.application.CompleteFileUploadCommand(direct.context(), result.fileCode(), direct.checksumSha256())));
            assertThat(f.jdbc.queryForObject("select ownership from file_storage_write_obligation", String.class)).isEqualTo("ADOPTED");
            assertThat(f.jdbc.queryForObject("select observed_at from file_storage_write_obligation", java.sql.Timestamp.class)).isNotNull();
            assertThat(f.jdbc.queryForObject("select drained_at from file_storage_write_obligation", java.sql.Timestamp.class)).isNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void boundedUploadCancellationRetainsIntentAndNeverDeletesAStillValidUrl(String image) {
        try (var f = new Fixture(image)) {
            var upload = f.tx.execute(status -> f.artifacts.createUpload(new io.saasforge.file.application.CreateInternalFileUploadCommand(
                    71L, 11L, new io.saasforge.file.application.ExpectedFileBinding("TEST", "business", "OUTPUT"), 32,
                    java.time.Duration.ofMinutes(5), "bounded", "job:bounded:1")));
            f.tx.execute(status -> f.artifacts.issueUploadUrl(new io.saasforge.file.application.IssueInternalFileUploadUrlCommand(
                    71L, 11L, upload.fileCode(), "application/pdf", java.time.Duration.ofMinutes(1), null, "job:bounded:2")));
            f.tx.executeWithoutResult(status -> f.artifacts.cancelUpload(new io.saasforge.file.application.CancelInternalFileUploadCommand(
                    71L, 11L, upload.fileCode(), "job:bounded:1")));
            org.junit.jupiter.api.Assertions.assertAll(
                    () -> assertThat(f.jdbc.queryForObject("select count(*) from file_storage_write_obligation", Long.class)).isEqualTo(1),
                    () -> assertThat(f.rawDeletes).as("valid presigned PUT must not race a physical delete").isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void terminalIdempotentRecoveryChecksActualBytesWhenChecksumWasOmitted(String image) {
        try (var f = new Fixture(image)) {
            var command = f.command("implicit-checksum");
            var first = new DirectFileUploadCommand(command.context(), command.filename(), command.contentType(), 3L, null,
                    command.filePurpose(), command.bizType(), command.bizId(), command.bizRole(), command.visibility(), command.sensitivityLevel(),
                    command.idempotencyKey(), new ByteArrayInputStream("abc".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            f.tx.execute(status -> f.files.directUpload(first));
            var changed = new DirectFileUploadCommand(command.context(), command.filename(), command.contentType(), 3L, null,
                    command.filePurpose(), command.bizType(), command.bizId(), command.bizRole(), command.visibility(), command.sensitivityLevel(),
                    command.idempotencyKey(), new ByteArrayInputStream("def".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            assertThatThrownBy(() -> f.tx.execute(status -> f.files.directUpload(changed))).isInstanceOf(RuntimeException.class);
            assertThat(f.writes).hasSize(1);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void appSharedReadCarriesActualCallerSeparatelyFromPhysicalOwner(String image) {
        try (var f = new Fixture(image)) {
            var caller = f.command("shared");
            var ownerContext = new SecurityContext(new TenantContext(72L, "owner", "ORGANIZATION", "Owner", 0), caller.context().appContext(),
                    caller.context().actor(), Set.of(), Set.of(), List.of(), "owner").withSessionId(18L);
            var owned = new DirectFileUploadCommand(ownerContext, caller.filename(), caller.contentType(), caller.sizeBytes(), caller.checksumSha256(),
                    caller.filePurpose(), caller.bizType(), caller.bizId(), caller.bizRole(), caller.visibility(), caller.sensitivityLevel(), caller.idempotencyKey(), caller.inputStream());
            var asset = f.tx.execute(status -> f.files.directUpload(owned));
            var result = f.files.readAppSharedContentForAccessBounded(new io.saasforge.file.application.ReadAppSharedFileContentCommand(
                    caller.context(), 72L, asset.fileCode(), io.saasforge.file.application.FileAccessAction.DOWNLOAD,
                    new io.saasforge.file.application.ExpectedFileBinding("TEST", "business", "OUTPUT"), Set.of("text/plain")), 3);
            assertThat(result.bytes()).containsExactly("abc".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertThat(f.readScopes).containsExactly("71:72:11");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void temporaryExpiryDelegatesDurableTombstoneWithoutRacingTheSignedUpload(String image) {
        try (var f = new Fixture(image)) {
            var upload = f.tx.execute(status -> f.artifacts.createUpload(new io.saasforge.file.application.CreateInternalFileUploadCommand(
                    71L, 11L, new io.saasforge.file.application.ExpectedFileBinding("TEST", "business", "OUTPUT"), 32,
                    java.time.Duration.ofMinutes(5), "temporary", "job:temporary:1")));
            f.artifacts.issueUploadUrl(new io.saasforge.file.application.IssueInternalFileUploadUrlCommand(
                    71L, 11L, upload.fileCode(), "application/pdf", java.time.Duration.ofMinutes(1), null, "job:temporary:2"));
            var asset = f.repository.findAssetByCode(71L, upload.fileCode()).orElseThrow();
            var binding = f.repository.findBindingsByFileId(71L, 11L, asset.fileId()).getFirst();
            f.temporary.expireActiveBindings(71L, 11L, "TEST", "OUTPUT", java.time.Instant.now(), List.of(binding.bindingId()), "retention:500", java.time.Instant.now());
            org.junit.jupiter.api.Assertions.assertAll(
                    () -> assertThat(f.rawDeletes).isEmpty(),
                    () -> assertThat(f.jdbc.queryForObject("select object_deletion_source_app_id from file_asset where id=?", Long.class, asset.fileId())).isEqualTo(11L));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void existingRetentionDiscoversRolledBackOwnerObligationAndHonorsActualHold(String image) {
        try (var f = new Fixture(image)) {
            f.tx.executeWithoutResult(status -> { f.files.directUpload(f.command("orphan")); status.setRollbackOnly(); });
            long file = f.jdbc.queryForObject("select file_id from file_storage_write_obligation", Long.class);
            var cleaner = f.orphanCleaner();
            var context = f.cleanupContext(900L);
            assertThat(cleaner.findCandidates(context, null, 10).candidates()).extracting(io.saasforge.retention.core.RetentionCandidate::resourceId).containsExactly(file);
            var hold = f.hold(file);
            assertThat(cleaner.apply(context, io.saasforge.retention.core.RetentionAction.DELETE, List.of(file)).deletedCount()).isZero();
            assertThat(f.rawDeletes).isEmpty();
            f.tx.executeWithoutResult(status -> f.holdService().release(f.operator(), hold.id()));
            assertThat(cleaner.apply(f.cleanupContext(901L), io.saasforge.retention.core.RetentionAction.DELETE, List.of(file)).deletedCount()).isEqualTo(1);
            assertThat(f.jdbc.queryForObject("select cleaned_job_id from file_storage_write_obligation", Long.class)).isEqualTo(901L);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void discardUsesExistingRetentionReceiptAndNeverInventsDrainage(String image) {
        try (var f = new Fixture(image)) {
            var source = f.command("discard-signed");
            var upload = f.tx.execute(status -> f.files.createPresignedUpload(new io.saasforge.file.application.CreatePresignedFileUploadCommand(
                    source.context(), source.filename(), source.contentType(), source.sizeBytes(), source.checksumSha256(), source.filePurpose(),
                    source.bizType(), source.bizId(), source.bizRole(), source.visibility(), source.sensitivityLevel(), source.idempotencyKey())));
            f.tx.executeWithoutResult(status -> f.files.completeUpload(new io.saasforge.file.application.CompleteFileUploadCommand(source.context(), upload.fileCode(), source.checksumSha256())));
            var discard = new io.saasforge.file.application.DiscardFileUploadCommand(source.context(), upload.fileCode(), "TEST", "business");
            f.tx.executeWithoutResult(status -> f.files.discardOwnUpload(discard));
            assertThat(f.files.cleanupDiscardedUpload(discard)).isFalse();
            var asset = f.repository.findUploadForDiscard(71L, upload.fileCode()).orElseThrow();
            var cleaner = f.tombstoneCleaner();
            var context = f.cleanupContext(910L);
            assertThat(cleaner.findCandidates(context, null, 10).candidates()).extracting(io.saasforge.retention.core.RetentionCandidate::resourceId).containsExactly(asset.fileId());
            assertThatThrownBy(() -> cleaner.apply(context, io.saasforge.retention.core.RetentionAction.DELETE, List.of(asset.fileId())))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("may still affect");
            assertThat(f.deletes).isEmpty();
            assertThat(f.rawDeletes).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void discardedDirectObjectWaitsForHoldThenCommitsExactActualJobReceipt(String image) {
        try (var f = new Fixture(image)) {
            var source = f.command("discard-direct");
            var uploaded = f.tx.execute(status -> f.files.directUpload(source));
            var asset = f.repository.findAssetByCode(71L, uploaded.fileCode()).orElseThrow();
            var discard = new io.saasforge.file.application.DiscardFileUploadCommand(source.context(), asset.fileCode(), "TEST", "business");
            f.tx.executeWithoutResult(status -> f.files.discardOwnUpload(discard));
            var cleaner = f.tombstoneCleaner();
            var registry = new io.saasforge.retention.application.RetentionPolicyRegistry(List.of(cleaner, f.orphanCleaner()),
                    new io.saasforge.retention.application.DataRetentionProperties());
            assertThat(registry.selected(Set.of("file-internal-upload"))).contains(cleaner);
            var context = f.cleanupContext(920L);
            assertThat(cleaner.findCandidates(context, null, 10).candidates()).hasSize(1);
            var hold = f.hold(asset.fileId());
            assertThat(cleaner.apply(context, io.saasforge.retention.core.RetentionAction.DELETE, List.of(asset.fileId())).deletedCount()).isZero();
            assertThat(f.files.cleanupDiscardedUpload(discard)).isFalse();
            f.tx.executeWithoutResult(status -> f.holdService().release(f.operator(), hold.id()));
            assertThat(cleaner.apply(f.cleanupContext(921L), io.saasforge.retention.core.RetentionAction.DELETE, List.of(asset.fileId())).deletedCount()).isEqualTo(1);
            assertThat(f.files.cleanupDiscardedUpload(discard)).isTrue();
            assertThat(f.jdbc.queryForObject("select object_deletion_job_id from file_asset where id=?", Long.class, asset.fileId())).isEqualTo(921L);
            assertThat(f.deletes).containsExactly(asset.objectKey());
            assertThat(f.rawDeletes).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void boundedCompletionAfterExpiryRequiresCurrentRecoveryAndExactOriginalBinding(String image) throws Exception {
        try (var f = new Fixture(image)) {
            var expected = new io.saasforge.file.application.ExpectedFileBinding("TEST", "business", "OUTPUT");
            var upload = f.tx.execute(status -> f.artifacts.createUpload(new io.saasforge.file.application.CreateInternalFileUploadCommand(
                    71L, 11L, expected, 32, java.time.Duration.ofSeconds(2), "expired-original", "job:original:1")));
            f.artifacts.issueUploadUrl(new io.saasforge.file.application.IssueInternalFileUploadUrlCommand(
                    71L, 11L, upload.fileCode(), "text/plain", java.time.Duration.ofSeconds(2), null, "job:signer:2"));
            Thread.sleep(2100);
            var checksum = f.command("checksum").checksumSha256();
            var missing = new io.saasforge.file.application.FinalizeInternalArtifactCommand(71L, 11L, upload.fileCode(), "text/plain", 3, checksum);
            assertThatThrownBy(() -> f.artifacts.verifyUploadForExecution(missing, expected, "job:original:1")).isInstanceOf(RuntimeException.class);
            var current = new io.saasforge.file.application.FinalizeInternalArtifactCommand(71L, 11L, upload.fileCode(), "text/plain", 3, checksum, "job:recovery:3");
            assertThatThrownBy(() -> f.artifacts.verifyUpload(current)).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> f.artifacts.verifyUploadForExecution(current, expected, "job:wrong:1")).isInstanceOf(RuntimeException.class);
            var verified = f.artifacts.verifyUploadForExecution(current, expected, "job:original:1");
            f.tx.execute(status -> f.artifacts.finalizeVerifiedUpload(verified));
            assertThat(f.jdbc.queryForObject("select ownership from file_storage_write_obligation", String.class)).isEqualTo("ADOPTED");
            assertThat(f.jdbc.queryForObject("select adopted_execution_reference from file_storage_write_obligation", String.class)).isEqualTo("job:recovery:3");
            assertThat(f.jdbc.queryForObject("select drained_at from file_storage_write_obligation", java.sql.Timestamp.class)).isNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void freshResignAfterSixtySecondPermitKeepsOriginalMaximumAndDispatch(String image) throws Exception {
        try (var f = new Fixture(image)) {
            var upload = f.tx.execute(status -> f.artifacts.createUpload(new io.saasforge.file.application.CreateInternalFileUploadCommand(
                    71L, 11L, new io.saasforge.file.application.ExpectedFileBinding("TEST", "business", "OUTPUT"), 32,
                    java.time.Duration.ofMinutes(5), "fresh-sign", "job:original:1")));
            var command = new io.saasforge.file.application.IssueInternalFileUploadUrlCommand(
                    71L, 11L, upload.fileCode(), "text/plain", java.time.Duration.ofMinutes(2), null, "job:signer:2");
            f.artifacts.issueUploadUrl(command);
            var original = f.jdbc.queryForMap("select dispatch_token,dispatch_deadline,presign_expires_at from file_storage_write_obligation");
            Thread.sleep(61000);
            var renewed = f.artifacts.issueUploadUrl(new io.saasforge.file.application.IssueInternalFileUploadUrlCommand(
                    71L, 11L, upload.fileCode(), "text/plain", java.time.Duration.ofMinutes(10), null, "job:signer:3"));
            assertThat(f.jdbc.queryForMap("select dispatch_token,dispatch_deadline,presign_expires_at from file_storage_write_obligation")).isEqualTo(original);
            assertThat(renewed.expiresAt()).isEqualTo(((java.sql.Timestamp) original.get("presign_expires_at")).toInstant());
            assertThat(f.signers).containsExactly("job:signer:2", "job:signer:3");
            assertThatThrownBy(() -> f.artifacts.issueUploadUrl(new io.saasforge.file.application.IssueInternalFileUploadUrlCommand(
                    71L, 11L, upload.fileCode(), "text/plain", java.time.Duration.ofMinutes(1)))).isInstanceOf(RuntimeException.class);
            f.tx.executeWithoutResult(status -> f.artifacts.cancelUpload(new io.saasforge.file.application.CancelInternalFileUploadCommand(
                    71L, 11L, upload.fileCode(), "job:original:1")));
            assertThatThrownBy(() -> f.artifacts.issueUploadUrl(command)).isInstanceOf(RuntimeException.class);
            assertThat(f.signers).hasSize(2);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void oppositeAppCleanupLocksDeferWithoutDeadlockAndRetainHoldSerialization(String image) throws Exception {
        try (var f = new Fixture(image); var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var ready = new java.util.concurrent.CyclicBarrier(2);
            var attempted = new java.util.concurrent.CyclicBarrier(2);
            var guard = f.physicalGuard();
            var now = java.time.Instant.now();
            var a = new io.saasforge.retention.core.RetentionCleanupContext(71L, 11L, null, now, now, false, io.saasforge.retention.core.RetentionResourceScope.APP);
            var b = new io.saasforge.retention.core.RetentionCleanupContext(71L, 12L, null, now, now, false, io.saasforge.retention.core.RetentionResourceScope.APP);
            var left = pool.submit(() -> guard.executeIfNotHeld(a, "file-internal-upload", 991L, () -> {
                await(ready);
                boolean result = guard.tryExecuteIfNotHeld(b, "file-internal-upload", 991L, () -> true);
                await(attempted);
                return result;
            }));
            var right = pool.submit(() -> guard.executeIfNotHeld(b, "file-internal-upload", 992L, () -> {
                await(ready);
                boolean result = guard.tryExecuteIfNotHeld(a, "file-internal-upload", 992L, () -> true);
                await(attempted);
                return result;
            }));
            assertThat(left.get(5, java.util.concurrent.TimeUnit.SECONDS)).isFalse();
            assertThat(right.get(5, java.util.concurrent.TimeUnit.SECONDS)).isFalse();
            assertThat(guard.tryExecuteIfNotHeld(a, "file-internal-upload", 991L, () -> true)).isTrue();
            var hold = f.hold(991L);
            assertThat(guard.tryExecuteIfNotHeld(a, "file-internal-upload", 991L, () -> true)).isFalse();
            f.tx.executeWithoutResult(status -> f.holdService().release(f.operator(), hold.id()));
        }
    }

    private static void await(java.util.concurrent.CyclicBarrier barrier) {
        try { barrier.await(4, java.util.concurrent.TimeUnit.SECONDS); }
        catch (Exception failure) { throw new IllegalStateException(failure); }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void orphanDeleteRetryKeepsClaimJobAndRecordsCurrentActualJob(String image) {
        try (var f = new Fixture(image)) {
            f.tx.executeWithoutResult(status -> { f.files.directUpload(f.command("orphan-retry")); status.setRollbackOnly(); });
            long file = f.jdbc.queryForObject("select file_id from file_storage_write_obligation", Long.class);
            var cleaner = f.orphanCleaner();
            var first = f.cleanupContext(930L);
            f.failDelete = true;
            assertThatThrownBy(() -> cleaner.apply(first, io.saasforge.retention.core.RetentionAction.DELETE, List.of(file))).isInstanceOf(RuntimeException.class);
            f.failDelete = false;
            assertThat(cleaner.apply(f.cleanupContext(931L), io.saasforge.retention.core.RetentionAction.DELETE, List.of(file)).deletedCount()).isEqualTo(1);
            assertThat(f.jdbc.queryForObject("select cleanup_job_id from file_storage_write_obligation", Long.class)).isEqualTo(930L);
            assertThat(f.jdbc.queryForObject("select cleaned_job_id from file_storage_write_obligation", Long.class)).isEqualTo(931L);
            assertThat(f.cleanupJobs).containsExactly("930:930", "930:931");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void inactiveTenantAndUnregisteredAppCannotCreateAnObligationOrSendBytes(String image) {
        try (var f = new Fixture(image)) {
            var source = f.command("scope");
            var other = new SecurityContext(source.context().tenantContext(), new AppContext(12L, "app-12", "Other", 0),
                    source.context().actor(), Set.of(), Set.of(), List.of(), "other").withSessionId(18L);
            var command = new DirectFileUploadCommand(other, source.filename(), source.contentType(), 3L, source.checksumSha256(), source.filePurpose(),
                    source.bizType(), source.bizId(), source.bizRole(), source.visibility(), source.sensitivityLevel(), "other-app", new ByteArrayInputStream("abc".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            assertThatThrownBy(() -> f.tx.execute(status -> f.files.directUpload(command))).isInstanceOf(RuntimeException.class);
            f.jdbc.update("update sys_tenant set status='DISABLED' where id=71");
            assertThatThrownBy(() -> f.tx.execute(status -> f.files.directUpload(source))).isInstanceOf(RuntimeException.class);
            assertThat(f.writes).isEmpty();
            assertThat(f.jdbc.queryForObject("select count(*) from file_storage_write_obligation", Long.class)).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void cancelledUploadRetentionRequiresPositiveDrainAndRepeatsNativeGuard(String image) throws Exception {
        try (var f = new Fixture(image)) {
            var upload = f.tx.execute(status -> f.artifacts.createUpload(new io.saasforge.file.application.CreateInternalFileUploadCommand(
                    71L, 11L, new io.saasforge.file.application.ExpectedFileBinding("TEST", "business", "OUTPUT"), 32,
                    java.time.Duration.ofSeconds(2), "cancel-retain", "job:original:1")));
            f.artifacts.issueUploadUrl(new io.saasforge.file.application.IssueInternalFileUploadUrlCommand(
                    71L, 11L, upload.fileCode(), "text/plain", java.time.Duration.ofSeconds(2), null, "job:signer:2"));
            f.tx.executeWithoutResult(status -> f.artifacts.cancelUpload(new io.saasforge.file.application.CancelInternalFileUploadCommand(
                    71L, 11L, upload.fileCode(), "job:original:1")));
            Thread.sleep(2100);
            var row = f.owner.original(f.repository.findAssetByCode(71L, upload.fileCode()).orElseThrow());
            var context = f.cleanupContext(940L);
            var incomplete = new io.saasforge.file.adapter.retention.InternalFileUploadRetentionContributor(
                    new io.saasforge.file.adapter.persistence.mybatis.MybatisInternalFileUploadCleanupRepository(f.session.getMapper(FileAssetMapper.class)),
                    f.repository, List.of(f.nativeGuard), f.owner);
            assertThat(incomplete.findCandidates(context, null, 10).candidates()).hasSize(1);
            f.tx.executeWithoutResult(status -> incomplete.apply(context, io.saasforge.retention.core.RetentionAction.DELETE, List.of(row.identity().fileId())));
            var cleaner = f.tombstoneCleaner();
            assertThatThrownBy(() -> cleaner.apply(context, io.saasforge.retention.core.RetentionAction.DELETE, List.of(row.identity().fileId())))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("may still affect");
            assertThat(f.deletes).isEmpty();
            // Controlled adapter reports actual absence of active upload streams, independently of elapsed time.
            f.lifecycle.drained(new io.saasforge.file.domain.StorageWriteObligation.Dispatch(row.identity(), row.target(), row.dispatchToken()),
                    io.saasforge.file.domain.StorageWriteObligation.Execution.system(71L, 11L, "retention-job:940"), "controlled-provider:exact-streams-closed");
            f.referenced = true;
            assertThatThrownBy(() -> cleaner.apply(context, io.saasforge.retention.core.RetentionAction.DELETE, List.of(row.identity().fileId())))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("native reference retained");
            f.referenced = false;
            var hold = f.hold(row.identity().fileId());
            assertThat(cleaner.apply(context, io.saasforge.retention.core.RetentionAction.DELETE, List.of(row.identity().fileId())).deletedCount()).isZero();
            f.tx.executeWithoutResult(status -> f.holdService().release(f.operator(), hold.id()));
            assertThat(cleaner.apply(f.cleanupContext(941L), io.saasforge.retention.core.RetentionAction.DELETE, List.of(row.identity().fileId())).deletedCount()).isEqualTo(1);
            assertThat(f.jdbc.queryForObject("select object_deletion_job_id from file_asset where id=?", Long.class, row.identity().fileId())).isEqualTo(941L);
            assertThat(f.deletes).containsExactly(row.identity().objectKey());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void processingSignatureCarriesTheExactValidatedSourceBinding(String image) {
        try (var f = new Fixture(image)) {
            var source = f.command("exact-processing");
            var asset = f.tx.execute(status -> f.files.directUpload(source));
            var second = new io.saasforge.file.domain.FileBinding(5500L, 71L, 11L, asset.fileId(), "TEST", "other", "OUTPUT",
                    FileVisibility.INTERNAL, 0, io.saasforge.file.domain.FileActorType.SYS_USER, 17L, java.time.Instant.now(), null, null, null, null, null);
            f.tx.executeWithoutResult(status -> f.repository.saveBinding(second));
            f.files.createInternalProcessingUrl(new io.saasforge.file.application.CreateInternalFileProcessingUrlCommand(
                    71L, asset.fileCode(), "parse", Set.of("text/plain"), new io.saasforge.file.application.ExpectedFileBinding("TEST", "other", "OUTPUT")),
                    new io.saasforge.file.application.InternalFileExecutionContext(source.context().appContext(), "job:parse:1"), second.bindingId());
            assertThat(f.accessBindings).containsExactly(second.bindingId());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void ordinaryCosOwnerUsesCanonicalTargetWithoutChangingStoredSelector(String image) {
        try (var f = new Fixture(image, "tencent-cos", "COS")) {
            var source = f.command("cos-direct");
            var asset = f.tx.execute(status -> f.files.directUpload(source));
            assertThat(asset.storageProvider()).isEqualTo("tencent-cos");
            assertThat(f.owner.original(asset).target().provider()).isEqualTo("COS");
            var discard = new io.saasforge.file.application.DiscardFileUploadCommand(source.context(), asset.fileCode(), "TEST", "business");
            f.tx.executeWithoutResult(status -> f.files.discardOwnUpload(discard));
            assertThat(f.tombstoneCleaner().apply(f.cleanupContext(960L), io.saasforge.retention.core.RetentionAction.DELETE, List.of(asset.fileId())).deletedCount()).isEqualTo(1);
            assertThat(f.files.cleanupDiscardedUpload(discard)).isTrue();
            assertThat(f.writes).containsExactly(asset.objectKey());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void normalActiveTransferCannotRaceRetentionAndRollbackKeepsSameObligation(String image) throws Exception {
        try (var f = new Fixture(image); var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            f.wireStarted = new java.util.concurrent.CountDownLatch(1);
            f.wireRelease = new java.util.concurrent.CountDownLatch(1);
            var write = pool.submit(() -> f.tx.execute(status -> { var asset = f.files.directUpload(f.command("active-transfer")); status.setRollbackOnly(); return asset; }));
            try {
                assertThat(f.wireStarted.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                var fileId = f.jdbc.queryForObject("select file_id from file_storage_write_obligation", Long.class);
                var context = f.cleanupContext(970L);
                assertThatThrownBy(() -> f.orphanCleaner().apply(context, io.saasforge.retention.core.RetentionAction.DELETE, List.of(fileId)))
                        .isInstanceOf(IllegalStateException.class).hasMessageContaining("may still affect");
                assertThat(f.deletes).isEmpty();
            } finally { f.wireRelease.countDown(); }
            var asset = write.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(f.repository.findAssetById(71L, asset.fileId())).isEmpty();
            assertThat(f.orphanCleaner().apply(f.cleanupContext(971L), io.saasforge.retention.core.RetentionAction.DELETE, List.of(asset.fileId())).deletedCount()).isEqualTo(1);
            assertThat(f.writes).containsExactly(asset.objectKey());
            assertThat(f.deletes).containsExactly(asset.objectKey());
        }
    }

    static final class Fixture implements AutoCloseable {
        final PostgreSQLContainer database;
        final JdbcTemplate jdbc;
        final TransactionTemplate tx;
        final MybatisPlusFileRepository repository;
        final FileApplicationService files;
        final ObjectStoragePort storage;
        final DataSourceTransactionManager manager;
        final SqlSessionTemplate session;
        final io.saasforge.file.application.FileStorageOwner owner;
        final io.saasforge.file.application.StorageWriteLifecycle lifecycle;
        final io.saasforge.file.application.InternalArtifactApplicationService artifacts;
        volatile java.util.concurrent.CountDownLatch wireStarted;
        volatile java.util.concurrent.CountDownLatch wireRelease;
        boolean referenced;
        final io.saasforge.file.port.FileMutationGuard nativeGuard = (asset, binding, action) -> {
            if (referenced) throw new IllegalStateException("native reference retained");
        };
        boolean failDelete;
        final List<Long> accessBindings = new ArrayList<>();
        final List<String> cleanupJobs = new ArrayList<>();
        final List<String> deletes = new ArrayList<>();
        final List<String> signers = new ArrayList<>();
        final List<String> rawDeletes = new ArrayList<>();
        final List<String> readScopes = new ArrayList<>();
        final io.saasforge.file.application.TemporaryFileLifecycleApplicationService temporary;
        final List<String> writes = new ArrayList<>();
        final List<Boolean> insideTransaction = new ArrayList<>();
        final AtomicLong ids = new AtomicLong(4000);
        boolean fail;
        Fixture(String image) { this(image, "MINIO", "MINIO"); }
        Fixture(String image, String selector, String targetProvider) {
            database = new PostgreSQLContainer(image);
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            Flyway.configure().dataSource(source).load().migrate();
            jdbc = new JdbcTemplate(source);
            try {
                io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 11L, 71L);
                io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 11L, 72L);
                io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 12L, 71L);
                jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at) values (71011,71,11,'ACTIVE',now(),now(),now()),(72011,72,11,'ACTIVE',now(),now(),now()),(71012,71,12,'ACTIVE',now(),now(),now())");
            } catch (java.sql.SQLException failure) { throw new IllegalStateException(failure); }
            manager = new DataSourceTransactionManager(source);
            tx = new TransactionTemplate(manager);
            var config = new MybatisConfiguration();
            config.setMapUnderscoreToCamelCase(true);
            config.setEnvironment(new Environment("storage-owner", new SpringManagedTransactionFactory(), source));
            config.addMapper(FileAssetMapper.class);
            config.addMapper(FileBindingMapper.class);
            config.addMapper(io.saasforge.file.adapter.persistence.mybatis.FileObjectDeletionMapper.class);
            config.addMapper(io.saasforge.retention.adapter.persistence.mybatis.DataRetentionHoldMapper.class);
            config.addMapper(io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper.class);
            session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
            repository = new MybatisPlusFileRepository(session.getMapper(FileAssetMapper.class), session.getMapper(FileBindingMapper.class));
            storage = mock(ObjectStoragePort.class);
            doAnswer(call -> {
                PutObjectRequest request = call.getArgument(1);
                io.saasforge.file.application.FileStorageOperation proof = call.getArgument(0);
                assertThat(proof.identity().objectKey()).isEqualTo(request.objectKey());
                assertThat(proof.execution().sourceAppId()).isEqualTo(11L);
                assertThat(proof.target().endpoint()).isEqualTo("https://owned.storage.test");
                writes.add(request.objectKey());
                insideTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
                if (wireStarted != null) {
                    wireStarted.countDown();
                    if (!wireRelease.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("controlled wire release timeout");
                }
                if (fail) throw new IllegalStateException("controlled uncertain response");
                return null;
            }).when(storage).putObject(any(), any());
            doAnswer(call -> {
                rawDeletes.add(call.getArgument(0));
                return null;
            }).when(storage).deleteObject(any());
            doAnswer(call -> {
                io.saasforge.file.port.PresignedUploadRequest request = call.getArgument(0);
                return new io.saasforge.file.port.PresignedUploadResponse(java.net.URI.create("https://owned.storage.test/upload"), "PUT", java.util.Map.of(), request.expiresAt());
            }).when(storage).createPresignedUpload(any());
            doAnswer(call -> {
                io.saasforge.file.port.PresignedUploadRequest request = call.getArgument(1);
                insideTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
                io.saasforge.file.application.FileStorageOperation proof = call.getArgument(0);
                signers.add(proof.execution().executionReference());
                if (proof.identity().mode() == io.saasforge.file.domain.StorageWriteObligation.Mode.BOUNDED_PRESIGNED) {
                    assertThat(proof.signingPermit()).isNotNull();
                    assertThat(proof.signingPermit().execution()).isEqualTo(proof.execution());
                    assertThat(proof.signingPermit().dispatch()).isEqualTo(proof.dispatch());
                    assertThat(proof.signingPermit().deadline()).isAfter(java.time.Instant.now());
                    assertThat(proof.signingPermit().expiresAt()).isEqualTo(request.expiresAt());
                }
                return new io.saasforge.file.port.PresignedUploadResponse(java.net.URI.create("https://owned.storage.test/upload"), "PUT", java.util.Map.of(), request.expiresAt());
            }).when(storage).createPresignedUpload(any(), any());
            doAnswer(call -> new io.saasforge.file.port.ObjectMetadata(call.getArgument(0), "text/plain", 3L,
                    "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")).when(storage).getObjectMetadata(any());
            doAnswer(call -> new io.saasforge.file.port.ObjectMetadata(call.getArgument(1), "text/plain", 3L,
                    "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")).when(storage).getObjectMetadata(any(), any());
            doAnswer(call -> {
                readScopes.add("RAW");
                return new io.saasforge.file.port.GetObjectResponse(call.getArgument(0), "text/plain", 3L,
                        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", "abc".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }).when(storage).getObjectBounded(any(), org.mockito.ArgumentMatchers.anyInt());
            doAnswer(call -> {
                io.saasforge.file.application.FileStorageOperation proof = call.getArgument(0);
                readScopes.add(proof.execution().tenantId() + ":" + proof.identity().ownerTenantId() + ":" + proof.execution().sourceAppId());
                assertThat(proof.validatedBinding().fileId()).isEqualTo(proof.identity().fileId());
                return new io.saasforge.file.port.GetObjectResponse(call.getArgument(1), "text/plain", 3L,
                        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", "abc".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }).when(storage).getObjectBounded(any(), any(), org.mockito.ArgumentMatchers.anyInt());
            doAnswer(call -> {
                io.saasforge.file.application.FileStorageOperation proof = call.getArgument(0);
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                deletes.add(call.getArgument(1));
                if (proof.cleanup().orphanClaim() != null)
                    cleanupJobs.add(proof.cleanup().orphanClaim().claimJobId() + ":" + proof.cleanup().actualJobId());
                if (failDelete) throw new IllegalStateException("controlled delete response unavailable");
                assertThat(proof.cleanup().actualJobId()).isPositive();
                assertThat(proof.identity().objectKey()).isEqualTo(call.getArgument(1));
                return null;
            }).when(storage).deleteObject(any(), any());
            doAnswer(call -> new ByteArrayInputStream("abc".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                    .when(storage).openObjectBounded(any(), any(), org.mockito.ArgumentMatchers.anyInt());
            doAnswer(call -> {
                io.saasforge.file.application.FileStorageOperation proof = call.getArgument(0);
                io.saasforge.file.port.PresignedAccessRequest request = call.getArgument(1);
                accessBindings.add(proof.validatedBinding().bindingId());
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                return new io.saasforge.file.port.PresignedAccessResponse(java.net.URI.create("https://owned.storage.test/read"), "GET", java.util.Map.of(), request.expiresAt());
            }).when(storage).createPresignedAccess(any(), any());
            var properties = new FileProperties();
            properties.getStorage().setProvider(selector);
            properties.getStorage().setBucket("owned-test");
            lifecycle = new io.saasforge.file.application.StorageWriteLifecycle(
                    new io.saasforge.file.adapter.persistence.jdbc.JdbcStorageWriteRepository(jdbc), manager,
                    new io.saasforge.file.application.FileStorageCleanupGuard(repository, List.of(nativeGuard), holds(), Clock.systemUTC()));
            var target = new io.saasforge.file.domain.StorageWriteObligation.Target(10L, targetProvider, "owned-test",
                    "https://owned.storage.test", "sdk-region", "MINIO".equals(targetProvider) ? "bounded-region" : null);
            lifecycle.registerTarget(target, io.saasforge.file.domain.StorageWriteObligation.Execution.platform(70L, "owned-test-registration"));
            var admission = new io.saasforge.file.port.StorageTargetAdmission() {
                public io.saasforge.file.domain.StorageWriteObligation.Target currentTarget(io.saasforge.file.domain.StorageWriteObligation.Execution actor) {
                    if (!actor.sourceAppId().equals(11L)) throw new IllegalStateException("No registered storage binding for this App");
                    return target;
                }
                public void requireReservation(io.saasforge.file.domain.StorageWriteObligation.Execution actor,
                        io.saasforge.file.domain.StorageWriteObligation.Target selected) {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                    assertThat(selected).isEqualTo(target);
                    if (jdbc.queryForList("select id from sys_tenant where id=? and status='ACTIVE' for update", Long.class, actor.tenantId()).isEmpty()
                            || jdbc.queryForList("select id from sys_app where id=? and status='ACTIVE' for update", Long.class, actor.sourceAppId()).isEmpty()
                            || jdbc.queryForList("select id from sys_tenant_app where tenant_id=? and app_id=? and status='ACTIVE' for update", Long.class, actor.tenantId(), actor.sourceAppId()).isEmpty())
                        throw new IllegalStateException("Active registered App installation and tenant required");
                }
            };
            owner = new io.saasforge.file.application.FileStorageOwner(lifecycle, repository, storage, admission, ids::incrementAndGet, manager);
            temporary = new io.saasforge.file.application.TemporaryFileLifecycleApplicationService(repository, storage, manager, List.of(), owner);
            files = new FileApplicationService(repository, storage, ids::incrementAndGet,
                    () -> "FILE" + ids.incrementAndGet(), Clock.systemUTC(), properties, List.of(), owner);
            var policy = new io.saasforge.file.port.InternalArtifactBindingPolicy() {
                public String bizType() { return "TEST"; }
                public Set<String> creatableRoles() { return Set.of("OUTPUT"); }
                public Set<String> deletableRoles() { return Set.of("OUTPUT"); }
            };
            artifacts = new io.saasforge.file.application.InternalArtifactApplicationService(repository, storage, ids::incrementAndGet,
                    () -> "ART" + ids.incrementAndGet(), Clock.systemUTC(), properties,
                    new io.saasforge.file.application.InternalArtifactBindingPolicyRegistry(List.of(policy)),
                    app -> new AppContext(app, "app-" + app, "App", 0), List.of(), owner);
        }
        DirectFileUploadCommand command(String key) {
            var context = new SecurityContext(new TenantContext(71L, "owned", "BUSINESS", "Owned", 0),
                    new AppContext(11L, "owned-app", "Owned App", 0),
                    new SecurityActor(PrincipalType.SYS_USER, 17L, "Owner", "ADMIN"), Set.of(), Set.of(), List.of(), "owned-storage").withSessionId(18L);
            return new DirectFileUploadCommand(context, "sample.txt", "text/plain", 3L,
                    "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", "artifact", "TEST", "business", "OUTPUT",
                    FileVisibility.INTERNAL, FileSensitivityLevel.RESTRICTED, key, new ByteArrayInputStream("abc".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        io.saasforge.file.port.FileObjectDeletionRepository deletionIntents() {
            return new io.saasforge.file.adapter.persistence.mybatis.MybatisFileObjectDeletionRepository(session.getMapper(io.saasforge.file.adapter.persistence.mybatis.FileObjectDeletionMapper.class));
        }
        io.saasforge.retention.adapter.persistence.mybatis.MybatisPlusDataRetentionHoldRepository holds() {
            return new io.saasforge.retention.adapter.persistence.mybatis.MybatisPlusDataRetentionHoldRepository(session.getMapper(io.saasforge.retention.adapter.persistence.mybatis.DataRetentionHoldMapper.class));
        }
        io.saasforge.retention.application.TransactionalRetentionPhysicalCleanupGuard physicalGuard() {
            return new io.saasforge.retention.application.TransactionalRetentionPhysicalCleanupGuard(
                    new io.saasforge.retention.adapter.persistence.mybatis.PostgresRetentionExecutionLock(session.getMapper(io.saasforge.retention.adapter.persistence.mybatis.DataRetentionHoldMapper.class)),
                    holds(), Clock.systemUTC(), manager);
        }
        io.saasforge.retention.port.RetentionCleanupContributor tombstoneCleaner() {
            return new io.saasforge.file.adapter.retention.FileObjectDeletionRetentionContributor(deletionIntents(), repository, storage, manager, physicalGuard(), owner);
        }
        io.saasforge.retention.port.RetentionCleanupContributor orphanCleaner() {
            return new io.saasforge.file.adapter.retention.StorageWriteObligationRetentionContributor(owner, physicalGuard());
        }
        io.saasforge.retention.core.RetentionCleanupContext cleanupContext(Long jobId) {
            var mapper = session.getMapper(io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper.class);
            var jobs = new io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisPlusAsyncJobRepository(mapper,
                    tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build(),
                    new io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisAsyncJobDeletion(mapper, manager, List.of()));
            var command = new io.saasforge.asynctask.core.SubmitAsyncJobCommand(71L, 11L, "data_retention_cleanup", "DATA_RETENTION", "owned-storage",
                    java.util.Map.of(), 3, "cleanup-" + jobId, io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED, 0, java.time.Duration.ofMinutes(5));
            jobs.insert(io.saasforge.asynctask.core.AsyncJob.create(command, jobId,
                    new io.saasforge.asynctask.core.AsyncJobRequester(PrincipalType.SYS_USER, 17L), null, java.time.Instant.now()));
            assertThat(jobs.claimById(jobId, java.time.Instant.now())).isPresent();
            return new io.saasforge.retention.core.RetentionCleanupContext(71L, 11L, jobId, java.time.Instant.now(), java.time.Instant.now(), false,
                    io.saasforge.retention.core.RetentionResourceScope.APP);
        }
        SecurityContext operator() {
            var base = command("hold").context();
            return new SecurityContext(new TenantContext(io.saasforge.security.TenantIds.DEFAULT_PLATFORM_TENANT_ID, "platform", "PLATFORM", "Platform", 0), base.appContext(), base.actor(), Set.of(), Set.of("maintenance:data-retention:hold"), List.of(), "hold").withSessionId(18L);
        }
        io.saasforge.retention.application.RetentionHoldService holdService() {
            var target = new io.saasforge.file.adapter.retention.InternalFileUploadRetentionContributor(
                    new io.saasforge.file.adapter.persistence.mybatis.MybatisInternalFileUploadCleanupRepository(session.getMapper(FileAssetMapper.class)), repository, List.of());
            return new io.saasforge.retention.application.RetentionHoldService(holds(), ids::incrementAndGet, Clock.systemUTC(),
                    new io.saasforge.retention.application.RetentionPolicyRegistry(List.of(target), new io.saasforge.retention.application.DataRetentionProperties()),
                    new io.saasforge.retention.adapter.persistence.mybatis.PostgresRetentionExecutionLock(session.getMapper(io.saasforge.retention.adapter.persistence.mybatis.DataRetentionHoldMapper.class)));
        }
        io.saasforge.retention.application.RetentionHold hold(Long file) {
            return tx.execute(status -> holdService().create(operator(), new io.saasforge.retention.application.CreateRetentionHoldCommand(
                    11L, 71L, "file-internal-upload", file, "retain original object", null)));
        }
        public void close() { database.close(); }
    }
}
