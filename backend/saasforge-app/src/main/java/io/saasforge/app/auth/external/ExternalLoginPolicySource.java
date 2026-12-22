package io.saasforge.app.auth.external;

import io.saasforge.iam.core.directory.DirectorySourceKey;

import java.util.Optional;

/** Supplies provider policies for external identity session revalidation. */
public interface ExternalLoginPolicySource {
    Optional<? extends ExternalLoginPolicy> find(Long appId, String clientCode, DirectorySourceKey sourceKey);

    default Optional<? extends ExternalLoginPolicy> find(Long appId, Long tenantId, String clientCode,
            DirectorySourceKey sourceKey) {
        return find(appId, clientCode, sourceKey)
                .filter(policy -> java.util.Objects.equals(policy.tenantId(), tenantId));
    }
}
