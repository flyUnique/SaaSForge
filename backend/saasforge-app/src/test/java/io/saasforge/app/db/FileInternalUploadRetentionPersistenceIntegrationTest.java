package io.saasforge.app.db;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.file.adapter.retention.InternalFileUploadRetentionContributor;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Import(FileInternalUploadRetentionPersistenceIntegrationTest.StorageConfiguration.class)
class FileInternalUploadRetentionPersistenceIntegrationTest {

    private static final Long TENANT_ONE = 918001L;
    private static final Long TENANT_TWO = 918002L;
    private static final Instant CUTOFF = Instant.parse("2026-08-24T00:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private InternalFileUploadRetentionContributor contributor;

    @Autowired
    private RecordingObjectStorage storage;

    @Autowired
    private io.saasforge.file.adapter.retention.FileObjectDeletionRetentionContributor objectDeletion;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void setUp() {
        storage.deletedObjectKeys.clear();
        storage.failDeletion = false;
        jdbcTemplate.update("delete from file_binding where tenant_id in (?, ?)", TENANT_ONE, TENANT_TWO);
        jdbcTemplate.update("delete from file_asset where tenant_id in (?, ?)", TENANT_ONE, TENANT_TWO);
    }

    @Test
    void pagesIncompleteUploadsWithinTheExactAppAndTenantAndRechecksBeforeDeleting() {
        Instant sameExpiry = CUTOFF.minusSeconds(1);
        seed(1L, TENANT_ONE, 1L, "PENDING_UPLOAD", sameExpiry);
        seed(2L, TENANT_ONE, 1L, "BLOCKED", sameExpiry);
        seed(3L, TENANT_ONE, 1L, "PENDING_UPLOAD", CUTOFF);
        seed(4L, TENANT_ONE, 1L, "PENDING_UPLOAD", CUTOFF.plusMillis(1));
        seed(5L, TENANT_TWO, 1L, "PENDING_UPLOAD", sameExpiry);
        seed(6L, TENANT_ONE, 1L, "AVAILABLE", sameExpiry);
        seed(7L, TENANT_ONE, 2L, "PENDING_UPLOAD", sameExpiry);

        var context = context();
        RetentionCandidateBatch first = contributor.findCandidates(context, null, 2);
        RetentionCandidateBatch second = contributor.findCandidates(context, first.nextCursor(), 2);
        assertThat(first.candidates()).containsExactly(
                new RetentionCandidate(1L, RetentionAction.DELETE, sameExpiry),
                new RetentionCandidate(2L, RetentionAction.DELETE, sameExpiry));
        assertThat(second.candidates()).containsExactly(new RetentionCandidate(3L, RetentionAction.DELETE, CUTOFF));
        assertThat(second.hasMore()).isFalse();

        jdbcTemplate.update("update file_asset set status = 'AVAILABLE' where id = 1 and tenant_id = ?", TENANT_ONE);
        assertThat(contributor.apply(context, RetentionAction.DELETE, List.of(1L, 5L, 7L)).deletedCount()).isZero();
        assertThat(storage.deletedObjectKeys).isEmpty();
        assertThat(contributor.apply(context, RetentionAction.DELETE, List.of(2L, 3L)).deletedCount()).isEqualTo(2);
        assertThat(storage.deletedObjectKeys).isEmpty();
        assertThat(objectDeletion.apply(context, RetentionAction.DELETE, List.of(2L, 3L)).deletedCount()).isEqualTo(2);
        assertThat(storage.deletedObjectKeys).containsExactly("internal/" + TENANT_ONE + "/2", "internal/" + TENANT_ONE + "/3");
        assertThat(jdbcTemplate.queryForList("select status from file_asset where id in (2, 3) order by id", String.class))
                .containsExactly("DELETED", "DELETED");
        assertThat(jdbcTemplate.queryForList("select unbound_execution_reference from file_binding where id in (2, 3) order by id", String.class))
                .containsExactly("retention:file-internal-upload", "retention:file-internal-upload");
        assertThat(contributor.findCandidates(context, null, 20).candidates()).isEmpty();
    }

    @Test
    void failedObjectDeletionRetainsCommittedTombstoneAndRemainsRetryable() {
        seed(11L, TENANT_ONE, 1L, "BLOCKED", CUTOFF);
        assertThat(contributor.apply(context(), RetentionAction.DELETE, List.of(11L)).deletedCount()).isEqualTo(1);
        assertThat(storage.deletedObjectKeys).isEmpty();
        storage.failDeletion = true;
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> objectDeletion.apply(context(), RetentionAction.DELETE, List.of(11L)))
                .isInstanceOf(IllegalStateException.class).hasMessage("storage temporarily unavailable");
        assertThat(jdbcTemplate.queryForObject("select status from file_asset where id=11", String.class)).isEqualTo("DELETED");
        assertThat(jdbcTemplate.queryForObject("select unbound_at is not null from file_binding where id=11", Boolean.class)).isTrue();
        assertThat(jdbcTemplate.queryForObject("select object_deleted_at is null from file_asset where id=11", Boolean.class)).isTrue();
        assertThat(contributor.findCandidates(context(), null, 20).candidates()).isEmpty();
        assertThat(objectDeletion.findCandidates(context(), null, 20).candidates()).hasSize(1);
        storage.failDeletion = false;
        assertThat(objectDeletion.apply(context(), RetentionAction.DELETE, List.of(11L)).deletedCount()).isEqualTo(1);
        assertThat(objectDeletion.findCandidates(context(), null, 20).candidates()).isEmpty();
    }

    private RetentionCleanupContext context() {
        return new RetentionCleanupContext(TENANT_ONE, 1L, 901L, CUTOFF, CUTOFF, false,
                io.saasforge.retention.core.RetentionResourceScope.APP);
    }

    private void seed(Long id, Long tenantId, Long appId, String status, Instant expiresAt) {
        jdbcTemplate.update("""
                insert into file_asset (id,tenant_id,file_code,original_filename,content_type,extension,size_bytes,
                    storage_provider,storage_bucket,object_key,upload_mode,upload_expires_at,upload_maximum_bytes,
                    idempotency_key,status,sensitivity_level,created_by_type,created_by_id,created_at,updated_at,version_no)
                values(?,?,?,'artifact.pdf','application/pdf','pdf',0,'TEST','test',?,'PRESIGNED',?,1024,?,?,'INTERNAL',
                    'SYSTEM',null,?,?,0)
                """, id, tenantId, "file-" + tenantId + "-" + id, "internal/" + tenantId + "/" + id,
                Timestamp.from(expiresAt), "idem-" + tenantId + "-" + id, status,
                Timestamp.from(expiresAt.minusSeconds(60)), Timestamp.from(expiresAt.minusSeconds(60)));
        jdbcTemplate.update("""
                insert into file_binding(id,tenant_id,file_id,source_app_id,biz_type,biz_id,biz_role,visibility,
                    bound_by_type,bound_by_id,bound_at,bound_execution_reference)
                values(?,?,?,?,'FILE_PARSE_REQUEST',?,'OCR_RAW','INTERNAL','SYSTEM',null,?,'retention:test')
                """, id, tenantId, id, appId, "request-" + id, Timestamp.from(expiresAt.minusSeconds(60)));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StorageConfiguration {

        @Bean
        @Primary
        RecordingObjectStorage recordingObjectStorage() {
            return new RecordingObjectStorage();
        }
    }

    static final class RecordingObjectStorage implements ObjectStoragePort {

        private final List<String> deletedObjectKeys = new ArrayList<>();
        private boolean failDeletion;

        @Override
        public io.saasforge.file.port.PresignedUploadResponse createPresignedUpload(
                io.saasforge.file.port.PresignedUploadRequest request
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void putObject(io.saasforge.file.port.PutObjectRequest request) {
        }

        @Override
        public io.saasforge.file.port.GetObjectResponse getObject(String objectKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public io.saasforge.file.port.ObjectMetadata getObjectMetadata(String objectKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public io.saasforge.file.port.PresignedAccessResponse createPresignedAccess(
                io.saasforge.file.port.PresignedAccessRequest request
        ) {
            return new io.saasforge.file.port.PresignedAccessResponse(
                    URI.create("https://storage.example.test/access"), "GET", Map.of(), request.expiresAt());
        }

        @Override
        public void deleteObject(String objectKey) {
            if (failDeletion) throw new IllegalStateException("storage temporarily unavailable");
            deletedObjectKeys.add(objectKey);
        }
    }
}
