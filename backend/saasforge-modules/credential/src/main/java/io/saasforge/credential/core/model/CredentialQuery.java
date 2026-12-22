package io.saasforge.credential.core.model;

import java.util.Objects;

public record CredentialQuery(CredentialScope scope, CredentialKind kind, CredentialStatus status,
        String keyword, int pageNo, int pageSize, CredentialMaterial.CloudVendor cloudVendor) {
    public CredentialQuery(CredentialScope scope, CredentialKind kind, CredentialStatus status,
            String keyword, int pageNo, int pageSize) {
        this(scope, kind, status, keyword, pageNo, pageSize, null);
    }

    public CredentialQuery {
        Objects.requireNonNull(scope, "scope");
        if (pageNo <= 0 || pageSize <= 0 || pageSize > 100 || keyword != null && keyword.length() > 128) {
            throw new IllegalArgumentException("CREDENTIAL_QUERY_INVALID");
        }
        if (cloudVendor != null) {
            if (kind != null && kind != CredentialKind.CLOUD_ACCESS_KEY) {
                throw new IllegalArgumentException("CREDENTIAL_QUERY_INVALID");
            }
            kind = CredentialKind.CLOUD_ACCESS_KEY;
        }
        keyword = keyword == null || keyword.isBlank() ? null : keyword.trim();
    }
}
