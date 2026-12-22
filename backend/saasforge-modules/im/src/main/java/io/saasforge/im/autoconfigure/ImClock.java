package io.saasforge.im.autoconfigure;

import java.time.Clock;

/** Module-local time dependency, avoids creating an extra unqualified application Clock bean. */
public record ImClock(Clock clock) {
    public ImClock { java.util.Objects.requireNonNull(clock); }
}
