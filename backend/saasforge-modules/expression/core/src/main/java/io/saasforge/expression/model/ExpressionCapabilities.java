package io.saasforge.expression.model;

import io.saasforge.expression.application.ExpressionDigestService;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record ExpressionCapabilities(Set<ExpectedResultType> supportedResultTypes,
        boolean deterministic, Set<ExpressionFunctionSignature> functions,
        ExpressionImplementationManifest implementation) {
    public ExpressionCapabilities {
        supportedResultTypes = Set.copyOf(Objects.requireNonNull(supportedResultTypes));
        functions = Set.copyOf(Objects.requireNonNull(functions));
        Objects.requireNonNull(implementation);
        if (supportedResultTypes.isEmpty() || functions.size() > 256
                || functions.stream().map(ExpressionFunctionSignature::name).distinct().count() != functions.size()) {
            throw new IllegalArgumentException("capabilities require actual result types and unique functions");
        }
    }

    public String digest() {
        var signatures = functions.stream().map(function -> Map.<String, Object>of(
                "name", function.name(), "resultType", function.resultType().name(), "pure", function.pure(),
                "parameters", function.parameters().stream().map(parameter -> Map.of(
                        "name", parameter.name(), "types", parameter.types().stream().map(Enum::name).sorted().toList(),
                        "elementTypes", parameter.elementTypes().stream().map(Enum::name).sorted().toList(),
                        "nullable", parameter.nullable(), "typeVariable", parameter.typeVariable() == null ? "" : parameter.typeVariable())).toList()))
                .sorted(java.util.Comparator.comparing(value -> (String) value.get("name"))).toList();
        return new ExpressionDigestService().sha256(Map.of("resultTypes", supportedResultTypes.stream().map(Enum::name).collect(java.util.stream.Collectors.toSet()),
                "deterministic", deterministic, "functions", signatures, "implementation", implementation.digest()));
    }
}
