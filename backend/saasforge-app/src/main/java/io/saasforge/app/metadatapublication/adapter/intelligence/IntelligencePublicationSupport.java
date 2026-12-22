package io.saasforge.app.metadatapublication.adapter.intelligence;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataAccess;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

final class IntelligencePublicationSupport {
    private IntelligencePublicationSupport() { }

    static List<Capability> action(SecurityContext context, MetadataRevision revision, String type,
            String permission, boolean admin, Action action, String label, boolean stateAllowed) {
        MetadataAccess.requireContext(context, revision.identity());
        if (!type.equals(revision.identity().resourceType())) throw missing();
        String resource = permission.substring(0, permission.lastIndexOf(':'));
        boolean authorized = context.hasPermission(permission) && context.hasDataScope(resource, DataScopeType.ALL)
                && (!admin || "ADMIN".equals(context.tenantContext().tenantType()));
        return List.of(new Capability(action, label, authorized && stateAllowed,
                !authorized ? "缺少资源操作权限或管理范围" : !stateAllowed ? "当前版本状态不允许此操作" : null));
    }

    static void requireAction(List<Capability> actions, Action action) {
        if (actions.stream().noneMatch(item -> item.action() == action && item.available())) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "METADATA_PUBLICATION_ACTION_DENIED", "Publication action denied");
        }
    }

    static void unchanged(MetadataRevision expected, String content, String lifecycle, Instant changedAt) {
        if (!Objects.equals(expected.contentRevision(), content) || !Objects.equals(expected.lifecycle(), lifecycle)
                || !Objects.equals(expected.changedAt(), changedAt)) {
            throw new ApplicationException(ErrorType.CONFLICT, "METADATA_PUBLICATION_VERSION_CONFLICT",
                    "Metadata version changed; reload before publishing");
        }
    }

    static ApplicationException missing() {
        return new ApplicationException(ErrorType.NOT_FOUND, "METADATA_REVISION_NOT_FOUND", "Metadata version not found");
    }
}
