package io.saasforge.dataexchange.application.port;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Set;

public record SecretContext(Long dataSourceId, Long versionId, MetadataOwner owner) {
    public SecretContext {
        if (dataSourceId == null || dataSourceId <= 0 || versionId == null || versionId <= 0) {
            throw new IllegalArgumentException("Secret context resource and version IDs must be positive");
        }
        Objects.requireNonNull(owner, "owner").requireSupported(Set.of(MetadataScope.APP, MetadataScope.TENANT));
    }

    public byte[] aad() {
        String tenant = owner.tenantId() == null ? "null" : "\"" + owner.tenantId() + "\"";
        return ("{\"aadVersion\":2,\"appId\":\"" + owner.appId()
                + "\",\"dataSourceId\":\"" + dataSourceId + "\",\"metadataScope\":\"" + owner.scope().name()
                + "\",\"tenantId\":" + tenant + ",\"versionId\":\"" + versionId + "\"}")
                .getBytes(StandardCharsets.UTF_8);
    }
}
