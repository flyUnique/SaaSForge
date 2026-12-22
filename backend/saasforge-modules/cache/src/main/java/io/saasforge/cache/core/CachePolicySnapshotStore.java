package io.saasforge.cache.core;

public interface CachePolicySnapshotStore {
    CachePolicySnapshot snapshot();
    boolean unsafe();
}
