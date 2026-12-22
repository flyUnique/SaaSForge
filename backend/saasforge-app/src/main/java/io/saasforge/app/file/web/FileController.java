package io.saasforge.app.file.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.file.application.CompleteFileUploadCommand;
import io.saasforge.file.application.CreateFileAccessUrlCommand;
import io.saasforge.file.application.CreatePresignedFileUploadCommand;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessUrlResult;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileContentTypeSupport;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.file.application.PresignedFileUploadResult;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileUploadMode;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/v1/files")
@RequirePrincipal({PrincipalType.SYS_USER, PrincipalType.CUSTOMER})
public class FileController {

    private static final String DEFAULT_CONTENT_TYPE = MediaType.APPLICATION_OCTET_STREAM_VALUE;

    private final FileApplicationService fileApplicationService;

    public FileController(FileApplicationService fileApplicationService) {
        this.fileApplicationService = fileApplicationService;
    }

    @PostMapping("/presigned-uploads")
    public WebResponse<PresignedFileUploadResult> createPresignedUpload(
            @RequestBody CreatePresignedUploadRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PresignedFileUploadResult result = fileApplicationService.createPresignedUpload(
                new CreatePresignedFileUploadCommand(
                        context,
                        request.filename(),
                        contentType(request.contentType()),
                        request.sizeBytes(),
                        request.checksumSha256(),
                        request.filePurpose(),
                        request.bizType(),
                        request.bizId(),
                        request.bizRole(),
                        uploadVisibility(request.visibility()),
                        sensitivityLevel(context, request.sensitivityLevel()),
                        request.idempotencyKey()
                )
        );
        return WebResponse.success(result);
    }

    @PostMapping(value = "/direct-upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public WebResponse<FileAssetResponse> directUpload(
            @RequestPart("file") MultipartFile file,
            @RequestParam String filePurpose,
            @RequestParam String bizType,
            @RequestParam String bizId,
            @RequestParam String bizRole,
            @RequestParam(required = false) String filename,
            @RequestParam(required = false) String checksumSha256,
            @RequestParam(required = false) FileVisibility visibility,
            @RequestParam(required = false) FileSensitivityLevel sensitivityLevel,
            @RequestParam(required = false) String idempotencyKey
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        try {
            FileAsset asset = fileApplicationService.directUpload(new DirectFileUploadCommand(
                    context,
                    filename(file, filename),
                    contentType(file.getContentType()),
                    file.getSize(),
                    checksumSha256,
                    filePurpose,
                    bizType,
                    bizId,
                    bizRole,
                    uploadVisibility(visibility),
                    sensitivityLevel(context, sensitivityLevel),
                    idempotencyKey,
                    file.getInputStream()
            ));
            return WebResponse.success(FileAssetResponse.from(asset));
        } catch (IOException ex) {
            throw new FileStorageException("failed to read multipart file stream", ex);
        }
    }

    @PostMapping("/{fileCode}/complete-upload")
    public WebResponse<FileAssetResponse> completeUpload(
            @PathVariable String fileCode,
            @RequestBody CompleteUploadRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        FileAsset asset = fileApplicationService.completeUpload(new CompleteFileUploadCommand(
                context,
                fileCode,
                request.checksumSha256()
        ));
        return WebResponse.success(FileAssetResponse.from(asset));
    }

    @PostMapping("/{fileCode}/access-urls")
    public WebResponse<FileAccessUrlResult> createAccessUrl(
            @PathVariable String fileCode,
            @RequestBody CreateAccessUrlRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        FileAccessUrlResult result = fileApplicationService.createAccessUrl(new CreateFileAccessUrlCommand(
                context,
                fileCode,
                request.action() == null ? FileAccessAction.PREVIEW : request.action(),
                request.bizType(),
                request.bizId()
        ));
        return WebResponse.success(result);
    }

    @GetMapping
    public WebResponse<List<FileAssetResponse>> listByBizRef(
            @RequestParam String bizType,
            @RequestParam String bizId,
            @RequestParam(required = false) String bizRole
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        List<FileAsset> files = bizRole == null || bizRole.isBlank()
                ? fileApplicationService.listByBizRef(context, bizType, bizId)
                : fileApplicationService.listByBizRefAndRole(context, bizType, bizId, bizRole);
        return WebResponse.success(files
                .stream()
                .map(FileAssetResponse::from)
                .toList());
    }

    @GetMapping("/{fileCode}")
    public WebResponse<FileAssetResponse> getByCode(@PathVariable String fileCode) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(FileAssetResponse.from(fileApplicationService.getByCode(context, fileCode)));
    }

    private static FileVisibility uploadVisibility(FileVisibility requested) {
        return requested == null ? FileVisibility.INTERNAL : requested;
    }

    private static FileSensitivityLevel sensitivityLevel(
            SecurityContext context,
            FileSensitivityLevel requested
    ) {
        if (requested != null) {
            return requested;
        }
        return context.actor().actorType() == PrincipalType.CUSTOMER
                ? FileSensitivityLevel.NORMAL
                : FileSensitivityLevel.INTERNAL;
    }

    private static String filename(MultipartFile file, String requestedFilename) {
        if (requestedFilename != null && !requestedFilename.isBlank()) {
            return requestedFilename;
        }
        String filename = file.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            return file.getName();
        }
        return filename;
    }

    private static String contentType(String contentType) {
        String normalized = FileContentTypeSupport.normalizeDeclared(contentType);
        return normalized == null || normalized.isBlank() ? DEFAULT_CONTENT_TYPE : normalized;
    }

    public record CreatePresignedUploadRequest(
            String filename,
            String contentType,
            Long sizeBytes,
            String checksumSha256,
            String filePurpose,
            String bizType,
            String bizId,
            String bizRole,
            FileVisibility visibility,
            FileSensitivityLevel sensitivityLevel,
            String idempotencyKey
    ) {
    }

    public record CompleteUploadRequest(String checksumSha256) {
    }

    public record CreateAccessUrlRequest(
            FileAccessAction action,
            String bizType,
            String bizId
    ) {
    }

    public record FileAssetResponse(
            String fileCode,
            String originalFilename,
            String contentType,
            String extension,
            Long sizeBytes,
            String checksumSha256,
            FileUploadMode uploadMode,
            FileAssetStatus status,
            FileSensitivityLevel sensitivityLevel,
            Instant uploadExpiresAt,
            Instant createdAt,
            Instant updatedAt
    ) {

        public static FileAssetResponse from(FileAsset asset) {
            return new FileAssetResponse(
                    asset.fileCode(),
                    asset.originalFilename(),
                    asset.contentType(),
                    asset.extension(),
                    asset.sizeBytes(),
                    asset.checksumSha256(),
                    asset.uploadMode(),
                    asset.status(),
                    asset.sensitivityLevel(),
                    asset.uploadExpiresAt(),
                    asset.createdAt(),
                    asset.updatedAt()
            );
        }
    }
}
