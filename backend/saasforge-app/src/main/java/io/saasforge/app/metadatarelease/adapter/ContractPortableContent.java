package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.common.json.JsonValues;
import io.saasforge.contract.domain.ContractSignerDefinition;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractTemplateDefinition;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingValue;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Complete portable contract content. Native identities and validation/publication facts stay in their owning environment. */
public record ContractPortableContent(String templateCode, String templateName, String bizScene, String description,
        String versionName, DocumentReference document, Map<String, Object> variableSchema,
        List<ContractSignerDefinition> signerSchema, List<ContractSignFieldDefinition> signFieldSchema,
        Map<String, Object> sampleData, String changeSummary, ContractTemplateDefinition.Policy policy, Options options) {
    public record DocumentReference(ArtifactRef reference, String mappingCode) {
        public DocumentReference {
            Objects.requireNonNull(reference);
            if (!"DOCUMENT_TEMPLATE".equals(reference.key().resourceType()) || !"APP".equals(reference.key().metadataScope())
                    || mappingCode == null || mappingCode.isBlank()) throw invalid();
        }
    }
    public record Option(String logicalKey, boolean defaultOption) {
        public Option { if (logicalKey == null || !logicalKey.matches("signing\\.(entity|signer|seal)\\.[0-9]+")) throw invalid(); }
    }
    public record Options(List<Option> entities, List<Option> signers, List<Option> seals) {
        public Options {
            entities = List.copyOf(entities); signers = List.copyOf(signers); seals = List.copyOf(seals);
            requireSlots("entity", entities); requireSlots("signer", signers); requireSlots("seal", seals);
            var keys = java.util.stream.Stream.of(entities, signers, seals).flatMap(List::stream).map(Option::logicalKey).toList();
            if (keys.stream().distinct().count() != keys.size()) throw invalid();
        }
    }
    public ContractPortableContent {
        Objects.requireNonNull(document); Objects.requireNonNull(options);
        variableSchema = JsonValues.immutableJsonMap(variableSchema, "contract variable schema");
        sampleData = JsonValues.immutableJsonMap(sampleData, "contract sample data");
        signerSchema = List.copyOf(signerSchema); signFieldSchema = List.copyOf(signFieldSchema);
    }
    public static ContractPortableContent from(ContractTemplateDefinition definition, ArtifactRef document, String mappingCode) {
        return new ContractPortableContent(definition.templateCode(), definition.templateName(), definition.bizScene(), definition.description(),
                definition.versionName(), new DocumentReference(document, mappingCode), definition.variableSchema(), definition.signerSchema(),
                definition.signFieldSchema(), definition.sampleData(), definition.changeSummary(), definition.policy(),
                new Options(options("entity", definition.options().entities()), options("signer", definition.options().signers()), options("seal", definition.options().seals())));
    }
    public ContractTemplateDefinition toDefinition(Long targetAppId, Long templateId, Long revisionId, Long mappingId, Map<String, BindingValue> bindings) {
        return new ContractTemplateDefinition(templateCode, templateName, bizScene, description, versionName,
                new ContractTemplateDefinition.DocumentPin(targetAppId, templateId, revisionId, mappingId), variableSchema, signerSchema, signFieldSchema,
                sampleData, changeSummary, policy, new ContractTemplateDefinition.TargetOptions(
                resolve(options.entities(), BindingValue.Kind.SIGNING_ENTITY, bindings), resolve(options.signers(), BindingValue.Kind.SIGNING_SIGNER, bindings),
                resolve(options.seals(), BindingValue.Kind.SIGNING_SEAL, bindings)));
    }
    private static void requireSlots(String category, List<Option> values) {
        for (int index = 0; index < values.size(); index++) {
            if (!values.get(index).logicalKey().equals("signing." + category + "." + index)) throw invalid();
        }
    }
    private static List<Option> options(String category, List<ContractTemplateDefinition.TargetOption> values) {
        return java.util.stream.IntStream.range(0, values.size()).mapToObj(index -> new Option("signing." + category + "." + index, values.get(index).defaultOption())).toList();
    }
    private static List<ContractTemplateDefinition.TargetOption> resolve(List<Option> options, BindingValue.Kind kind, Map<String, BindingValue> bindings) {
        return options.stream().map(option -> {
            if (!(bindings.get(option.logicalKey()) instanceof BindingValue.SigningReference selected) || selected.kind() != kind) throw invalid();
            return new ContractTemplateDefinition.TargetOption(selected.resourceId(), option.defaultOption());
        }).toList();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("CONTRACT_PORTABLE_CONTENT_INVALID"); }
}
