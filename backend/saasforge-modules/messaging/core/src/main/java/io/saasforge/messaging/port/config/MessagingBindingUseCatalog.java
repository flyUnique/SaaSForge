package io.saasforge.messaging.port.config;

import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.security.SecurityContext;
import java.util.Optional;

/** Minimal usable APP targets. No credentials, connection details or management read permission. */
public interface MessagingBindingUseCatalog {
    record Target(String code, String name, String brokerType, String destinationLabel) { }
    enum DefaultState { UNCONFIGURED, AVAILABLE, UNAVAILABLE }
    record DefaultSelection(DefaultState state, String code, Target target) {
        public DefaultSelection {
            java.util.Objects.requireNonNull(state, "default state required");
            if (state == DefaultState.UNCONFIGURED) {
                if (code != null || target != null) throw new IllegalArgumentException("unconfigured default has no target");
            } else {
                code = io.saasforge.messaging.core.config.MessagingConfigValues.code(code);
                if ((state == DefaultState.AVAILABLE) != (target != null)
                        || target != null && !code.equals(target.code())) throw new IllegalArgumentException("invalid default selection");
            }
        }
    }
    MessagingPage<Target> page(SecurityContext context, String channel, String keyword, int pageNo, int pageSize);
    Optional<Target> find(SecurityContext context, String channel, String code);
    Optional<Target> defaultTarget(Long appId, String channel);
    DefaultSelection defaultSelection(Long appId, String channel);
    DefaultSelection lockDefaultSelection(Long appId, String channel);
}
