package io.saasforge.messaging.core;

import java.util.Objects;

final class MessageErrorSummary {

    private static final int MAX_LENGTH = 128;

    private MessageErrorSummary() {
    }

    static String from(RuntimeException exception) {
        String className = Objects.requireNonNull(exception, "exception must not be null").getClass().getSimpleName();
        if (className.isBlank()) {
            className = RuntimeException.class.getSimpleName();
        }
        return className.length() <= MAX_LENGTH ? className : className.substring(0, MAX_LENGTH);
    }
}
