package io.saasforge.cache.adapter.persistence.mybatis;

public record CachePolicyScopeRevisionEntity(String metadataScope, Long appId, long revision) { }
