package io.saasforge.cache.adapter.redis;

import io.saasforge.cache.core.CacheAddress;
import io.saasforge.cache.port.CacheInvalidationBus;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.api.listener.BaseStatusListener;
import org.redisson.client.codec.StringCodec;

/** Notifications are hints; a fresh subscription clears L1 after an interrupted connection. */
public final class RedisInvalidationBus implements CacheInvalidationBus {
    private final RTopic topic;
    private final int messageListener;
    private final int statusListener;
    public RedisInvalidationBus(RedissonClient redis, String environment, Runnable clearLocal) {
        topic = redis.getTopic("saasforge:cache:invalidate:" + CacheAddress.hash(environment), StringCodec.INSTANCE);
        statusListener = topic.addListener(new BaseStatusListener() {
            @Override public void onSubscribe(String channel) { clearLocal.run(); }
            @Override public void onUnsubscribe(String channel) { clearLocal.run(); }
        });
        messageListener = topic.addListener(String.class, (channel, message) -> {
            if (message.matches("[a-f0-9]{64}")) clearLocal.run();
        });
    }
    @Override public void publish(String keyDigest) {
        if (!keyDigest.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid invalidation digest");
        topic.publish(keyDigest);
    }
    @Override public void close() { topic.removeListener(messageListener, statusListener); }
}
