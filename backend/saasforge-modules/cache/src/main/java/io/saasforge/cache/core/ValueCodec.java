package io.saasforge.cache.core;

public interface ValueCodec<V> { byte[] encode(V value); V decode(byte[] bytes); }
