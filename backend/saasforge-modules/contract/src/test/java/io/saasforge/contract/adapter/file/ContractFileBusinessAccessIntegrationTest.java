package io.saasforge.contract.adapter.file;

import io.saasforge.contract.port.ContractFileReferences;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.contract.application.ContractTemplatePreviewDigest;
import io.saasforge.contract.application.ContractTemplatePreviewJobPayload;
import io.saasforge.contract.domain.ContractInstance;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.file.application.CreateFileAccessUrlCommand;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileCodeGenerator;
import io.saasforge.file.application.FileNotFoundException;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.esign.adapter.file.FileModuleEsignFilePort;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContractFileBusinessAccessIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-08-11T08:00:00Z");
    private static final String PREVIEW_ID = "ctpa-" + "a".repeat(64);

    @Test
    void boundPreviewRemainsReadableWithoutFileOrContractPermission() {
        PreviewHarness harness = new PreviewHarness();
        ContractPdfDocument document = pdf("preview-pdf");
        var stored = harness.contractFiles.savePreviewFile(harness.systemContext(), 9001L, PREVIEW_ID, document);
        harness.markPreviewSucceeded(stored.fileCode(), document.checksumSha256());
        harness.contractReadAllowed = false;
        org.assertj.core.api.Assertions.assertThatCode(() -> harness.preview(harness.sysUser(Set.of())))
                .doesNotThrowAnyException();
        assertThat(harness.preview(harness.sysUser(Set.of())).fileCode()).isEqualTo(stored.fileCode());
        assertThat(harness.files.findActiveBindingsByBizRef(101L, 1L, ContractFileReferences.PREVIEW_BIZ_TYPE, PREVIEW_ID)).hasSize(1);
        assertThat(harness.authorizationRequests).isEmpty();
    }

    @Test
    void generatedAndSignedRolesCoexistWhileSystemCanArchiveAndReuseSignedFile() {
        PreviewHarness harness = new PreviewHarness();
        SecurityContext system = harness.generationContext();
        var generated = harness.contractFiles.saveGeneratedPdf(system, 5001L, 3, pdf("generated-pdf"));
        FileModuleEsignFilePort esignFiles = new FileModuleEsignFilePort(harness.fileService);

        String signed = esignFiles.saveSignedFileReplacingActiveRole(
                system,
                ContractFileReferences.INSTANCE_BIZ_TYPE,
                "5001",
                "signed.pdf",
                "application/pdf",
                "signed-pdf".getBytes(StandardCharsets.UTF_8),
                "contract-signed:5001:flow-1"
        );

        assertThat(harness.files.findActiveBindingsByBizRef(
                101L, 1L, ContractFileReferences.INSTANCE_BIZ_TYPE, "5001"))
                .extracting(FileBinding::bizRole)
                .containsExactlyInAnyOrder(
                        ContractFileReferences.GENERATED_ROLE,
                        ContractFileReferences.SIGNED_ROLE
                );
        assertThat(harness.contractFiles.findAvailableGeneratedPdf(
                system, 5001L, generated.fileCode())).isPresent();
        assertThat(esignFiles.saveSignedFileReplacingActiveRole(
                system,
                ContractFileReferences.INSTANCE_BIZ_TYPE,
                "5001",
                "signed.pdf",
                "application/pdf",
                "signed-pdf".getBytes(StandardCharsets.UTF_8),
                "contract-signed:5001:flow-1"
        )).isEqualTo(signed);
        assertThat(harness.files.assets).hasSize(2);

        SecurityContext sysUser = harness.sysUser(Set.of());
        assertThat(harness.access(
                sysUser,
                generated.fileCode(),
                FileAccessAction.PREVIEW,
                ContractFileReferences.INSTANCE_BIZ_TYPE,
                "5001"
        ).fileCode()).isEqualTo(generated.fileCode());
        assertThatThrownBy(() -> harness.access(
                harness.context(
                        PrincipalType.SYS_USER, 1001L, Set.of(), 2L, 101L),
                generated.fileCode(),
                FileAccessAction.PREVIEW,
                ContractFileReferences.INSTANCE_BIZ_TYPE,
                "5001"
        )).isInstanceOf(FileAccessDeniedException.class);
        assertThatThrownBy(() -> harness.access(
                harness.context(
                        PrincipalType.SYS_USER, 1001L, Set.of(), 1L, 102L),
                generated.fileCode(),
                FileAccessAction.PREVIEW,
                ContractFileReferences.INSTANCE_BIZ_TYPE,
                "5001"
        )).isInstanceOf(FileNotFoundException.class);
        assertThatThrownBy(() -> harness.access(
                sysUser,
                generated.fileCode(),
                FileAccessAction.PREVIEW,
                ContractFileReferences.INSTANCE_BIZ_TYPE,
                "5002"
        )).isInstanceOf(FileAccessDeniedException.class);

        String unsupportedRoleFile = harness.seedUnsupportedInstanceRole();
        assertThat(harness.access(sysUser, unsupportedRoleFile, FileAccessAction.PREVIEW,
                ContractFileReferences.INSTANCE_BIZ_TYPE, "5001").fileCode()).isEqualTo(unsupportedRoleFile);
        assertThat(harness.access(harness.sysUser(Set.of()), signed, FileAccessAction.DOWNLOAD,
                ContractFileReferences.INSTANCE_BIZ_TYPE, "5001").fileCode()).isEqualTo(signed);
    }

    private static ContractPdfDocument pdf(String value) {
        byte[] content = value.getBytes(StandardCharsets.UTF_8);
        return new ContractPdfDocument(
                "preview.pdf",
                content,
                sha256(content),
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)),
                List.of()
        );
    }

    private static String sha256(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String sha256(String value) {
        return sha256(value.getBytes(StandardCharsets.UTF_8));
    }

    private static final class PreviewHarness {

        private final MutableClock clock = new MutableClock(NOW);
        private final InMemoryFileRepository files = new InMemoryFileRepository();
        private final RecordingObjectStorage storage = new RecordingObjectStorage();
        private final List<AuthorizationRequest> authorizationRequests = new ArrayList<>();
        private final AsyncJob job = mock(AsyncJob.class);
        private final ContractTemplatePreviewJobPayload payload;
        private final FileApplicationService fileService;
        private final FileModuleContractFilePort contractFiles;
        private final AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        private boolean contractReadAllowed = true;
        private AsyncJobStatus status = AsyncJobStatus.RUNNING;
        private Instant finishedAt;
        private String fileCode;
        private String checksum;

        private PreviewHarness() {
            ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
            String inputHash = ContractTemplatePreviewDigest.calculate(
                    1L, 3101L, 3201L, 4101L, 7101L, 4201L, Map.of(), List.of());
            payload = new ContractTemplatePreviewJobPayload(
                    "3101", "3201", 2, "4101", "7101", "4201", Map.of(), List.of(), inputHash);
            when(job.jobId()).thenReturn(9001L);
            when(job.executionScope()).thenReturn(io.saasforge.security.ExecutionScope.APP);
            when(job.tenantId()).thenReturn(101L);
            when(job.sourceAppId()).thenReturn(1L);
            when(job.jobType()).thenReturn("contract_template_preview");
            when(job.bizType()).thenReturn(ContractFileReferences.PREVIEW_BIZ_TYPE);
            when(job.bizId()).thenReturn("ctpr-" + sha256("101\n1\n3201\n" + inputHash));
            when(job.idempotencyKey()).thenReturn(PREVIEW_ID);
            when(job.payload()).thenReturn(payload.toAsyncPayload(objectMapper));
            when(job.status()).thenAnswer(invocation -> status);
            when(job.finishedAt()).thenAnswer(invocation -> finishedAt);
            when(job.resultPayload()).thenAnswer(invocation -> Map.of(
                    "previewId", PREVIEW_ID,
                    "fileCode", fileCode,
                    "pdfChecksum", checksum,
                    "pageCount", 1,
                    "pages", List.of(Map.of(
                            "pageNo", 1, "width", "595", "height", "842", "rotation", 0)),
                    "keywordMatches", List.of(),
                    "resolvedFields", List.of(),
                    "inputHash", payload.inputHash()
            ));

            when(jobs.findById(101L, 1L, 9001L)).thenReturn(Optional.of(job));
            when(jobs.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, 101L, 1L, PREVIEW_ID)).thenReturn(Optional.of(job));
            ContractTemplate template = mock(ContractTemplate.class);
            when(template.id()).thenReturn(3101L);
            ContractTemplateRepository templates = mock(ContractTemplateRepository.class);
            when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template));
            ContractTemplateVersion version = mock(ContractTemplateVersion.class);
            when(version.id()).thenReturn(3201L);
            when(version.templateId()).thenReturn(3101L);
            when(version.rowVersionNo()).thenReturn(2L);
            ContractTemplateVersionRepository versions = mock(ContractTemplateVersionRepository.class);
            when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
            ContractInstanceRepository instances = mock(ContractInstanceRepository.class);
            ContractInstance instance = mock(ContractInstance.class);
            when(instance.tenantId()).thenReturn(101L);
            when(instance.sourceAppId()).thenReturn(1L);
            when(instances.findById(101L, 5001L)).thenReturn(Optional.of(instance));
            FileProperties properties = new FileProperties();
            properties.setObjectKeyPrefix("test/{tenantCode}");
            properties.setPresignedAccessTtl(Duration.ofMinutes(5));
            AtomicLong sequence = new AtomicLong(1000L);
            FileCodeGenerator codes = () -> "FILE-" + sequence.getAndIncrement();
            fileService = new FileApplicationService(
                    files,
                    storage,

                   sequence::getAndIncrement,
                    codes,
                    clock,
                    properties,
                    List.of()
            );
            contractFiles = new FileModuleContractFilePort(fileService, files, new org.springframework.transaction.support.TransactionOperations() {
                @Override public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                    org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
                    try { return action.doInTransaction(new org.springframework.transaction.support.SimpleTransactionStatus()); }
                    finally { org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false); }
                }
            });
        }

        private void markPreviewSucceeded(String valueFileCode, String valueChecksum) {
            fileCode = valueFileCode;
            checksum = valueChecksum;
            finishedAt = clock.instant();
            status = AsyncJobStatus.SUCCEEDED;
        }

        private io.saasforge.file.application.FileAccessUrlResult preview(SecurityContext context) {
            return access(
                    context,
                    fileCode,
                    FileAccessAction.PREVIEW,
                    ContractFileReferences.PREVIEW_BIZ_TYPE,
                    PREVIEW_ID
            );
        }

        private io.saasforge.file.application.FileAccessUrlResult access(
                SecurityContext context,
                String valueFileCode,
                FileAccessAction action,
                String bizType,
                String bizId
        ) {
            return fileService.createAccessUrl(new CreateFileAccessUrlCommand(
                    context,
                    valueFileCode,
                    action,
                    bizType,
                    bizId
            ));
        }

        private String seedUnsupportedInstanceRole() {
            FileAsset asset = FileAsset.availableDirect(
                    9901L,
                    101L,
                    "FILE-UNSUPPORTED-ROLE",
                    "unsupported.pdf",
                    "application/pdf",
                    "pdf",
                    4L,
                    null,
                    "memory",
                    "bucket",
                    "unsupported.pdf",
                    "unsupported-role",
                    io.saasforge.file.domain.FileSensitivityLevel.INTERNAL,
                    FileActorType.SYSTEM,
                    null,
                    clock.instant()
            );
            files.saveAsset(asset);
            files.saveBinding(new FileBinding(9902L, 101L, 1L, asset.fileId(), ContractFileReferences.INSTANCE_BIZ_TYPE, "5001", "UNSUPPORTED_ROLE", io.saasforge.file.domain.FileVisibility.INTERNAL, 0, FileActorType.SYSTEM, null, clock.instant(), null, "test:ContractFileBusinessAccessIntegrationTest:bind", null, null, null));
            return asset.fileCode();
        }

        private SecurityContext generationContext() {
            AsyncJob generation = mock(AsyncJob.class);
            when(generation.jobId()).thenReturn(9002L);
            when(generation.executionScope()).thenReturn(io.saasforge.security.ExecutionScope.APP);
            when(generation.sourceAppId()).thenReturn(1L);
            when(generation.tenantId()).thenReturn(101L);
            when(generation.jobType()).thenReturn("contract_generate");
            when(generation.bizType()).thenReturn(ContractFileReferences.INSTANCE_BIZ_TYPE);
            when(generation.bizId()).thenReturn("5001");
            when(generation.status()).thenReturn(AsyncJobStatus.RUNNING);
            when(jobs.findById(101L, 1L, 9002L)).thenReturn(Optional.of(generation));
            return SecurityContext.systemExecution(new TenantContext(101L, "tenant-101", "ADMIN", "Tenant", 0L),
                    new AppContext(1L, "app-1", "App", 0L), "generated", "async_job:9002",
                    Set.of());
        }

        private SecurityContext systemContext() {
            return context(PrincipalType.SYSTEM, null, Set.of(), 1L, 101L);
        }

        private SecurityContext sysUser(Set<String> permissions) {
            return context(PrincipalType.SYS_USER, 1001L, permissions, 1L, 101L);
        }

        private static SecurityContext context(
                PrincipalType principalType,
                Long principalId,
                Set<String> permissions,
                Long appId,
                Long tenantId
        ) {
            if (principalType == PrincipalType.SYSTEM) {
            return SecurityContext.systemExecution(
                    new TenantContext(tenantId, "tenant-" + tenantId, "ADMIN", "Tenant", 0L),
                    new AppContext(appId, "app-" + appId, "App", 0L),
                    "trace-contract-file", "async_job:9001", permissions);
        }
        return new SecurityContext(
                    new TenantContext(tenantId, "tenant-" + tenantId, "ADMIN", "Tenant", 0),
                    new AppContext(appId, "app-" + appId, "App", 0),
                    new io.saasforge.security.SecurityActor(principalType, principalId, principalType.name(), principalType == io.saasforge.security.PrincipalType.SYS_USER ? "INTERNAL" : null),
                    Set.of(),
                    permissions,
                    List.of(new SecurityDataScope("file:file-asset", DataScopeType.ALL, null)),
                    "trace-contract-file-integration"
            );
        }
    }

    private static final class MutableClock extends Clock {

        private Instant current;

        private MutableClock(Instant current) {
            this.current = current;
        }

        private void advance(Duration duration) {
            current = current.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }

    private static final class InMemoryFileRepository implements FileRepository {
        private final List<List<Object>> completedRoleLocks = new ArrayList<>();
        private Long lastLockedFileId;
        @Override public void lockActiveRole(Long tenant, Long app, String type, String id, String role) {
            if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
                throw new AssertionError("Role completion lock must precede asset changes in the actual transaction");
            io.saasforge.security.ExecutionScope.APP.validate(tenant, app);
            completedRoleLocks.add(List.of(tenant, app, type, id, role));
            lastLockedFileId = null;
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
            bindings.removeIf(existing -> existing.bindingId().equals(binding.bindingId()));
            bindings.add(binding);
        }

        @Override
        public Optional<FileAsset> findAssetByCode(Long tenantId, String fileCode) {
            return assets.stream()
                    .filter(asset -> asset.tenantId().equals(tenantId))
                    .filter(asset -> asset.fileCode().equals(fileCode))
                    .findFirst();
        }

        @Override
        public Optional<FileAsset> findAssetById(Long tenantId, Long fileId) {
            return assets.stream()
                    .filter(asset -> asset.tenantId().equals(tenantId))
                    .filter(asset -> asset.fileId().equals(fileId))
                    .findFirst();
        }

        @Override
        public Optional<FileAsset> findAssetByIdempotencyKey(
                Long tenantId,
                FileActorType createdByType,
                Long createdById,
                String idempotencyKey
        ) {
            return assets.stream()
                    .filter(asset -> asset.tenantId().equals(tenantId))
                    .filter(asset -> asset.createdByType() == createdByType)
                    .filter(asset -> asset.createdById().equals(createdById))
                    .filter(asset -> idempotencyKey.equals(asset.idempotencyKey()))
                    .findFirst();
        }

        @Override
        public List<FileBinding> findAllActiveBindingsByFileIdForInternalExecution(Long tenantId, Long fileId) {
            return bindings.stream().filter(binding -> binding.tenantId().equals(tenantId))
                    .filter(binding -> binding.fileId().equals(fileId) && binding.unboundAt() == null).toList();
        }

        @Override
        public List<FileBinding> findBindingsByFileId(Long tenantId, Long sourceAppId, Long fileId) {
            return bindings.stream()
                    .filter(binding -> binding.tenantId().equals(tenantId) && binding.sourceAppId().equals(sourceAppId))
                    .filter(binding -> binding.fileId().equals(fileId))
                    .filter(binding -> binding.unboundAt() == null)
                    .toList();
        }

        @Override
        public List<FileBinding> findActiveBindingsByBizRef(Long tenantId, Long sourceAppId, String bizType, String bizId) {
            return bindings.stream()
                    .filter(binding -> binding.tenantId().equals(tenantId) && binding.sourceAppId().equals(sourceAppId))
                    .filter(binding -> binding.matches(bizType, bizId))
                    .toList();
        }

        @Override
        public List<FileAsset> findAssetsByBizRef(Long tenantId, Long sourceAppId, String bizType, String bizId) {
            return findActiveBindingsByBizRef(tenantId, sourceAppId, bizType, bizId).stream()
                    .flatMap(binding -> assets.stream()
                            .filter(asset -> asset.fileId().equals(binding.fileId())))
                    .toList();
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
        public java.util.List<io.saasforge.file.domain.FileBinding> findActiveBindingsByBizTypeBefore(
            Long tenantId, Long sourceAppId,
            String bizType,
            java.time.Instant cutoff,
            Long afterBindingId,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: findActiveBindingsByBizTypeBefore");
        }

        @Override
        public java.util.List<io.saasforge.file.domain.FileBinding> findBindingsByIds(Long tenantId, Long sourceAppId, java.util.Set<Long> bindingIds) {
            throw new AssertionError("Unused repository capability: findBindingsByIds");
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
            if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new AssertionError("Binding lock requires the actual role-completion transaction");
            }
            var found = bindings.stream()
                    .filter(binding -> binding.tenantId().equals(tenantId))
                    .filter(binding -> binding.sourceAppId().equals(sourceAppId))
                    .filter(binding -> binding.bindingId().equals(bindingId))
                    .findFirst();
            found.ifPresent(binding -> assertThat(lastLockedFileId)
                    .as("File row must be locked before its binding row")
                    .isEqualTo(binding.fileId()));
            lastLockedFileId = null;
            return found;
        }

        @Override
        public java.util.Optional<io.saasforge.file.domain.FileAsset> findAssetByIdForUpdate(Long tenantId, Long fileId) {
            var found = findAssetById(tenantId, fileId);
            lastLockedFileId = found.map(FileAsset::fileId).orElse(null);
            return found;
        }

        @Override
        public java.util.Optional<io.saasforge.file.domain.FileBinding> findActiveBinding(Long tenantId, Long sourceAppId, Long fileId, String bizType, String bizId, String bizRole) {
            throw new AssertionError("Unused repository capability: findActiveBinding");
        }
}

    private static final class RecordingObjectStorage implements ObjectStoragePort {

        private final List<PresignedAccessRequest> accessRequests = new ArrayList<>();

        @Override
        public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void putObject(PutObjectRequest request) {
        }

        @Override
        public GetObjectResponse getObject(String objectKey) {
            return null;
        }

        @Override
        public ObjectMetadata getObjectMetadata(String objectKey) {
            return null;
        }

        @Override
        public PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request) {
            accessRequests.add(request);
            return new PresignedAccessResponse(
                    URI.create("https://storage.test/access/" + request.fileCode()),
                    "GET",
                    Map.of(),
                    request.expiresAt()
            );
        }

        @Override
        public void deleteObject(String objectKey) {
        }
    }
}
