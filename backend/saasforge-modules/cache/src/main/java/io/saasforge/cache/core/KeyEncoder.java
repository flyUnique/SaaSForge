package io.saasforge.cache.core;

public interface KeyEncoder<K> { String encode(K key); }
