package io.saasforge.app.metadatarelease.adapter.file;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.metadatarelease.core.ReleaseAttachmentService;
import io.saasforge.metadatarelease.core.model.AttachmentTransfer;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.TenantContext;

/** Native App status, current requesting-user authority and independently authorized storage ownership. */
public final class ReleaseAttachmentFileAuthority {
    private final ReleaseAttachmentRepository repository;
    private final IamAuthenticationService authentication;
    private final IamAppRepository apps;

    public ReleaseAttachmentFileAuthority(ReleaseAttachmentRepository repository, IamAuthenticationService authentication, IamAppRepository apps) {
        this.repository = repository;
        this.authentication = authentication;
        this.apps = apps;
    }

    public TenantContext requireRequester(AttachmentTransfer transfer, AppContext app) {
        return requireRequester(transfer, app, 0);
    }

    private TenantContext requireRequester(AttachmentTransfer transfer, AppContext app, int depth) {
        if (depth >= 32) throw denied();
        requireApp(app, transfer.key().appId());
        var reception = repository.reception(app.appId(), transfer.key().installationId()).orElseThrow(ReleaseAttachmentFileAuthority::denied);
        var original = authentication.createSecurityContext(transfer.requestedById(), reception.operationTenantId(), app);
        String permission = transfer.key().purpose() == AttachmentTransfer.Purpose.RECEIVED && transfer.inheritedFromTransferId() == null
                ? ReleaseAttachmentService.RECEIVE_PERMISSION : ReleaseAttachmentService.MANAGE_PERMISSION;
        if (!original.hasPermission(permission) || (transfer.key().owner().scope().equals(MetadataScope.GLOBAL) && !original.isSuperAdmin())) throw denied();
        if (transfer.inheritedFromTransferId() != null && java.util.Set.of(AttachmentTransfer.State.RESERVED, AttachmentTransfer.State.TRANSFERRING, AttachmentTransfer.State.FAILED).contains(transfer.state())) {
            var source = repository.findById(app.appId(), transfer.inheritedFromTransferId(), false).orElseThrow(ReleaseAttachmentFileAuthority::denied);
            var sourceReception = repository.reception(app.appId(), source.key().installationId()).orElseThrow(ReleaseAttachmentFileAuthority::denied);
            if (!source.key().installationId().equals(reception.supersedesInstallationId())
                    || !sourceReception.operationTenantId().equals(reception.operationTenantId())
                    || source.key().purpose() != AttachmentTransfer.Purpose.RECEIVED || source.state() != AttachmentTransfer.State.AVAILABLE
                    || !source.key().owner().equals(transfer.key().owner()) || !source.key().artifactDigest().equals(transfer.key().artifactDigest())
                    || !source.descriptor().equals(transfer.descriptor())) throw denied();
            requireRequester(source, app, depth + 1);
        }
        return authentication.availableTenants(transfer.requestedById(), app.appId()).stream()
                .filter(tenant -> tenant.tenantId().equals(transfer.storageTenantId())).findFirst().orElseThrow(ReleaseAttachmentFileAuthority::denied);
    }

    public TenantContext requireCaller(ReleaseAccess access, AttachmentTransfer transfer) {
        if (access.actor().type() != PrincipalType.SYS_USER) throw denied();
        var reception = repository.reception(access.appId(), transfer.key().installationId()).orElseThrow(ReleaseAttachmentFileAuthority::denied);
        if (!access.operationTenantId().equals(reception.operationTenantId())) throw denied();
        var original = authentication.createSecurityContext(access.actor().id(), access.operationTenantId(), access.securityContext().appContext());
        String permission = transfer.key().purpose() == AttachmentTransfer.Purpose.RECEIVED
                ? ReleaseAttachmentService.RECEIVE_PERMISSION : ReleaseAttachmentService.MANAGE_PERMISSION;
        boolean callerAllowed = access.securityContext().hasPermission(permission) && original.hasPermission(permission);
        if (transfer.key().purpose() == AttachmentTransfer.Purpose.RECEIVED) {
            callerAllowed |= access.securityContext().hasPermission(ReleaseAttachmentService.MANAGE_PERMISSION)
                    && original.hasPermission(ReleaseAttachmentService.MANAGE_PERMISSION);
        }
        if (!callerAllowed
                || (transfer.key().owner().scope().equals(MetadataScope.GLOBAL) && !original.isSuperAdmin())) throw denied();
        requireRequester(transfer, access.securityContext().appContext());
        return authentication.availableTenants(access.actor().id(), access.appId()).stream()
                .filter(tenant -> tenant.tenantId().equals(transfer.storageTenantId())).findFirst().orElseThrow(ReleaseAttachmentFileAuthority::denied);
    }

    private void requireApp(AppContext app, Long appId) {
        if (!app.appId().equals(appId) || apps.findByIds(java.util.List.of(appId)).stream().noneMatch(value ->
                value.appId().equals(appId) && value.appCode().equals(app.appCode()) && "ACTIVE".equals(value.status()))) throw denied();
    }
    private static FileAccessDeniedException denied() { return new FileAccessDeniedException("Metadata attachment file authority unavailable"); }
}
