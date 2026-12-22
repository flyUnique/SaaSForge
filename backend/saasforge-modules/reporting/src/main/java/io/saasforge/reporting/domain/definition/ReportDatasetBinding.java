package io.saasforge.reporting.domain.definition;

import io.saasforge.reporting.domain.formula.ReportExpression;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record ReportDatasetBinding(String datasetKey, Long datasetVersionId,
                                   Map<String, ReportExpression> parameterBindings, List<String> selectedFields,
                                   List<ReportDatasetOrder> orderBy, Set<String> uniqueLookupFields, int maximumRows) {
    public ReportDatasetBinding {
        ReportDefinitionContract.requireKey(datasetKey, "datasetKey");
        if (datasetVersionId == null) throw new IllegalArgumentException("datasetVersionId is required");
        if (datasetVersionId <= 0) throw new IllegalArgumentException("dataset reference ID must be positive");
        parameterBindings = immutableMap(parameterBindings, "parameter binding");
        selectedFields = List.copyOf(Objects.requireNonNull(selectedFields, "selectedFields"));
        selectedFields.forEach(field -> ReportDefinitionContract.requireKey(field, "selectedFields item"));
        orderBy = List.copyOf(Objects.requireNonNull(orderBy, "orderBy"));
        uniqueLookupFields = Collections.unmodifiableSet(new LinkedHashSet<>(Objects.requireNonNull(uniqueLookupFields, "uniqueLookupFields")));
        uniqueLookupFields.forEach(field -> ReportDefinitionContract.requireKey(field, "uniqueLookupFields item"));
        if (maximumRows <= 0) throw new IllegalArgumentException("maximumRows must be positive");
    }
    private static Map<String, ReportExpression> immutableMap(Map<String, ReportExpression> value, String field) {
        Objects.requireNonNull(value, field);
        LinkedHashMap<String, ReportExpression> copy = new LinkedHashMap<>();
        value.forEach((key, expression) -> { ReportDefinitionContract.requireKey(key, field + " key"); copy.put(key, Objects.requireNonNull(expression, field)); });
        return Collections.unmodifiableMap(copy);
    }
}
