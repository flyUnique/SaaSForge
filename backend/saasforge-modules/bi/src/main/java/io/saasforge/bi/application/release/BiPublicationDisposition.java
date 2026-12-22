package io.saasforge.bi.application.release;

/** CURRENT changes the resource head; PINNED creates an exact immutable version for consumers. */
public enum BiPublicationDisposition {
    CURRENT,
    PINNED
}
