package io.saasforge.contract.adapter.file;

import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractFileReferences;
import io.saasforge.contract.port.FormalContractOutputProof;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.ReserveFileUploadCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.port.DirectFileStorageAuthority;
import io.saasforge.file.port.FileRepository;
import io.saasforge.security.SecurityContext;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class FileModuleContractFilePort implements ContractFilePort {

    public static final String CONTRACT_INSTANCE_BIZ_TYPE = ContractFileReferences.INSTANCE_BIZ_TYPE;
    public static final String GENERATED_FILE_BIZ_ROLE = ContractFileReferences.GENERATED_ROLE;
    public static final String CONTRACT_TEMPLATE_PREVIEW_BIZ_TYPE = ContractFileReferences.PREVIEW_BIZ_TYPE;
    public static final String CONTRACT_TEMPLATE_PREVIEW_BIZ_ROLE = ContractFileReferences.PREVIEW_ROLE;
    private static final String PDF_CONTENT_TYPE = "application/pdf";

    private final FileApplicationService fileApplicationService;
    private final FileRepository fileRepository;
    private final org.springframework.transaction.support.TransactionOperations transactions;

    public FileModuleContractFilePort(
            FileApplicationService fileApplicationService,
            FileRepository fileRepository,
            org.springframework.transaction.support.TransactionOperations transactions
    ) {
        this.fileApplicationService = Objects.requireNonNull(fileApplicationService, "fileApplicationService");
        this.fileRepository = Objects.requireNonNull(fileRepository, "fileRepository");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
    }

    @Override
    public StoredContractFile savePreviewFile(
            SecurityContext context,
            Long asyncJobId,
            String previewId,
            ContractPdfDocument document
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        Long requiredJobId = positiveId(asyncJobId, "asyncJobId");
        String requiredPreviewId = previewId(previewId);
        ContractPdfDocument requiredDocument = Objects.requireNonNull(document, "document must not be null");
        String idempotencyKey = "contract-template-preview:" + requiredJobId + ":"
                + requiredDocument.checksumSha256();
        FileAsset asset = upload(
                        requiredContext,
                        requiredDocument,
                        CONTRACT_TEMPLATE_PREVIEW_BIZ_TYPE,
                        requiredPreviewId,
                        CONTRACT_TEMPLATE_PREVIEW_BIZ_ROLE,
                        idempotencyKey, false);
        return descriptor(requiredContext.tenantId(), requiredContext.appId(), asset, CONTRACT_TEMPLATE_PREVIEW_BIZ_TYPE,
                requiredPreviewId, CONTRACT_TEMPLATE_PREVIEW_BIZ_ROLE,
                requiredDocument.checksumSha256(), null).orElseThrow(
                        () -> new IllegalStateException("preview file binding was not persisted"));
    }

    @Override
    public Optional<StoredContractFile> findAvailablePreviewFile(
            Long tenantId, Long sourceAppId,
            String previewId,
            String fileCode,
            Instant notBefore
    ) {
        Long requiredTenantId = positiveId(tenantId, "tenantId");
        String requiredPreviewId = previewId(previewId);
        String requiredFileCode = requireText(fileCode, "fileCode");
        Instant requiredNotBefore = Objects.requireNonNull(notBefore, "notBefore must not be null");
        return fileRepository.findAssetByCode(requiredTenantId, requiredFileCode)
                .flatMap(asset -> descriptor(requiredTenantId, positiveId(sourceAppId, "sourceAppId"), asset, CONTRACT_TEMPLATE_PREVIEW_BIZ_TYPE,
                        requiredPreviewId, CONTRACT_TEMPLATE_PREVIEW_BIZ_ROLE, null, requiredNotBefore));
    }

    @Override
    public StoredContractFile saveGeneratedPdf(
            SecurityContext context,
            Long contractInstanceId,
            long instanceVersionNo,
            ContractPdfDocument document
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        Long requiredInstanceId = positiveId(contractInstanceId, "contractInstanceId");
        if (instanceVersionNo < 0) {
            throw new IllegalArgumentException("instanceVersionNo must not be negative");
        }
        ContractPdfDocument requiredDocument = Objects.requireNonNull(document, "document must not be null");
        String idempotencyKey = legacyOutputKey(requiredInstanceId, instanceVersionNo, requiredDocument);
        FileAsset asset = upload(
                        requiredContext,
                        requiredDocument,
                        CONTRACT_INSTANCE_BIZ_TYPE,
                        requiredInstanceId.toString(),
                        GENERATED_FILE_BIZ_ROLE,
                        idempotencyKey, true);
        return descriptor(requiredContext.tenantId(), requiredContext.appId(), asset, CONTRACT_INSTANCE_BIZ_TYPE,
                requiredInstanceId.toString(), GENERATED_FILE_BIZ_ROLE,
                requiredDocument.checksumSha256(), null).orElseThrow(
                        () -> new IllegalStateException("generated PDF binding was not persisted"));
    }

    @Override
    public StoredContractFile saveGeneratedPdf(SecurityContext context, FormalContractOutputProof proof, ContractPdfDocument document) {
        var generation = proof.generation();
        var owner = generation.owner();
        if (!fileApplicationService.usesScopedStorageDispatch()) {
            return saveGeneratedPdf(context, owner.instanceId(), owner.instanceVersion(), document);
        }
        byte[] bytes = document.content();
        requireGenerationContext(context, generation);
        if (proof.sizeBytes() != bytes.length || !proof.checksumSha256().equals(document.checksumSha256())) {
            throw new FileAccessDeniedException("Contract PDF does not match its owning generation");
        }
        String instance = owner.instanceId().toString();
        var asset = fileApplicationService.directUploadReplacingActiveRole(new DirectFileUploadCommand(context,
                document.filename(), PDF_CONTENT_TYPE, (long) bytes.length, document.checksumSha256(),
                GENERATED_FILE_BIZ_ROLE, CONTRACT_INSTANCE_BIZ_TYPE, instance, GENERATED_FILE_BIZ_ROLE,
                FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL, generation.idempotencyKey(),
                new ByteArrayInputStream(bytes), proof));
        return descriptor(context.tenantId(), context.appId(), asset, CONTRACT_INSTANCE_BIZ_TYPE, instance,
                GENERATED_FILE_BIZ_ROLE, document.checksumSha256(), null).orElseThrow(
                        () -> new IllegalStateException("generated PDF binding was not persisted"));
    }

    @Override
    public Optional<StoredContractFile> recoverGeneratedPdf(SecurityContext context, FormalContractOutputProof.Generation generation) {
        if (!fileApplicationService.usesScopedStorageDispatch()) return Optional.empty();
        requireGenerationContext(context, generation);
        String instance = generation.owner().instanceId().toString();
        var binding = new ExpectedFileBinding(CONTRACT_INSTANCE_BIZ_TYPE, instance, GENERATED_FILE_BIZ_ROLE);
        var intent = new DirectFileStorageAuthority.Intent(Execution.from(context), binding, generation.idempotencyKey(),
                null, generation, GENERATED_FILE_BIZ_ROLE);
        return fileApplicationService.recoverAdoptedOwnedDirectBeforeContent(intent).map(asset ->
                descriptor(context.tenantId(), context.appId(), asset, CONTRACT_INSTANCE_BIZ_TYPE, instance,
                        GENERATED_FILE_BIZ_ROLE, null, null).orElseThrow(
                                () -> new FileAccessDeniedException("Original generated PDF binding is unavailable")));
    }

    private static void requireGenerationContext(SecurityContext context, FormalContractOutputProof.Generation generation) {
        var owner = generation.owner();
        if (!owner.tenantId().equals(context.tenantId()) || !owner.app().appId().equals(context.appId())
                || !generation.executionReference().equals(context.executionReference())) {
            throw new FileAccessDeniedException("Contract PDF does not match its owning generation");
        }
    }

    private static String legacyOutputKey(Long instanceId, long instanceVersion, ContractPdfDocument document) {
        return FormalContractOutputProof.KEY_PREFIX + instanceId + ":" + instanceVersion + ":" + document.checksumSha256();
    }

    @Override
    public Optional<StoredContractFile> findAvailableGeneratedPdf(
            SecurityContext context,
            Long contractInstanceId,
            String fileCode
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        Long requiredInstanceId = positiveId(contractInstanceId, "contractInstanceId");
        String requiredFileCode = requireText(fileCode, "fileCode");
        List<FileAsset> active = fileApplicationService.listByBizRefAndRole(
                requiredContext,
                CONTRACT_INSTANCE_BIZ_TYPE,
                requiredInstanceId.toString(),
                GENERATED_FILE_BIZ_ROLE
        );
        if (active.size() != 1 || !requiredFileCode.equals(active.getFirst().fileCode())) {
            return Optional.empty();
        }
        return descriptor(requiredContext.tenantId(), requiredContext.appId(), active.getFirst(), CONTRACT_INSTANCE_BIZ_TYPE,
                requiredInstanceId.toString(), GENERATED_FILE_BIZ_ROLE, null, null);
    }

    private FileAsset upload(
            SecurityContext context,
            ContractPdfDocument document,
            String bizType,
            String bizId,
            String bizRole,
            String idempotencyKey,
            boolean replacingActiveRole
    ) {
        byte[] content = document.content();
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Contract file storage IO requires no transaction");
        var reference = new ExpectedFileBinding(bizType, bizId, bizRole);
        var command = new ReserveFileUploadCommand(context, document.filename(), PDF_CONTENT_TYPE, (long) content.length,
                document.checksumSha256(), bizRole, reference, FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL, idempotencyKey);
        var reserved = Objects.requireNonNull(transactions.execute(status -> fileApplicationService.reserveInternalDirectUpload(command)));
        fileApplicationService.writeReservedInternalUpload(context, reserved.fileCode(), reference, content);
        return Objects.requireNonNull(transactions.execute(status -> replacingActiveRole
                ? fileApplicationService.completeReservedInternalUploadReplacingActiveRole(context, reserved.fileCode(), reference)
                : fileApplicationService.completeReservedInternalUpload(context, reserved.fileCode(), reference)));
    }

    private Optional<StoredContractFile> descriptor(
            Long tenantId,
            Long sourceAppId,
            FileAsset asset,
            String bizType,
            String bizId,
            String bizRole,
            String expectedChecksum,
            Instant notBefore
    ) {
        if (!asset.tenantId().equals(tenantId)
                || !asset.isAvailable()
                || !PDF_CONTENT_TYPE.equals(asset.contentType())
                || asset.checksumSha256() == null
                || !asset.checksumSha256().matches("[0-9a-f]{64}")
                || expectedChecksum != null && !expectedChecksum.equals(asset.checksumSha256())) {
            return Optional.empty();
        }
        List<FileBinding> matchingBindings = fileRepository.findActiveBindingsByFileId(
                        tenantId, sourceAppId, asset.fileId()).stream()
                .filter(binding -> binding.matchesRole(bizType, bizId, bizRole))
                .filter(binding -> notBefore == null || binding.boundAt().isAfter(notBefore))
                .toList();
        if (matchingBindings.size() != 1) {
            return Optional.empty();
        }
        FileBinding binding = matchingBindings.getFirst();
        return Optional.of(new StoredContractFile(
                asset.fileCode(), asset.checksumSha256(), asset.contentType(), binding.boundAt()));
    }

    private static Long positiveId(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static String previewId(String value) {
        if (value == null || !value.matches("ctpa-[0-9a-f]{64}")) {
            throw new IllegalArgumentException("previewId must be a contract preview attempt key");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
