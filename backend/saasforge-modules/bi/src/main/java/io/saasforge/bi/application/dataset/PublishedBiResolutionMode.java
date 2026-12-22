package io.saasforge.bi.application.dataset;

public enum PublishedBiResolutionMode {
    INSPECT(false, false, true),
    LOCK_FOR_PUBLICATION(false, true, true),
    INSPECT_PINNED(true, false, true),
    LOCK_PINNED_FOR_PUBLICATION(true, true, true),
    INSPECT_CONTENT(false, false, false),
    LOCK_CONTENT_FOR_PUBLICATION(false, true, false),
    INSPECT_PINNED_CONTENT(true, false, false),
    LOCK_PINNED_CONTENT_FOR_PUBLICATION(true, true, false);

    private final boolean pinned;
    private final boolean locking;
    private final boolean executable;

    PublishedBiResolutionMode(boolean pinned, boolean locking, boolean executable) {
        this.pinned = pinned;
        this.locking = locking;
        this.executable = executable;
    }

    public boolean executable() { return executable; }
    public boolean pinned() { return pinned; }
    public boolean locking() { return locking; }
}
