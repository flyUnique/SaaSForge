package io.saasforge.notification.port;

import io.saasforge.security.SecurityContext;
import java.util.List;

/** Application bridge to the owning MQ capability; notification never reads MQ tables. */
public interface NotificationDeliveryTargetCatalog {
    record Target(String code, String name, String brokerType, String destinationLabel) { }
    record Options(String mode, boolean canSelectTarget, boolean defaultAvailable, String defaultState, Target defaultTarget,
            List<Target> items, long total, int pageNo, int pageSize, Target selectedTarget) {
        public Options {
            items = List.copyOf(items);
            if (!List.of("UNCONFIGURED", "AVAILABLE", "UNAVAILABLE").contains(defaultState)
                    || defaultAvailable != "AVAILABLE".equals(defaultState)) throw new IllegalArgumentException("invalid notification default state");
        }
    }
    static NotificationDeliveryTargetCatalog unavailable() {
        return new NotificationDeliveryTargetCatalog() {
            public Options options(SecurityContext context, String keyword, int pageNo, int pageSize) {
                throw new IllegalStateException("notification target catalog is unavailable");
            }
            public void requireSelection(SecurityContext context, String code) {
                if (code != null) throw new IllegalArgumentException("NOTIFICATION_MQ_SELECTION_UNAVAILABLE");
            }
        };
    }
    Options options(SecurityContext context, String keyword, int pageNo, int pageSize);
    default Options options(SecurityContext context, String keyword, int pageNo, int pageSize, String selectedCode) {
        return options(context, keyword, pageNo, pageSize);
    }
    void requireSelection(SecurityContext context, String code);
    /** Publication calls this after owning the native rule lock, inside its write transaction. */
    default void lockSelection(SecurityContext context, String code) { requireSelection(context, code); }
}
