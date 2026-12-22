package io.saasforge.cache.core;

public record CachePolicySaveResult(CachePolicyScope scope, String sceneCode, Long policyId, long policyVersion,
                                    long savedRevision, Long metadataRevisionId) { }
