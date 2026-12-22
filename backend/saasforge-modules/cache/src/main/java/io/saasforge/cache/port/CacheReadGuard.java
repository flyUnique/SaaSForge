package io.saasforge.cache.port;

public interface CacheReadGuard {
    boolean allowSharedCache();
    /** Opt-in for exact committed content only. Source work must remain on the transaction thread. */
    default boolean isReadOnlyTransaction() { return false; }
}
