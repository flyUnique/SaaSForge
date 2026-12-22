package io.saasforge.app.retention.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.retention.application.RetentionHold;
import io.saasforge.retention.application.RetentionHoldPage;
import io.saasforge.retention.application.RetentionHoldPageQuery;
import io.saasforge.retention.application.RetentionHoldService;
import io.saasforge.retention.application.RetentionHoldStatus;
import io.saasforge.retention.application.RetentionRunService;
import io.saasforge.retention.application.RetentionTargetCatalog;
import io.saasforge.retention.core.RetentionTargetView;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/data-retention")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class DataRetentionController {

    private static final String RESOURCE_CODE = "maintenance:data-retention";

    private final RetentionTargetCatalog targetCatalog;
    private final RetentionRunService runService;
    private final RetentionHoldService holdService;

    public DataRetentionController(
            RetentionTargetCatalog targetCatalog,
            RetentionRunService runService,
            RetentionHoldService holdService
    ) {
        this.targetCatalog = targetCatalog;
        this.runService = runService;
        this.holdService = holdService;
    }

    @GetMapping("/targets")
    @RequirePermission(
            permissionCode = "maintenance:data-retention:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<DataRetentionTargetResponse>> listTargets(
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        List<RetentionTargetView> targets = targetCatalog.listTargets(context);
        List<DataRetentionTargetResponse> pageItems = slice(targets, pageRequest).stream()
                .map(DataRetentionTargetResponse::from)
                .toList();
        return WebResponse.success(PageResult.of(pageItems, targets.size(), pageRequest));
    }

    @PostMapping("/runs")
    @RequirePermission(
            permissionCode = "maintenance:data-retention:execute",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<StartRunResponse> startRun(@RequestBody StartDataRetentionRunRequest request) {
        Long jobId = runService.submit(SecurityContextHolder.requireContext(), request.toCommand());
        return WebResponse.success(new StartRunResponse(jobId));
    }

    @GetMapping("/holds")
    @RequirePermission(
            permissionCode = "maintenance:data-retention:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<DataRetentionHoldResponse>> listHolds(
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) String targetCode,
            @RequestParam(required = false) RetentionHoldStatus status,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        RetentionHoldPage page = holdService.page(context, new RetentionHoldPageQuery(
                context.appId(),
                tenantId,
                targetCode,
                status,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(
                page.items().stream().map(DataRetentionHoldResponse::from).toList(),
                page.total(),
                pageRequest
        ));
    }

    @PostMapping("/holds")
    @RequirePermission(
            permissionCode = "maintenance:data-retention:hold",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataRetentionHoldResponse> createHold(
            @RequestBody CreateDataRetentionHoldRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        RetentionHold hold = holdService.create(context, request.toCommand(context));
        return WebResponse.success(DataRetentionHoldResponse.from(hold));
    }

    @PostMapping("/holds/{holdId}/release")
    @RequirePermission(
            permissionCode = "maintenance:data-retention:hold",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataRetentionHoldResponse> releaseHold(@PathVariable Long holdId) {
        RetentionHold hold = holdService.release(SecurityContextHolder.requireContext(), holdId);
        return WebResponse.success(DataRetentionHoldResponse.from(hold));
    }

    private static <T> List<T> slice(List<T> items, PageRequest request) {
        long offset = request.offset();
        if (offset >= items.size()) {
            return List.of();
        }
        int fromIndex = Math.toIntExact(offset);
        int toIndex = Math.min(fromIndex + request.pageSize(), items.size());
        return items.subList(fromIndex, toIndex);
    }

    public record StartRunResponse(Long jobId) {
    }
}
