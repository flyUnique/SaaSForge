package io.saasforge.app.dataexchange.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService;
import io.saasforge.dataexchange.application.export.SubmitExportCommand;
import io.saasforge.dataexchange.application.importing.CreateImportJobCommand;
import io.saasforge.dataexchange.application.importing.DataExchangeImportApplicationService;
import io.saasforge.dataexchange.application.job.DataExchangeJobPage;
import io.saasforge.dataexchange.application.job.DataExchangeJobPageQuery;
import io.saasforge.dataexchange.application.job.DataExchangeJobQueryService;
import io.saasforge.dataexchange.application.job.DataExchangeJobView;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.app.file.web.FileController.FileAssetResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.MediaType;
import java.io.IOException;

import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/data-exchange")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods({AuthenticationMethod.BEARER, AuthenticationMethod.API_KEY})
public class DataExchangeJobController {

    private static final String RESOURCE_CODE = "data-exchange:job";

    private final ObjectProvider<DataExchangeExportApplicationService> exportApplicationService;
    private final ObjectProvider<DataExchangeImportApplicationService> importApplicationService;
    private final ObjectProvider<DataExchangeJobQueryService> jobQueryService;
    private final FileApplicationService fileApplicationService;

    public DataExchangeJobController(
            ObjectProvider<DataExchangeExportApplicationService> exportApplicationService,
            ObjectProvider<DataExchangeImportApplicationService> importApplicationService,
            ObjectProvider<DataExchangeJobQueryService> jobQueryService,
            FileApplicationService fileApplicationService
    ) {
        this.exportApplicationService = exportApplicationService;
        this.importApplicationService = importApplicationService;
        this.jobQueryService = jobQueryService;
        this.fileApplicationService = fileApplicationService;
    }

    @PostMapping(value = "/import-jobs/{jobId}/source", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(permissionCode = ExchangePermissionCodes.JOB_IMPORT, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<FileAssetResponse> uploadImportSource(@PathVariable Long jobId, @RequestPart("file") MultipartFile file) {
        SecurityContext context = SecurityContextHolder.requireContext();
        importApplicationService.getObject().requireSourceUpload(context, jobId);
        if (!"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet".equals(file.getContentType())) {
            throw new IllegalArgumentException("import source must be an .xlsx workbook");
        }
        try {
            return WebResponse.success(FileAssetResponse.from(fileApplicationService.directUploadReplacingActiveRole(
                    new DirectFileUploadCommand(context, file.getOriginalFilename(), file.getContentType(), file.getSize(), null,
                            "DATA_EXCHANGE_IMPORT_SOURCE", "async_job", jobId.toString(), "IMPORT_SOURCE",
                            FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL, null, file.getInputStream()))));
        } catch (IOException exception) {
            throw new FileStorageException("failed to read import source", exception);
        }
    }

    @PostMapping("/export-jobs")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.JOB_EXPORT,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeJobView> createExportJob(@RequestBody CreateExportJobRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(exportApplicationService.getObject().submit(new SubmitExportCommand(
                context,
                request.templateVersionId(),
                request.outputFormat(),
                request.parameters(),
                request.idempotencyKey()
        )));
    }

    @PostMapping("/import-jobs")
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.JOB_IMPORT,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeJobView> createImportJob(@RequestBody CreateImportJobRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(importApplicationService.getObject().create(new CreateImportJobCommand(
                context,
                request.templateVersionId(),
                request.idempotencyKey()
        )));
    }

    @PostMapping("/import-jobs/{jobId}/start-validation")
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.JOB_IMPORT,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeJobView> startImportValidation(@PathVariable Long jobId) {
        return WebResponse.success(importApplicationService.getObject().startValidation(
                SecurityContextHolder.requireContext(),
                jobId
        ));
    }

    @PostMapping("/import-jobs/{jobId}/confirm")
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.JOB_CONFIRM,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeJobView> confirmImport(@PathVariable Long jobId) {
        return WebResponse.success(importApplicationService.getObject().confirm(
                SecurityContextHolder.requireContext(),
                jobId
        ));
    }

    @GetMapping("/jobs")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.JOB_READ,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<DataExchangeJobView>> page(
            @RequestParam(required = false) String jobType,
            @RequestParam(required = false) AsyncJobStatus status,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        DataExchangeJobPage page = jobQueryService.getObject().page(new DataExchangeJobPageQuery(
                context,
                jobType,
                status,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(
                page.items(),
                page.total(),
                pageRequest
        ));
    }

    @GetMapping("/jobs/{jobId}")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.JOB_READ,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeJobView> get(@PathVariable Long jobId) {
        return WebResponse.success(jobQueryService.getObject().get(
                SecurityContextHolder.requireContext(),
                jobId
        ));
    }

    @PostMapping("/jobs/{jobId}/retry")
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.JOB_RETRY,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeJobView> retry(@PathVariable Long jobId) {
        return WebResponse.success(jobQueryService.getObject().retry(
                SecurityContextHolder.requireContext(),
                jobId
        ));
    }

    @PostMapping("/jobs/{jobId}/cancel")
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.JOB_CANCEL,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeJobView> cancel(@PathVariable Long jobId) {
        return WebResponse.success(jobQueryService.getObject().cancel(
                SecurityContextHolder.requireContext(),
                jobId
        ));
    }

    public record CreateExportJobRequest(
            Long templateVersionId,
            String outputFormat,
            Map<String, Object> parameters,
            String idempotencyKey
    ) {
        public CreateExportJobRequest {
            Objects.requireNonNull(templateVersionId, "templateVersionId must not be null");
            if (outputFormat == null || outputFormat.isBlank()) {
                throw new IllegalArgumentException("outputFormat must not be blank");
            }
            parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
        }
    }

    public record CreateImportJobRequest(
            Long templateVersionId,
            String idempotencyKey
    ) {
        public CreateImportJobRequest {
            Objects.requireNonNull(templateVersionId, "templateVersionId must not be null");
        }
    }
}
