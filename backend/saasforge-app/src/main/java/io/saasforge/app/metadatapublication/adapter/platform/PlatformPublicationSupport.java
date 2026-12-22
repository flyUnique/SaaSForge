package io.saasforge.app.metadatapublication.adapter.platform;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataAccess;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Set;

final class PlatformPublicationSupport {
    private PlatformPublicationSupport() { }
    static void identity(SecurityContext context, MetadataRevision revision, String type, Set<MetadataScope> scopes) {
        MetadataAccess.requireContext(context, revision.identity());
        if (!type.equals(revision.identity().resourceType()) || !scopes.contains(revision.identity().scope())) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "METADATA_PUBLICATION_IDENTITY_MISMATCH", "元数据版本归属不匹配");
        }
    }
    static boolean permission(SecurityContext context, String permission) {
        return context.hasPermission(permission) && context.hasDataScope(permission.substring(0, permission.lastIndexOf(':')), DataScopeType.ALL);
    }
    static Capability capability(Action action, String label, boolean permitted, boolean state, String reason) {
        return new Capability(action, label, permitted && state, !permitted ? "缺少操作权限" : state ? null : reason);
    }
    static void requireAction(List<Capability> actions, Action action) {
        if (actions.stream().noneMatch(candidate -> candidate.action() == action && candidate.available())) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "METADATA_PUBLICATION_ACTION_UNAVAILABLE", "当前版本不允许此发布动作");
        }
    }
    static long rowVersion(MetadataRevision revision) {
        String[] parts = revision.contentRevision().split(":", 3);
        if (parts.length != 3 || !revision.id().toString().equals(parts[0])) throw changed();
        try {
            long version = Long.parseLong(parts[1]);
            if (version < 0) throw changed();
            return version;
        } catch (NumberFormatException exception) { throw changed(); }
    }
    static ApplicationException changed() {
        return new ApplicationException(ErrorType.CONFLICT, "METADATA_PUBLICATION_CONTENT_CHANGED", "版本内容已变化，请刷新后重新确认");
    }
}
