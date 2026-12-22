package io.saasforge.notification.port;

/** Runtime recipient routing and an explicitly selected native group account are distinct contracts. */
public enum MessageProviderRoutingMode {
    RUNTIME_GROUP,
    GROUP_ACCOUNT
}
