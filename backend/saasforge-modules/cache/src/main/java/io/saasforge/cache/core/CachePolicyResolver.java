package io.saasforge.cache.core;

public interface CachePolicyResolver { ResolvedCachePolicy resolve(String sceneCode, CacheDataScope scope); }
