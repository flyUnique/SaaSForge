package io.saasforge.cache.port;

public interface CacheInvalidationBus extends AutoCloseable {
    void publish(String keyDigest);
    @Override void close();
}
