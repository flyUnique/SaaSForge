package io.saasforge.reporting.domain.formula;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class ReportFunctionRegistry {
    private final Map<String, ReportFunction> functionsByKey;

    public ReportFunctionRegistry(Collection<? extends ReportFunction> functions) {
        Objects.requireNonNull(functions, "functions");
        TreeMap<String, ReportFunction> registered = new TreeMap<>();
        for (ReportFunction function : functions) {
            validate(function);
            if (registered.putIfAbsent(function.functionKey(), function) != null) {
                throw new IllegalArgumentException("duplicate function key: " + function.functionKey());
            }
        }
        functionsByKey = Collections.unmodifiableMap(registered);
    }

    public Map<String, ReportFunction> functionsByKey() {
        return functionsByKey;
    }

    public ReportFunction require(String functionKey) {
        ReportFunction function = functionsByKey.get(functionKey);
        if (function == null) {
            throw new ReportFormulaException("unknown function: " + functionKey);
        }
        return function;
    }

    private static void validate(ReportFunction function) {
        Objects.requireNonNull(function, "function");
        if (function.functionKey() == null || !function.functionKey().matches("[A-Z][A-Z0-9_]{0,63}")) {
            throw new IllegalArgumentException("invalid function key");
        }
        if (function.version() == null || function.version().isBlank()) {
            throw new IllegalArgumentException("function version must not be blank");
        }
        if (function.contentDigest() == null || !function.contentDigest().matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("function content digest must be a SHA-256 hex digest");
        }
        if (!function.deterministic()) {
            throw new IllegalArgumentException("report functions must be deterministic");
        }
        Objects.requireNonNull(function.kind(), "function kind");
        Objects.requireNonNull(function.signature(), "function signature");
        Objects.requireNonNull(function.allowedScopes(), "function allowedScopes");
    }
}
