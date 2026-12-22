package io.saasforge.sandbox.provider;

public record SandboxTraceParent(String value) {

    public SandboxTraceParent {
        if (value == null || !value.matches("^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$")) {
            throw new IllegalArgumentException("traceparent must be a canonical W3C version 00 value");
        }
    }
}
