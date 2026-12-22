package io.saasforge.workflow.core.graph;

import io.saasforge.common.json.JsonValues;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Locally checked, computed metadata. Only the separate release loader admits execution. */
public final class WorkflowDataContractSnapshot {
    private final VersionInput input;
    private final String contractVersion;
    private final WorkflowDataSchema schema;
    private final List<String> origins;

    WorkflowDataContractSnapshot(VersionInput input, WorkflowTemplateContentHasher hasher) {
        WorkflowDataContractSources.require(input); WorkflowDataContractSources.require(hasher);
        this.input = input;
        this.contractVersion = hasher.dataContractVersion(input);
        this.schema = new WorkflowDataSchema(input.contractKey(), contractVersion, input.shape().protection().classification(),
                input.shape().protection().exposable(), WorkflowValueShapeProjection.scalarFields(input.shape()));
        this.origins = List.copyOf(originIds(input.shape(), input.originSources(), input.derivation()));
    }

    public String contractKey() { return input.contractKey(); }
    public String contractVersion() { return contractVersion; }
    public WorkflowValueShape.ObjectShape shape() { return input.shape(); }
    public WorkflowDataSchema schema() { return schema; }
    public List<String> originFactIds() { return origins; }
    public WorkflowDataLimits limits() { return input.limits(); }
    public WorkflowDataContractDerivation derivation() { return input.derivation(); }
    VersionInput versionInput() { return input; }

    public record VersionInput(String authoringDigest, String contractKey, WorkflowValueShape.ObjectShape shape,
            WorkflowDataLimits limits, WorkflowDataContractSources.Catalog originSources,
            WorkflowDataContractDerivation derivation, Map<String, Object> directMappingSemantics) {
        public VersionInput {
            WorkflowDataContractSources.requireDigest(authoringDigest); WorkflowDataContractSlots.requireId(contractKey);
            WorkflowValueShape.requireContractRoot(shape); WorkflowDataContractSources.require(limits);
            WorkflowDataContractSources.require(originSources); WorkflowDataContractSources.require(derivation);
            if (derivation.kind() == WorkflowDataContractDerivation.Kind.NO_OUTPUT) throw WorkflowDataContractSources.invalid();
            if (derivation.kind() == WorkflowDataContractDerivation.Kind.MAPPING) {
                if (directMappingSemantics == null || directMappingSemantics.isEmpty()) throw WorkflowDataContractSources.invalid();
                new WorkflowDataContractSources.Budget().value(directMappingSemantics);
                WorkflowInputMappingRules.parseAuthorEntries(directMappingSemantics);
                directMappingSemantics = JsonValues.immutableJsonMap(directMappingSemantics, "Workflow direct mapping");
            } else if (directMappingSemantics != null) throw WorkflowDataContractSources.invalid();
            if (!originIds(shape, originSources, derivation).equals(originSources.sourceFacts().keySet())) throw WorkflowDataContractSources.invalid();
            new WorkflowDataContractSources.Budget().value(value(authoringDigest, contractKey, shape, limits,
                    originSources, derivation, directMappingSemantics, false));
        }

        public Map<String, Object> canonicalValue() {
            return value(authoringDigest, contractKey, shape, limits, originSources, derivation, directMappingSemantics, true);
        }
    }

    private static Set<String> originIds(WorkflowValueShape shape, WorkflowDataContractSources.Catalog sources,
            WorkflowDataContractDerivation derivation) {
        Set<String> found = new TreeSet<>(WorkflowDataContractSources.validateOrigins(shape, sources, false));
        found.addAll(derivation.sourceFactIds());
        return found;
    }

    private static Map<String, Object> value(String authoringDigest, String contractKey, WorkflowValueShape.ObjectShape shape,
            WorkflowDataLimits limits, WorkflowDataContractSources.Catalog sources, WorkflowDataContractDerivation derivation,
            Map<String, Object> mapping, boolean materialize) {
        Map<String, Object> result = new TreeMap<>();
        result.put("derivationVersion", "WORKFLOW_DATAFLOW_V1"); result.put("authoringDigest", authoringDigest);
        result.put("contractKey", contractKey);
        result.put("shape", materialize ? WorkflowValueShape.canonicalValue(shape) : shape);
        result.put("projection", WorkflowValueShapeProjection.scalarFields(shape).stream().map(WorkflowDataContractSnapshot::fieldValue).toList());
        result.put("limits", WorkflowDataContractSources.limitsValue(limits));
        result.put("originFacts", materialize ? sources.canonicalValue() : sources);
        Map<String, Object> operation = new TreeMap<>();
        operation.put("kind", derivation.kind().name()); operation.put("inputContractIds", derivation.inputContractIds());
        operation.put("sourceFactIds", derivation.sourceFactIds()); operation.put("mappingEdgeKey", derivation.mappingEdgeKey());
        operation.put("directMappingSemantics", mapping);
        result.put("derivation", WorkflowDataContractSources.sorted(operation));
        return WorkflowDataContractSources.sorted(result);
    }

    private static Map<String, Object> fieldValue(WorkflowDataField field) {
        Map<String, Object> value = new TreeMap<>();
        value.put("path", field.path()); value.put("type", field.type().name());
        value.put("elementType", field.elementType() == null ? null : field.elementType().name());
        value.put("required", field.required()); value.put("nullable", field.nullable());
        value.put("classification", field.classification().name()); value.put("exposable", field.exposable()); value.put("writable", field.writable());
        return WorkflowDataContractSources.sorted(value);
    }
}
