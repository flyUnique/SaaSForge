package io.saasforge.cache.adapter.redis;

import io.saasforge.cache.core.CacheAddress;

public final class RedisCacheKeyCodec {
    private RedisCacheKeyCodec() { }
    public static String generation(CacheAddress address) { return "saasforge:cache:{" + address.digest() + "}:generation"; }
    public static String data(CacheAddress address) { return "saasforge:cache:{" + address.digest() + "}:data"; }
}
