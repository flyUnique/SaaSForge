package io.saasforge.metadata.installation;

/** Owned modules select their real concurrency contract; version ordinals are not row counters. */
public sealed interface NativeMetadataRevision permits NativeMetadataRevision.Counter, NativeMetadataRevision.StateDigest {
    record Counter(long value) implements NativeMetadataRevision {
        public Counter {
            if (value < 0) throw new IllegalArgumentException("Native revision counter must not be negative");
        }
    }

    record StateDigest(String value) implements NativeMetadataRevision {
        public StateDigest {
            if (value == null || !value.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Native state revision must be a SHA-256 digest");
        }
    }
}
