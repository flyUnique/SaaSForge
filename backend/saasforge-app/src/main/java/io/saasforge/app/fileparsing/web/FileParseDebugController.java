package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoProfileService;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoProfileView;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoReferenceView;
import io.saasforge.fileparsing.application.debug.FileParseDebugDemoReference;
import io.saasforge.fileparsing.application.debug.FileParseDebugSubmissionService;
import io.saasforge.fileparsing.application.debug.SubmitFileParseDebugRequestCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseRequestResult;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/file-parsing/debug")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class FileParseDebugController {

    private static final String RESOURCE_CODE = "file-parsing:request";
    private static final String DEBUG_PERMISSION_CODE = "file-parsing:request:debug";

    private final ObjectProvider<FileParseDebugDemoProfileService> demoProfileService;
    private final ObjectProvider<FileParseDebugSubmissionService> debugSubmissionService;

    public FileParseDebugController(
            ObjectProvider<FileParseDebugDemoProfileService> demoProfileService,
            ObjectProvider<FileParseDebugSubmissionService> debugSubmissionService
    ) {
        this.demoProfileService = Objects.requireNonNull(
                demoProfileService,
                "demoProfileService must not be null"
        );
        this.debugSubmissionService = Objects.requireNonNull(
                debugSubmissionService,
                "debugSubmissionService must not be null"
        );
    }

    @PostMapping("/demo-profile")
    @RequirePermission(
            permissionCode = DEBUG_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseDebugDemoProfileView> ensureDemoProfile() {
        return WebResponse.success(requireDemoProfileService()
                .ensureDemoProfile(SecurityContextHolder.requireContext()));
    }

    @GetMapping("/demo-profile/reference")
    @RequirePermission(permissionCode = "file-parsing:debug-case:manage", resourceCode = "file-parsing:debug-case", scope = DataScopeType.ALL)
    public WebResponse<FileParseDebugDemoReferenceView> reference() {
        return WebResponse.success(requireDemoProfileService().reference());
    }

    @GetMapping("/demo-profile/reference/file")
    @RequirePermission(permissionCode = DEBUG_PERMISSION_CODE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<byte[]> referenceFile() {
        byte[] bytes = requireDemoProfileService().referenceFile();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
                .contentLength(bytes.length).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(FileParseDebugDemoReference.FILENAME).build().toString())
                .header("X-Content-Type-Options", "nosniff").body(bytes);
    }

    @PostMapping("/requests")
    @RequirePermission(
            permissionCode = DEBUG_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<SubmitFileParseRequestResult> submit(@RequestBody SubmitDebugRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(requireDebugSubmissionService().submit(new SubmitFileParseDebugRequestCommand(
                context,
                request.profileCode(),
                request.bizType(),
                request.bizId(),
                request.toFiles(),
                request.idempotencyKey(),
                request.priorityOrDefault()
        )));
    }

    private FileParseDebugDemoProfileService requireDemoProfileService() {
        FileParseDebugDemoProfileService service = demoProfileService.getIfAvailable();
        if (service == null) {
            throw new ApplicationException(
                    ErrorType.BUSINESS,
                    "FILE_PARSING_DEMO_UNAVAILABLE",
                    "内置参考示例当前不可用，请选择已发布的解析配置或联系管理员启用示例。"
            );
        }
        return service;
    }

    private FileParseDebugSubmissionService requireDebugSubmissionService() {
        FileParseDebugSubmissionService service = debugSubmissionService.getIfAvailable();
        if (service == null) {
            throw unavailable();
        }
        return service;
    }

    private ApplicationException unavailable() {
        return new ApplicationException(
                ErrorType.BUSINESS,
                "FILE_PARSING_DEBUG_UNAVAILABLE",
                "解析提交服务尚未就绪，请联系管理员检查文件解析服务。"
        );
    }

    private record SubmitDebugRequest(
            String profileCode,
            String bizType,
            String bizId,
            List<InputFileRequest> files,
            String idempotencyKey,
            Integer priority
    ) {

        private List<SubmitFileParseDebugRequestCommand.InputFile> toFiles() {
            if (files == null) {
                return List.of();
            }
            return files.stream()
                    .map(file -> new SubmitFileParseDebugRequestCommand.InputFile(
                            file.fileCode(),
                            file.clientFileId(),
                            file.bizRole()
                    ))
                    .toList();
        }

        private int priorityOrDefault() {
            return priority == null ? 0 : priority;
        }
    }

    private record InputFileRequest(String fileCode, String clientFileId, String bizRole) {
    }
}
