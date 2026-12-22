package io.saasforge.esign.adapter.file;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.esign.port.EsignArchiveStorageProof;
import io.saasforge.esign.port.EsignFilePort;
import io.saasforge.esign.port.EsignPrepareStorageProof;
import io.saasforge.esign.port.EsignSourceFile;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.file.application.ReadOwnedFileContentCommand;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.io.ByteArrayInputStream;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class FileModuleEsignFilePort implements EsignFilePort.OwnedArchive, EsignFilePort.OwnedPreparation {

    public static final String SOURCE_FILE_PURPOSE = "esign_source_file";
    public static final String SIGNED_FILE_BIZ_ROLE = "ESIGN_SIGNED_FILE";
    private static final String PDF_CONTENT_TYPE = "application/pdf";
    private static final String DOCX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private final FileApplicationService fileApplicationService;
    private final FileRepository files;

    public FileModuleEsignFilePort(FileApplicationService fileApplicationService) {
        this(fileApplicationService, null);
    }

    public FileModuleEsignFilePort(FileApplicationService fileApplicationService, FileRepository files) {
        this.files = files;
        this.fileApplicationService = Objects.requireNonNull(
                fileApplicationService,
                "fileApplicationService must not be null"
        );
    }

    @Override
    public EsignSourceFile openSourceFile(SecurityContext context, String fileCode, String bizType, String bizId) {
        Objects.requireNonNull(context, "context must not be null");
        requireSourceFileAccess(context, fileCode, bizType, bizId);
        InternalFileContent content = fileApplicationService.readInternalContent(
                new ReadInternalFileContentCommand(
                        context.tenantId(),
                        fileCode,
                        SOURCE_FILE_PURPOSE,
                        Set.of(PDF_CONTENT_TYPE, DOCX_CONTENT_TYPE)
                ),
                new InternalFileExecutionContext(
                        context.appContext(),
                        "esign-source:" + bizType + ":" + bizId
                )
        );
        return new EsignSourceFile(content.filename(), content.contentType(), content.bytes());
    }

    @Override
    public String describeBoundSourceContentType(SecurityContext context, BoundSource source) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(source, "source");
        var binding = new ExpectedFileBinding(source.bizType(), source.bizId(), source.bizRole());
        var command = new ReadOwnedFileContentCommand(context, context.tenantId(), source.fileCode(),
                FileAccessAction.DOWNLOAD, binding, Set.of(PDF_CONTENT_TYPE, DOCX_CONTENT_TYPE));
        return fileApplicationService.lockOwnedContentMetadata(command).contentType();
    }

    @Override
    public EsignSourceFile openOwnedPreparationSource(SecurityContext context, EsignPrepareStorageProof.FlowSource source) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(source, "source must not be null");
        if (files == null || context.actor().actorType() != PrincipalType.SYSTEM
                || !context.tenantId().equals(source.claim().tenantId()) || !context.appId().equals(source.claim().sourceAppId())) {
            throw sourceUnavailable();
        }
        var asset = files.findAssetByCode(context.tenantId(), source.fileCode()).filter(FileAsset::isAvailable)
                .orElseThrow(FileModuleEsignFilePort::sourceUnavailable);
        var binding = files.findBindingsByFileId(context.tenantId(), context.appId(), asset.fileId()).stream()
                .filter(row -> row.unboundAt() == null && row.matches(source.bizType(), source.bizId())
                        && row.tenantId().equals(context.tenantId()) && row.sourceAppId().equals(context.appId())
                        && row.fileId().equals(asset.fileId()))
                .min(Comparator.comparing(FileBinding::bindingId)).orElseThrow(FileModuleEsignFilePort::sourceUnavailable);
        var proof = new EsignPrepareStorageProof(source, asset.fileId(), binding.bindingId(), binding.bizRole(),
                asset.sizeBytes(), asset.checksumSha256());
        var expected = new ExpectedFileBinding(binding.bizType(), binding.bizId(), binding.bizRole());
        var content = fileApplicationService.readInternalContent(new ReadInternalFileContentCommand(context.tenantId(),
                source.fileCode(), SOURCE_FILE_PURPOSE, Set.of(PDF_CONTENT_TYPE, DOCX_CONTENT_TYPE), expected),
                new InternalFileExecutionContext(context.appContext(), proof.reference(), proof));
        byte[] bytes = content.bytes();
        if (!source.fileCode().equals(content.fileCode()) || bytes.length != proof.sizeBytes()
                || proof.sha256() != null && !proof.sha256().equals(Sha256Digests.bytes(bytes))
                || files.findAssetByCode(context.tenantId(), source.fileCode()).filter(asset::equals).isEmpty()
                || !files.findBindingsByFileId(context.tenantId(), context.appId(), asset.fileId()).contains(binding)) {
            throw sourceUnavailable();
        }
        return new EsignSourceFile(content.filename(), content.contentType(), bytes);
    }

    private static FileAccessDeniedException sourceUnavailable() {
        return new FileAccessDeniedException("esign source file or its exact binding is unavailable");
    }

    @Override
    public String saveSignedFileReplacingActiveRole(
            SecurityContext context,
            String bizType,
            String bizId,
            String filename,
            String contentType,
            byte[] content,
            String idempotencyKey
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Optional<String> existingFileCode = findExistingSignedFileCode(context, bizType, bizId, idempotencyKey);
        if (existingFileCode.isPresent()) {
            return existingFileCode.get();
        }
        byte[] signedContent = Objects.requireNonNull(content, "content must not be null").clone();
        return fileApplicationService.directUploadReplacingActiveRole(new DirectFileUploadCommand(
                context,
                filename,
                contentType,
                (long) signedContent.length,
                null,
                SIGNED_FILE_BIZ_ROLE,
                bizType,
                bizId,
                SIGNED_FILE_BIZ_ROLE,
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                idempotencyKey,
                new ByteArrayInputStream(signedContent)
        )).fileCode();
    }

    @Override
    public String saveOwnedSignedArchive(SecurityContext context, EsignArchiveStorageProof proof, String filename, byte[] content) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(proof, "proof must not be null");
        byte[] signedContent = Objects.requireNonNull(content, "content must not be null").clone();
        if (context.actor().actorType() != PrincipalType.SYSTEM || !context.tenantId().equals(proof.claim().tenantId())
                || !context.appId().equals(proof.claim().sourceAppId()) || signedContent.length != proof.sizeBytes()
                || !Sha256Digests.bytes(signedContent).equals(proof.sha256())) {
            throw new FileAccessDeniedException("signed archive does not match its owning execution");
        }
        if (!fileApplicationService.usesScopedStorageDispatch()) {
            Optional<FileAsset> existing = fileApplicationService.listByBizRefAndRole(context, proof.bizType(), proof.bizId(),
                    SIGNED_FILE_BIZ_ROLE).stream().filter(asset -> proof.idempotencyKey().equals(asset.idempotencyKey())).findFirst();
            if (existing.isPresent()) {
                var asset = existing.orElseThrow();
                if (!proof.sha256().equals(asset.checksumSha256()) || asset.sizeBytes() != proof.sizeBytes()
                        || !proof.contentType().equals(asset.contentType())) {
                    throw new FileAccessDeniedException("signed archive content differs from its original file");
                }
                return asset.fileCode();
            }
        }
        return fileApplicationService.directUploadReplacingActiveRole(new DirectFileUploadCommand(
                context, filename, proof.contentType(), proof.sizeBytes(), proof.sha256(), SIGNED_FILE_BIZ_ROLE,
                proof.bizType(), proof.bizId(), SIGNED_FILE_BIZ_ROLE, FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL,
                proof.idempotencyKey(), new ByteArrayInputStream(signedContent), proof)).fileCode();
    }

    private void requireSourceFileAccess(SecurityContext context, String fileCode, String bizType, String bizId) {
        boolean accessible = fileApplicationService.isBoundToBizRef(context, fileCode, bizType, bizId);
        if (!accessible) {
            throw new FileAccessDeniedException("source file is not bound to requested business object");
        }
    }

    private Optional<String> findExistingSignedFileCode(
            SecurityContext context,
            String bizType,
            String bizId,
            String idempotencyKey
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return fileApplicationService.listByBizRefAndRole(context, bizType, bizId, SIGNED_FILE_BIZ_ROLE).stream()
                .filter(asset -> idempotencyKey.equals(asset.idempotencyKey()))
                .map(FileAsset::fileCode)
                .findFirst();
    }
}
