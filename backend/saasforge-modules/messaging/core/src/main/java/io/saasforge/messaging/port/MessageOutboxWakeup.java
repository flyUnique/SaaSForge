package io.saasforge.messaging.port;

public interface MessageOutboxWakeup {

    void wake(Long outboxId);
}
