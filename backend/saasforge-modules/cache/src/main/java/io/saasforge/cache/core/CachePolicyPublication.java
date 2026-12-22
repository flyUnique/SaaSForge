package io.saasforge.cache.core;

/** Technical pointers only; authoritative content remains in the metadata revision chain. */
public record CachePolicyPublication(Long id, CachePolicyScope scope, String sceneCode,
                                     Long draftRevisionId, Long publishedRevisionId, long versionNo) {
    public Long latestRevisionId() {
        return draftRevisionId == null ? publishedRevisionId : draftRevisionId;
    }
}
