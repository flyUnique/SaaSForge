package io.saasforge.reporting.domain.formula;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Immutable overlays share the execution's bindings without copying every global cell for each row cell. */
final class ReportScalarBindings extends AbstractMap<String, ReportScalar> {

    private final Map<String, ReportScalar> parent;
    private final Map<String, ReportScalar> overrides;

    private ReportScalarBindings(Map<String, ReportScalar> parent, Map<String, ReportScalar> overrides) {
        this.parent = immutable(parent);
        this.overrides = Map.copyOf(overrides);
    }

    static Map<String, ReportScalar> immutable(Map<String, ReportScalar> values) {
        Objects.requireNonNull(values, "bindings");
        return values instanceof ReportScalarBindings ? values : Map.copyOf(values);
    }

    static Map<String, ReportScalar> overlay(Map<String, ReportScalar> parent, Map<String, ReportScalar> overrides) {
        return overrides.isEmpty() ? immutable(parent) : new ReportScalarBindings(parent, overrides);
    }

    @Override
    public ReportScalar get(Object key) {
        Map<String, ReportScalar> current = this;
        while (current instanceof ReportScalarBindings bindings) {
            ReportScalar value = bindings.overrides.get(key);
            if (value != null) {
                return value;
            }
            current = bindings.parent;
        }
        return current.get(key);
    }

    @Override
    public boolean containsKey(Object key) {
        return get(key) != null;
    }

    @Override
    public Set<Entry<String, ReportScalar>> entrySet() {
        List<Map<String, ReportScalar>> layers = new ArrayList<>();
        Map<String, ReportScalar> current = this;
        while (current instanceof ReportScalarBindings bindings) {
            layers.add(bindings.overrides);
            current = bindings.parent;
        }
        LinkedHashMap<String, ReportScalar> flattened = new LinkedHashMap<>(current);
        for (int index = layers.size() - 1; index >= 0; index--) {
            flattened.putAll(layers.get(index));
        }
        return Collections.unmodifiableMap(flattened).entrySet();
    }
}
