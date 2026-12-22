package io.saasforge.bi.adapter.file;

import io.saasforge.bi.application.chart.BiChartData;
import io.saasforge.bi.application.dashboard.BiDashboardQueryCommand;
import io.saasforge.bi.application.dashboard.BiDashboardQueryResult;
import io.saasforge.bi.application.dashboard.BiWidgetResult;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.application.export.BiCsvExportService;
import io.saasforge.bi.application.export.BiExportBindingRef;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileCodeGenerator;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileApplicationBiExportAdapterTest {

    private static final Instant NOW = Instant.parse("2026-08-13T12:00:00Z");

    @Test
    void createsInternalCsvThroughRealFileServiceUsingSystemUploadContext() {
        RecordingFileRepository repository = new RecordingFileRepository();
        RecordingObjectStorage storage = new RecordingObjectStorage();
        FileApplicationService files = new FileApplicationService(
                repository,
                storage,

               new SequentialIds(),
                new SingleFileCode(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                properties(),
                List.of());
        FileApplicationBiExportAdapter adapter = new FileApplicationBiExportAdapter(files);
        byte[] content = "Metric,Value\r\nAmount,12\r\n".getBytes(StandardCharsets.UTF_8);
        String bindingRef = new BiExportBindingRef(
                100L, PrincipalType.SYS_USER, 17L, NOW.plusSeconds(3600)).encode();
        var dashboards = mock(PublishedDashboardQueryService.class);
        var context = viewer();
        var command = new BiDashboardQueryCommand("TEST_DASHBOARD", 3, Map.of(), Set.of("sales"), false);
        var data = new BiChartData(List.of(), List.of(), List.of(), List.of(), Map.of("Amount", BigDecimal.valueOf(12)));
        when(dashboards.query(context, command)).thenReturn(new BiDashboardQueryResult(100L, 3,
                List.of(BiWidgetResult.success("sales", data, false, NOW)), NOW, NOW, "trace-bi"));
        String fileCode = new BiCsvExportService(dashboards, adapter, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofHours(1))
                .export(context, command).fileCode();

        assertThat(fileCode).isEqualTo("file_csv_1");
        assertThat(repository.assets).singleElement().satisfies(asset -> {
            assertThat(asset.fileCode()).isEqualTo("file_csv_1");
            assertThat(asset.sensitivityLevel()).isEqualTo(FileSensitivityLevel.INTERNAL);
            assertThat(asset.createdByType()).isEqualTo(FileActorType.SYSTEM);
            assertThat(asset.createdById()).isNull();
        });
        assertThat(repository.bindings).singleElement().satisfies(binding -> {
            assertThat(binding.bizType()).isEqualTo(BiCsvExportService.BIZ_TYPE);
            assertThat(binding.bizId()).isEqualTo(bindingRef);
            assertThat(binding.bizRole()).isEqualTo(BiCsvExportService.BIZ_ROLE);
            assertThat(binding.visibility()).isEqualTo(FileVisibility.INTERNAL);
        });
        assertThat(storage.requests).singleElement().satisfies(request -> {
            assertThat(request.contentType()).isEqualTo("text/csv");
            assertThat(request.sizeBytes()).isEqualTo((long) content.length);
            assertThat(request.checksumSha256()).isEqualTo(sha256(content));
        });
    }

    private static SecurityContext viewer() {
        return new SecurityContext(
                new TenantContext(9L, "tenant", "BUSINESS", "Tenant", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 17L, "Viewer", "INTERNAL"),
                Set.of("BI_VIEWER"),
                Set.of("bi:dashboard:view", "bi:dashboard:export"),
                List.of(),
                "trace-bi");
    }

    private static FileProperties properties() {
        FileProperties properties = new FileProperties();
        properties.setObjectKeyPrefix("{tenantCode}");
        return properties;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static final class SequentialIds implements Supplier<Long> {

        private long next = 1000L;

        @Override
        public Long get() {
            return next++;
        }
    }

    private static final class SingleFileCode implements FileCodeGenerator {

        @Override
        public String nextFileCode() {
            return "file_csv_1";
        }
    }

    private static final class RecordingObjectStorage implements ObjectStoragePort {

        private final List<PutObjectRequest> requests = new ArrayList<>();

        @Override
        public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) {
            return new PresignedUploadResponse(
                    URI.create("https://storage.invalid/upload"), "PUT", java.util.Map.of(), NOW);
        }

        @Override
        public void putObject(PutObjectRequest request) {
            requests.add(request);
            try {
                request.inputStream().readAllBytes();
            } catch (IOException exception) {
                throw new IllegalStateException(exception);
            }
        }

        @Override
        public GetObjectResponse getObject(String objectKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ObjectMetadata getObjectMetadata(String objectKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void deleteObject(String objectKey) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class RecordingFileRepository implements FileRepository {
        @Override public void lockActiveRole(Long tenant, Long app, String type, String id, String role) {
            throw new AssertionError("Reserved role completion is outside this fixture's exercised contract");
        }
        @Override public java.util.List<FileBinding> findOwnedMetadataBindingsByFileId(Long app, Long fileId, String type, String id, String role) {
            throw new AssertionError("Owned metadata identity discovery is outside this fixture's exercised contract");
        }

        @Override public java.util.List<FileBinding> findOwnedMetadataBindings(Long app, String code, String type, String id, String role) {
            throw new AssertionError("Owned metadata source discovery is outside this fixture's exercised contract");
        }

        private final List<FileAsset> assets = new ArrayList<>();
        private final List<FileBinding> bindings = new ArrayList<>();

        @Override
        public Optional<FileAsset> findAssetByCode(Long tenantId, String fileCode) {
            return assets.stream()
                    .filter(asset -> asset.tenantId().equals(tenantId)
                            && asset.fileCode().equals(fileCode))
                    .findFirst();
        }

        @Override
        public Optional<FileAsset> findAssetById(Long tenantId, Long fileId) {
            return assets.stream()
                    .filter(asset -> asset.tenantId().equals(tenantId)
                            && asset.fileId().equals(fileId))
                    .findFirst();
        }

        @Override
        public Optional<FileAsset> findAssetByIdempotencyKey(
                Long tenantId,
                FileActorType createdByType,
                Long createdById,
                String idempotencyKey
        ) {
            return Optional.empty();
        }

        @Override
        public void saveAssetForObjectDeletion(FileAsset asset, Long sourceAppId) {
            saveAsset(asset);
        }

        @Override
        public void saveAsset(FileAsset asset) {
            assets.removeIf(existing -> existing.fileId().equals(asset.fileId()));
            assets.add(asset);
        }

        @Override
        public void saveBinding(FileBinding binding) {
            bindings.add(binding);
        }

        @Override
        public List<FileBinding> findAllActiveBindingsByFileIdForInternalExecution(Long tenantId, Long fileId) {
            return bindings.stream().filter(binding -> binding.tenantId().equals(tenantId))
                    .filter(binding -> binding.fileId().equals(fileId) && binding.unboundAt() == null).toList();
        }

        @Override
        public List<FileBinding> findBindingsByFileId(Long tenantId, Long sourceAppId, Long fileId) {
            return bindings.stream()
                    .filter(binding -> binding.tenantId().equals(tenantId)
                            && binding.sourceAppId().equals(sourceAppId)
                            && binding.fileId().equals(fileId))
                    .toList();
        }

        @Override
        public List<FileBinding> findActiveBindingsByBizRef(
                Long tenantId, Long sourceAppId,
                String bizType,
                String bizId
        ) {
            return List.of();
        }

        @Override
        public List<FileAsset> findAssetsByBizRef(Long tenantId, Long sourceAppId, String bizType, String bizId) {
            return List.of();
        }

        @Override
        public List<FileBinding> findActiveBindingsByBizTypeBefore(
                Long tenantId, Long sourceAppId, String bizType, Instant cutoff, Long afterBindingId, int limit) {
            return List.of();
        }

        @Override
        public List<FileBinding> findBindingsByIds(Long tenantId, Long sourceAppId, Set<Long> bindingIds) {
            return List.of();
        }

        @Override
        public java.util.Optional<io.saasforge.file.domain.FileAsset> findUploadForDiscard(Long tenantId, String fileCode) {
            throw new AssertionError("Unused repository capability: findUploadForDiscard");
        }

        @Override
        public java.util.Optional<io.saasforge.file.domain.FileBinding> findUploadBindingForDiscard(Long tenantId, Long sourceAppId, Long fileId, String bizType, String bizId) {
            throw new AssertionError("Unused repository capability: findUploadBindingForDiscard");
        }

        @Override
        public java.util.List<io.saasforge.file.application.TemporaryFileBindingCandidate> findExpiredActiveBindings(
            Long tenantId, Long sourceAppId,
            String bizType,
            String bizRole,
            java.time.Instant cutoff,
            java.time.Instant cursorBoundAt,
            Long cursorBindingId,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: findExpiredActiveBindings");
        }

        @Override
        public java.util.Optional<io.saasforge.file.domain.FileBinding> findBindingByIdForUpdate(Long tenantId, Long sourceAppId, Long bindingId) {
            throw new AssertionError("Unused repository capability: findBindingByIdForUpdate");
        }

        @Override
        public java.util.Optional<io.saasforge.file.domain.FileAsset> findAssetByIdForUpdate(Long tenantId, Long fileId) {
            throw new AssertionError("Unused repository capability: findAssetByIdForUpdate");
        }

        @Override
        public java.util.Optional<io.saasforge.file.domain.FileBinding> findActiveBinding(Long tenantId, Long sourceAppId, Long fileId, String bizType, String bizId, String bizRole) {
            throw new AssertionError("Unused repository capability: findActiveBinding");
        }
}
}
