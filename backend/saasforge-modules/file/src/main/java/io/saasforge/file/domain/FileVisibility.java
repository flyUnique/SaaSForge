package io.saasforge.file.domain;

public enum FileVisibility {
    PUBLIC,
    INTERNAL,
    CUSTOMER,
    EXTERNAL,
    COMPLIANCE,
    /** Content and metadata are exposed only through the owning capability's authorized API. */
    OWNER_API
}
