package io.saasforge.cache.port;

import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyRecord;
import io.saasforge.security.SecurityContext;

/** Explicit GLOBAL default restoration; absence must resolve to a registered, valid native default. */
public interface CachePolicyGlobalDefaultPort {
    CachePolicy requireLegalDefault(SecurityContext original, String scene);
    void restoreDefault(SecurityContext original, String scene, CachePolicyRecord expectedRuntime);
}
