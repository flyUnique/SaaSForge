package io.saasforge.cache.adapter.redis;

import io.saasforge.cache.core.CacheAddress;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.api.listener.BaseStatusListener;
import org.redisson.client.codec.StringCodec;

public final class RedisCachePolicyChangeSubscriber implements AutoCloseable {
    private final RTopic topic;
    private final int messageListener;
    private final int statusListener;
    public RedisCachePolicyChangeSubscriber(RedissonClient client, String environment, Runnable refresh) {
        topic = client.getTopic("saasforge:cache:policy:" + CacheAddress.hash(environment), StringCodec.INSTANCE);
        statusListener = topic.addListener(new BaseStatusListener() {
            @Override public void onSubscribe(String channel) { refresh.run(); }
        });
        messageListener = topic.addListener(String.class, (channel, message) -> { if ("refresh".equals(message)) refresh.run(); });
    }
    public void publish() { topic.publish("refresh"); }
    @Override public void close() { topic.removeListener(messageListener, statusListener); }
}
