package io.saasforge.sandbox.opensandbox;

import java.util.Locale;

public enum OpenSandboxControlAuthMode {
    NONE,
    API_KEY;

    static OpenSandboxControlAuthMode parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("OpenSandbox route is missing authMode");
        }
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("authMode must be NONE or API_KEY", exception);
        }
    }
}
