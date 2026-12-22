package io.saasforge.metadata.installation;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;

public record NativeMetadataOwner(MetadataScope scope, @JsonSerialize(using = ToStringSerializer.class) Long appId,
                                  @JsonSerialize(using = ToStringSerializer.class) Long tenantId) {
    public NativeMetadataOwner {
        new MetadataOwner(scope, appId, tenantId);
    }

    public MetadataOwner asMetadataOwner() {
        return new MetadataOwner(scope, appId, tenantId);
    }
}
