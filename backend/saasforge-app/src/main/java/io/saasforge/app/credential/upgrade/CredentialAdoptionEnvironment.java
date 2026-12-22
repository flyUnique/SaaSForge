package io.saasforge.app.credential.upgrade;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/** Complete immutable predecessor input, retaining enumeration needed by Spring Boot relaxed binding. */
final class CredentialAdoptionEnvironment implements Function<String, String> {
    private final Map<String, String> values;

    CredentialAdoptionEnvironment(Map<String, String> values) {
        this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    Map<String, String> values() {
        return values;
    }

    @Override
    public String apply(String name) {
        return values.get(name);
    }
}
