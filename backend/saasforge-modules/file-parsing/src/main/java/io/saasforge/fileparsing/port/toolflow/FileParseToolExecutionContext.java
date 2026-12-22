package io.saasforge.fileparsing.port.toolflow;

import java.util.Map;
import java.util.Objects;

/** Ports are supplied by the trusted invocation adapter, never by configuration or result JSON. */
public sealed interface FileParseToolExecutionContext permits FileParseToolExecutionContext.Pure, FileParseToolExecutionContext.Native {
    record Pure() implements FileParseToolExecutionContext { }
    final class Native implements FileParseToolExecutionContext {
        private final Map<Class<?>, ?> ports;
        private final Runnable fence;
        public Native(Map<Class<?>, ?> ports, Runnable fence) {
            this.ports = Map.copyOf(Objects.requireNonNull(ports)); this.fence = Objects.requireNonNull(fence);
            this.ports.forEach((type, value) -> { if (!type.isInstance(value)) throw new IllegalArgumentException("invalid typed tool port"); });
        }
        public void requireActive() { fence.run(); }
        public <T> T requirePort(Class<T> type) {
            fence.run();
            Object value = ports.get(Objects.requireNonNull(type));
            if (value == null) throw new IllegalStateException("tool port was not granted");
            return type.cast(value);
        }
    }
}
