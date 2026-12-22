package io.saasforge.cache.adapter.metadata;

import io.saasforge.common.crypto.Sha256Digests;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Cache values never contain a mutable native aggregate or lifecycle/authorization result. */
public record NativeMetadataBody(String referenceKey, Map<String, String> fields, String integrity) {
    public NativeMetadataBody {
        if (referenceKey == null || referenceKey.isBlank()) throw new IllegalArgumentException("Body reference required");
        Objects.requireNonNull(fields, "fields");
        if (fields.keySet().stream().anyMatch(Objects::isNull)) throw new IllegalArgumentException("Body field required");
        fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }

    /** Compute only for the exact authoritative source, never while decoding a transported envelope. */
    public static NativeMetadataBody fromSource(String referenceKey, Map<String, String> fields) {
        return new NativeMetadataBody(referenceKey, fields, integrityOf(referenceKey, fields));
    }

    boolean intact() {
        return integrity != null && integrity.equals(integrityOf(referenceKey, fields));
    }

    private static String integrityOf(String referenceKey, Map<String, String> fields) {
        var framed = new ArrayList<String>();
        framed.add("native-metadata-body-v2");
        framed.add(referenceKey);
        // Explicit column names, null tags and length-framed values give a deterministic map representation.
        new java.util.TreeMap<>(fields).forEach((column, value) -> {
            framed.add(column);
            framed.add(value == null ? "NULL" : "VALUE");
            if (value != null) framed.add(value);
        });
        return Sha256Digests.framed(framed.toArray(String[]::new));
    }
}
