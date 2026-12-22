package io.saasforge.app.metadatarelease.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatarelease.core.application.MetadataApplicationPermissions;
import io.saasforge.metadatarelease.core.application.MetadataApplicationService;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/metadata-releases")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public final class MetadataApplicationController {
    private final ObjectProvider<MetadataApplicationService> applications;
    private final MetadataApplicationWebMapper mapper;

    public MetadataApplicationController(ObjectProvider<MetadataApplicationService> applications, MetadataApplicationWebMapper mapper) {
        this.applications = applications;
        this.mapper = mapper;
    }

    @PostMapping("/installations/{installationId}/application-previews")
    @RequirePermission(permissionCode = MetadataApplicationPermissions.APPLY, resourceCode = "metadata-release:application", scope = DataScopeType.ALL)
    public WebResponse<MetadataApplicationWebMapper.PreviewView> preview(@PathVariable Long installationId, @RequestBody(required = false) JsonNode body) {
        mapper.empty(body);
        return WebResponse.success(mapper.preview(service().previewApply(access(), installationId)));
    }

    @PostMapping("/installations/{installationId}/applications")
    @RequirePermission(permissionCode = MetadataApplicationPermissions.APPLY, resourceCode = "metadata-release:application", scope = DataScopeType.ALL)
    public WebResponse<MetadataApplicationWebMapper.ReceiptView> apply(@PathVariable Long installationId, @RequestBody JsonNode body) {
        return WebResponse.success(mapper.receipt(service().apply(access(), installationId, mapper.confirm(body))));
    }

    @GetMapping("/installations/{installationId}/applications")
    @RequirePermission(permissionCode = MetadataApplicationPermissions.READ, resourceCode = "metadata-release:application", scope = DataScopeType.ALL)
    public WebResponse<MetadataApplicationWebMapper.HistoryView> history(@PathVariable Long installationId,
            @RequestParam(defaultValue = "1") int pageNo, @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String idempotencyKey) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100 || idempotencyKey != null && idempotencyKey.length() > 128)
            throw new IllegalArgumentException("METADATA_APPLICATION_PAGE_INVALID");
        return WebResponse.success(mapper.history(service().history(access(), installationId, pageNo, pageSize, idempotencyKey)));
    }

    @PostMapping("/applications/{applicationId}/revert-previews")
    @RequirePermission(permissionCode = MetadataApplicationPermissions.REVERT, resourceCode = "metadata-release:application", scope = DataScopeType.ALL)
    public WebResponse<MetadataApplicationWebMapper.PreviewView> revertPreview(@PathVariable Long applicationId, @RequestBody(required = false) JsonNode body) {
        mapper.empty(body);
        return WebResponse.success(mapper.preview(service().previewRevert(access(), applicationId)));
    }

    @PostMapping("/applications/{applicationId}/reverts")
    @RequirePermission(permissionCode = MetadataApplicationPermissions.REVERT, resourceCode = "metadata-release:application", scope = DataScopeType.ALL)
    public WebResponse<MetadataApplicationWebMapper.ReceiptView> revert(@PathVariable Long applicationId, @RequestBody JsonNode body) {
        return WebResponse.success(mapper.receipt(service().revert(access(), applicationId, mapper.confirm(body))));
    }

    private MetadataApplicationService service() {
        var service = applications.getIfAvailable();
        if (service == null) throw new ApplicationException(ErrorType.CONFLICT, "METADATA_APPLICATION_UNAVAILABLE", "正式应用服务暂不可用");
        return service;
    }
    private static ReleaseAccess access() {
        var context = SecurityContextHolder.requireContext();
        return new ReleaseAccess(context.appId(), context.appCode(), context.tenantId(),
                new ReleaseActor(context.actor().actorType(), context.actor().actorId(), null), context);
    }
}
