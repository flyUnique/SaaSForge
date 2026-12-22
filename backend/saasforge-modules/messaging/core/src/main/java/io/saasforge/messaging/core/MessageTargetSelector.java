package io.saasforge.messaging.core;

import io.saasforge.messaging.core.config.MessagingConfigValues;
import io.saasforge.security.SecurityContext;
import java.util.Objects;

/** Java admission contract. Public APIs accept only a logical code and supply trusted authority themselves. */
public sealed interface MessageTargetSelector {
    static MessageTargetSelector defaultTarget() { return new DefaultTarget(); }
    static MessageTargetSelector named(String code, SecurityContext authority) { return new NamedTarget(code,authority); }
    static MessageTargetSelector admitted(MessageTargetReference reference) { return new AdmittedTarget(reference); }
    static MessageTargetSelector systemGlobal(String code) { return new SystemGlobalTarget(code); }

    record DefaultTarget() implements MessageTargetSelector { }
    record NamedTarget(String code, SecurityContext authority) implements MessageTargetSelector {
        public NamedTarget { code=MessagingConfigValues.code(code); Objects.requireNonNull(authority,"trusted selection authority required"); }
    }
    record ConfiguredTarget(String code, io.saasforge.messaging.port.config.ConfiguredMessageTargetAuthority authority) implements MessageTargetSelector {
        public ConfiguredTarget { code = MessagingConfigValues.code(code); Objects.requireNonNull(authority, "configured source authority required"); }
    }
    record AdmittedTarget(MessageTargetReference reference) implements MessageTargetSelector {
        public AdmittedTarget { Objects.requireNonNull(reference,"accepted target reference required"); }
    }
    record SystemGlobalTarget(String code) implements MessageTargetSelector {
        public SystemGlobalTarget { code=MessagingConfigValues.code(code); }
    }
}
