package io.saasforge.bi.application.dataset;

import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.dataset.DatasetParameterBindingType;
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.bi.domain.version.BiValidationResult;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class BiDatasetValidator {

    private static final int MAX_ISSUES = 100;

    private final BiDatasetSchemaContract schemaContract;
    private final Clock clock;

    public BiDatasetValidator(BiDatasetSchemaContract schemaContract, Clock clock) {
        this.schemaContract = Objects.requireNonNull(schemaContract, "schemaContract");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public BiValidationResult validate(BiDatasetVersion version, BiPublishedQuery query) {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(query, "query");
        Issues issues = new Issues();

        if (!version.snapshotsMatch(query)
                || !version.contentDigest().equals(version.recalculateContentDigest())) {
            issues.add("BI_DEPENDENCY_CHANGED",
                    "The governed Query dependency changed", "query");
        }
        if (version.maxRows() <= 0 || version.maxRows() > query.maxRows()
                || version.queryTimeoutSeconds() <= 0
                || version.queryTimeoutSeconds() > query.queryTimeoutSeconds()
                || version.cacheTtlSeconds() < 60 || version.cacheTtlSeconds() > 300) {
            issues.add("BI_DATASET_LIMIT_INVALID",
                    "Dataset execution limits are invalid", "limits");
        }

        BiDatasetSchemaContract.ValidatedSchemas schemas = parseSchemas(version, issues);
        if (schemas != null) {
            validateBindings(version.parameterBindings(), schemas.parameters(), issues);
        }
        return new BiValidationResult(
                issues.values().isEmpty(), version.contentDigest(), issues.values(), clock.instant());
    }

    public List<BiValidationIssue> validateParameterBindings(
            String parameterSchema,
            String outputSchema,
            List<DatasetParameterBinding> bindings
    ) {
        Issues issues = new Issues();
        try {
            var schemas = schemaContract.validate(parameterSchema, outputSchema);
            validateBindings(bindings, schemas.parameters(), issues);
        } catch (IllegalArgumentException exception) {
            issues.add("BI_DATASET_SCHEMA_INVALID", "The governed Dataset Schema is invalid", "schema");
        }
        return issues.values();
    }

    private BiDatasetSchemaContract.ValidatedSchemas parseSchemas(
            BiDatasetVersion version,
            Issues issues
    ) {
        try {
            return schemaContract.validate(
                    version.parameterSchemaSnapshot(), version.outputSchemaSnapshot());
        } catch (RuntimeException exception) {
            issues.add("BI_DATASET_SCHEMA_INVALID",
                    "The governed Dataset Schema is invalid", "schema");
            return null;
        }
    }

    private void validateBindings(
            List<DatasetParameterBinding> bindings,
            Map<String, BiDatasetSchemaContract.ParameterDefinition> definitions,
            Issues issues
    ) {
        Map<String, Integer> counts = new HashMap<>();
        for (DatasetParameterBinding binding : bindings) {
            counts.merge(binding.parameterName(), 1, Integer::sum);
        }
        counts.forEach((name, count) -> {
            if (count > 1) {
                issues.add("BI_DATASET_PARAMETER_DUPLICATE",
                        "A Dataset parameter binding is duplicated", name);
            }
        });

        for (Map.Entry<String, BiDatasetSchemaContract.ParameterDefinition> entry
                : definitions.entrySet()) {
            String name = entry.getKey();
            if (!name.startsWith("__") && entry.getValue().required()
                    && counts.getOrDefault(name, 0) == 0) {
                issues.add("BI_DATASET_PARAMETER_MISSING",
                        "A required Dataset parameter binding is missing", name);
            }
        }

        for (DatasetParameterBinding binding : bindings) {
            BiDatasetSchemaContract.ParameterDefinition definition =
                    definitions.get(binding.parameterName());
            if (definition == null || binding.parameterName().startsWith("__")) {
                issues.add("BI_DATASET_PARAMETER_UNDECLARED",
                        "A Dataset parameter binding is not declared", binding.parameterName());
                continue;
            }
            if (binding.required() != definition.required()) {
                issues.add("BI_DATASET_PARAMETER_TYPE_MISMATCH",
                        "Dataset parameter required metadata does not match",
                        binding.parameterName());
            }
            if (binding.bindingType() == DatasetParameterBindingType.FIXED) {
                if (!schemaContract.compatible(binding.fixedValue(), definition)) {
                    issues.add("BI_DATASET_PARAMETER_TYPE_MISMATCH",
                            "A fixed Dataset parameter has an incompatible type",
                            binding.parameterName());
                }
            } else if (binding.defaultValue() != null
                    && !schemaContract.compatible(binding.defaultValue(), definition)) {
                issues.add("BI_DATASET_PARAMETER_TYPE_MISMATCH",
                        "A Dataset filter default has an incompatible type",
                        binding.parameterName());
            }
        }
    }

    private static final class Issues {

        private final List<BiValidationIssue> values = new ArrayList<>();

        void add(String code, String message, String path) {
            if (values.size() < MAX_ISSUES) {
                values.add(new BiValidationIssue(code, message, path));
            }
        }

        List<BiValidationIssue> values() {
            return List.copyOf(values);
        }
    }
}
