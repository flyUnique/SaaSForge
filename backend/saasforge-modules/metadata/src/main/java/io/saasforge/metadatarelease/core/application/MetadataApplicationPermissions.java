package io.saasforge.metadatarelease.core.application;

import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

public final class MetadataApplicationPermissions {
    public static final String READ = "metadata-release:application:read";
    public static final String APPLY = "metadata-release:application:apply";
    public static final String REVERT = "metadata-release:application:revert";
    private MetadataApplicationPermissions() { }

    public static void require(ReleaseAccess access, String permission) {
        var context = access.securityContext();
        if (access.actor().type() != PrincipalType.SYS_USER || context.authMethod() != AuthenticationMethod.BEARER
                || context.sessionId() == null || !context.hasPermission(permission))
            throw new io.saasforge.error.ApplicationException(io.saasforge.error.ErrorType.FORBIDDEN,
                    "METADATA_APPLICATION_FORBIDDEN", "无权执行正式应用操作");
    }
}
