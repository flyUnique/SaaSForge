package io.saasforge.bi.application.common;

public final class BiRepositoryConflictException extends IllegalStateException {

    public BiRepositoryConflictException(String resource, Long resourceId, String step) {
        super("BI repository conflict: resource=" + resource
                + ", resourceId=" + resourceId + ", step=" + step);
    }
}
