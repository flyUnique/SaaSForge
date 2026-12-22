package io.saasforge.contract.domain;

import io.saasforge.esign.domain.EsignSignMode;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Complete intended native content. Identity values require qualification by the owning application service. */
public record ContractTemplateDefinition(String templateCode, String templateName, String bizScene, String description, String versionName,
        DocumentPin document, Map<String, Object> variableSchema, List<ContractSignerDefinition> signerSchema,
        List<ContractSignFieldDefinition> signFieldSchema, Map<String, Object> sampleData, String changeSummary, Policy policy, TargetOptions options) {
    public record DocumentPin(Long appId, Long templateId, Long revisionId, Long mappingId) {
        public DocumentPin {
            appId = positive(appId, "document App"); templateId = positive(templateId, "document template");
            revisionId = positive(revisionId, "document revision"); mappingId = positive(mappingId, "document mapping");
        }
    }
    public record Policy(EsignSignMode signMode, int signDeadlineDays, boolean allowRuntimeSelection) {
        public Policy { Objects.requireNonNull(signMode); if (signDeadlineDays <= 0) throw invalid(); }
    }
    public record TargetOption(Long referenceId, boolean defaultOption) {
        public TargetOption { referenceId = positive(referenceId, "target signing reference"); }
    }
    public record TargetOptions(List<TargetOption> entities, List<TargetOption> signers, List<TargetOption> seals) {
        public TargetOptions {
            entities = uniqueOptions(entities); signers = uniqueOptions(signers); seals = uniqueOptions(seals);
        }
    }
    public record NativeIdentities(Long appId, Long templateId, Long versionId, int businessVersion, Long policyId,
            List<Long> entityOptionIds, List<Long> signerOptionIds, List<Long> sealOptionIds) {
        public NativeIdentities {
            appId = positive(appId, "native App"); templateId = positive(templateId, "native template"); versionId = positive(versionId, "native version");
            if (businessVersion <= 0) throw invalid(); if (policyId != null) positive(policyId, "native policy");
            entityOptionIds = List.copyOf(entityOptionIds); signerOptionIds = List.copyOf(signerOptionIds); sealOptionIds = List.copyOf(sealOptionIds);
            var unique = new HashSet<Long>(); unique.add(templateId); if (!unique.add(versionId)) throw invalid();
            if (policyId != null && !unique.add(policyId)) throw invalid();
            for (var ids : List.of(entityOptionIds, signerOptionIds, sealOptionIds)) for (var id : ids)
                if (!unique.add(positive(id, "native option"))) throw invalid();
        }
    }
    public ContractTemplateDefinition {
        templateCode = ContractTemplate.normalizeCode(templateCode); templateName = ContractSigningDomainSupport.requireText(templateName, "templateName");
        bizScene = ContractSigningDomainSupport.requireText(bizScene, "bizScene"); description = ContractSigningDomainSupport.optionalText(description);
        versionName = ContractSigningDomainSupport.optionalText(versionName); changeSummary = ContractSigningDomainSupport.optionalText(changeSummary);
        Objects.requireNonNull(document); Objects.requireNonNull(options);
        variableSchema = ContractSigningDomainSupport.immutableSnapshot(Objects.requireNonNull(variableSchema));
        sampleData = ContractSigningDomainSupport.immutableSnapshot(Objects.requireNonNull(sampleData));
        signerSchema = List.copyOf(Objects.requireNonNull(signerSchema)); signFieldSchema = List.copyOf(Objects.requireNonNull(signFieldSchema));
        var signers = new HashSet<String>(); for (var signer : signerSchema) if (!signers.add(signer.signerKey())) throw invalid();
        var fields = new HashSet<String>(); for (var field : signFieldSchema)
            if (!fields.add(field.fieldKey()) || !signers.contains(field.signerKey())) throw invalid();
    }
    /** Authored content captured only at a genuine native publication action. */
    public static ContractTemplateDefinition from(ContractTemplate template, ContractTemplateVersion version) {
        Objects.requireNonNull(template); Objects.requireNonNull(version);
        if (!template.appId().equals(version.appId()) || !template.id().equals(version.templateId())) throw invalid();
        var policy = version.signingPolicy(); var options = version.signingOptions();
        return new ContractTemplateDefinition(template.templateCode(), template.templateName(), template.bizScene(), template.description(),
                version.versionName(), new DocumentPin(version.appId(), version.documentTemplateId(), version.documentRevisionId(), version.documentMappingId()),
                version.variableSchema(), version.signerSchema(), version.signFieldSchema(), version.sampleData(), version.changeSummary(),
                policy == null ? null : new Policy(policy.signMode(), policy.signDeadlineDays(), policy.allowRuntimeSelection()),
                new TargetOptions(options.entities().stream().map(option -> new TargetOption(option.signingEntityId(), option.defaultOption())).toList(),
                        options.signers().stream().map(option -> new TargetOption(option.signingAuthorizationId(), option.defaultOption())).toList(),
                        options.seals().stream().map(option -> new TargetOption(option.sealProfileId(), option.defaultOption())).toList()));
    }
    /** Neither validation status nor any source preview/publication/audit evidence is copied. */
    public ContractTemplateVersion withNativeIdentities(NativeIdentities ids, Long actorId, Instant at) {
        Objects.requireNonNull(ids); positive(actorId, "trusted native actor"); Objects.requireNonNull(at);
        if (!document.appId().equals(ids.appId()) || (policy == null) != (ids.policyId() == null)
                || options.entities().size() != ids.entityOptionIds().size() || options.signers().size() != ids.signerOptionIds().size()
                || options.seals().size() != ids.sealOptionIds().size()) throw invalid();
        var nativePolicy = policy == null ? null : new ContractTemplateSigningPolicy(ids.policyId(), ids.appId(), ids.versionId(),
                policy.signMode(), policy.signDeadlineDays(), policy.allowRuntimeSelection(), at, at, 0);
        var nativeOptions = new ContractTemplateVersion.SigningOptions(
                java.util.stream.IntStream.range(0, options.entities().size()).mapToObj(index -> new ContractTemplateVersion.ContractTemplateEntityOption(
                        ids.entityOptionIds().get(index), options.entities().get(index).referenceId(), options.entities().get(index).defaultOption())).toList(),
                java.util.stream.IntStream.range(0, options.signers().size()).mapToObj(index -> new ContractTemplateVersion.ContractTemplateSignerOption(
                        ids.signerOptionIds().get(index), options.signers().get(index).referenceId(), options.signers().get(index).defaultOption())).toList(),
                java.util.stream.IntStream.range(0, options.seals().size()).mapToObj(index -> new ContractTemplateVersion.ContractTemplateSealOption(
                        ids.sealOptionIds().get(index), options.seals().get(index).referenceId(), options.seals().get(index).defaultOption())).toList());
        return new ContractTemplateVersion(ids.versionId(), ids.appId(), ids.templateId(), ids.businessVersion(), versionName, ContractTemplateVersionStatus.DRAFT,
                document.templateId(), document.revisionId(), document.mappingId(), variableSchema, signerSchema, signFieldSchema, sampleData, "NOT_VALIDATED", List.of(),
                changeSummary, actorId, actorId, null, null, null, at, at, null, null, null, 0, null, null, null, null, nativePolicy, nativeOptions);
    }
    private static List<TargetOption> uniqueOptions(List<TargetOption> values) {
        var options = List.copyOf(Objects.requireNonNull(values)); var ids = new HashSet<Long>();
        for (var option : options) if (!ids.add(option.referenceId())) throw invalid(); return options;
    }
    private static Long positive(Long id, String field) { return ContractSigningDomainSupport.requirePositive(id, field); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("CONTRACT_TEMPLATE_DEFINITION_INVALID"); }
}
