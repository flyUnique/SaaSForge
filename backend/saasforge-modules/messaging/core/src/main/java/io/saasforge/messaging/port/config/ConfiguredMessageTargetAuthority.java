package io.saasforge.messaging.port.config;

import io.saasforge.messaging.core.MessagePublishCommand;

/** Application-owned proof of a persisted, configured source; never supplied by a public request. */
@FunctionalInterface
public interface ConfiguredMessageTargetAuthority {
    void requireUse(MessagePublishCommand command, String code);
}
