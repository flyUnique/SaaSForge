package io.saasforge.cache.core;

import java.util.concurrent.atomic.AtomicReference;

public final class AtomicCachePolicySnapshotStore implements CachePolicySnapshotStore {
    public record State(CachePolicySnapshot snapshot, boolean unsafe, String failureCode) { }
    private final AtomicReference<State> state = new AtomicReference<>(new State(CachePolicySnapshot.empty(), false, "NOT_INITIALIZED"));
    @Override public CachePolicySnapshot snapshot() { return state.get().snapshot(); }
    @Override public boolean unsafe() { return state.get().unsafe(); }
    public State state() { return state.get(); }
    public void install(CachePolicySnapshot snapshot) { state.set(new State(snapshot, false, null)); }
    public void fail(String code, boolean unsafe) { state.updateAndGet(old -> new State(old.snapshot(), old.unsafe() || unsafe, code)); }
}
