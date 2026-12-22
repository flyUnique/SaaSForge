package io.saasforge.messaging.port;

@FunctionalInterface
public interface MessageIdGenerator {

    String nextId();
}
