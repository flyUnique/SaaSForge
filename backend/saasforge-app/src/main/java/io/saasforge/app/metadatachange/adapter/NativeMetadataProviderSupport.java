package io.saasforge.app.metadatachange.adapter;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.nio.charset.StandardCharsets;

/** Shared input and access checks; each provider still owns its resource policy and exact owner checks. */
public final class NativeMetadataProviderSupport {
    private NativeMetadataProviderSupport() { }

    public static Long resourceId(MetadataIdentity identity) {
        try {
            return LongValueContract.positiveString(identity.resourceKey(), "resourceKey");
        } catch (IllegalArgumentException invalid) {
            throw notFound();
        }
    }

    public static void requirePermission(SecurityContext context, String permission) {
        if (context == null || context.authMethod() != AuthenticationMethod.BEARER || context.actor() == null
                || context.actor().actorType() != PrincipalType.SYS_USER || !context.hasPermission(permission)
                || !context.hasDataScope(permission.substring(0, permission.lastIndexOf(':')), io.saasforge.security.DataScopeType.ALL)) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "METADATA_ACCESS_DENIED", "Metadata read denied");
        }
    }

    public static ApplicationException notFound() {
        return new ApplicationException(ErrorType.NOT_FOUND, "METADATA_REVISION_NOT_FOUND", "Metadata version not found");
    }
    public static String rawContentDigest(String text) {
        return Sha256Digests.bytes(text.getBytes(StandardCharsets.UTF_8));
    }
}
