package io.saasforge.bi.application.common;

/**
 * Signals cache infrastructure failure only. Cache adapters must propagate loader and
 * Dataset business exceptions unchanged rather than wrapping them in this type.
 */
public final class BiCacheException extends RuntimeException {

    public BiCacheException(String message) {
        super(message);
    }

    public BiCacheException(String message, Throwable cause) {
        super(message, cause);
    }
}
