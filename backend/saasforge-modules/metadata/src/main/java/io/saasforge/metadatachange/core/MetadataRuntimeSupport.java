package io.saasforge.metadatachange.core;

import io.saasforge.metadata.MetadataScope;

import java.util.Objects;
import java.util.Set;

/** History display is independent of execution selection and resource ownership. */
public record MetadataRuntimeSupport(Selector selector,Set<MetadataScope> scopes,String nativeAuthority,
        boolean genericFollowSupported,boolean genericFixedSupported,String reason,String routeResourceType) {
    public enum Selector { ROUTE,NATIVE_ALIAS,NATIVE_CHANNEL,EXPLICIT_REVISION,NON_EXECUTABLE }
    public MetadataRuntimeSupport {
        Objects.requireNonNull(selector);scopes=Set.copyOf(scopes);
        if(scopes.isEmpty() || nativeAuthority==null || nativeAuthority.isBlank()) throw new IllegalArgumentException("Explicit native runtime authority is required");
        if(selector==Selector.ROUTE) {
            if(!genericFollowSupported || routeResourceType==null || reason!=null) throw new IllegalArgumentException("Route capability must have a real registered authority");
        } else if(genericFollowSupported || genericFixedSupported || routeResourceType!=null || reason==null || reason.isBlank()) throw new IllegalArgumentException("Unsupported generic routing requires a precise reason");
    }
}
