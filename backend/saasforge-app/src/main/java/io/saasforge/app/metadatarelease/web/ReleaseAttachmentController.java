package io.saasforge.app.metadatarelease.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.metadatarelease.config.MetadataReleaseEnvironmentResolver;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.metadatarelease.core.ReleaseAttachmentService;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
@RequestMapping("/api/v1/metadata-releases/receiver/v2/installations/{installationId}/attachments")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.API_KEY)
public class ReleaseAttachmentController {
    private final ObjectProvider<ReleaseAttachmentService> attachments;
    private final String environmentId;

    public ReleaseAttachmentController(ObjectProvider<ReleaseAttachmentService> attachments, Environment environment) {
        this.attachments = attachments;
        this.environmentId = MetadataReleaseEnvironmentResolver.resolve(environment);
    }

    @PostMapping(value="/{artifactDigest}/{logicalKey}", consumes="application/octet-stream")
    @RequirePermission(permissionCode=ReleaseAttachmentService.RECEIVE_PERMISSION,resourceCode="metadata-release:receiver",scope=DataScopeType.ALL)
    public WebResponse<AttachmentReceiptView> receive(@PathVariable Long installationId,@PathVariable String artifactDigest,
            @PathVariable String logicalKey,HttpServletRequest request) throws IOException {
        if (installationId == null || installationId <= 0 || !artifactDigest.matches("[0-9a-f]{64}")
                || !logicalKey.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}"))
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_REFERENCE_INVALID");
        var service = attachments.getIfAvailable();
        if (service == null) throw new IllegalStateException("RELEASE_ATTACHMENT_UNAVAILABLE");
        var context = SecurityContextHolder.requireContext();
        var access = new ReleaseAccess(context.appId(),context.appCode(),context.tenantId(),
                new ReleaseActor(context.actor().actorType(),context.actor().actorId(),null),context);
        MetadataReleaseReceiverController.requireDestination(request, environmentId, access);
        var file = service.receive(access,installationId,artifactDigest,logicalKey,request.getInputStream());
        return WebResponse.success(new AttachmentReceiptView(artifactDigest,logicalKey,file.descriptor().checksumSha256(),
                file.fileId().toString(),file.fileCode(),"AVAILABLE"));
    }
    public record AttachmentReceiptView(String artifactDigest,String logicalKey,String checksumSha256,String fileId,String fileCode,String state) { }
}
