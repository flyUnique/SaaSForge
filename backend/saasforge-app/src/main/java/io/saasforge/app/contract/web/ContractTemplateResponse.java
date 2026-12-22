package io.saasforge.app.contract.web;

import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractSignerDefinition;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateSigningPolicy;
import io.saasforge.contract.domain.ContractTemplateStatus;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateVersion.SigningOptions;
import io.saasforge.contract.domain.ContractTemplateVersionStatus;
import io.saasforge.esign.domain.EsignSignMode;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class ContractTemplateResponse {

    private ContractTemplateResponse() {
    }

    public record Template(
            Long id,
            String templateCode,
            String templateName,
            String bizScene,
            ContractTemplateStatus status,
            Long currentPublishedVersionId,
            String description,
            Instant createdAt,
            Instant updatedAt,
            long versionNo
    ) {
        static Template from(ContractTemplate template) {
            return new Template(
                    template.id(), template.templateCode(), template.templateName(), template.bizScene(),
                    template.status(), template.currentPublishedVersionId(), template.description(),
                    template.createdAt(), template.updatedAt(), template.versionNo()
            );
        }
    }

    public record Version(
            Long id,
            Long templateId,
            String versionNo,
            String versionName,
            ContractTemplateVersionStatus status,
            Long documentTemplateId,
            Long documentRevisionId,
            Long documentMappingId,
            Map<String, Object> variableSchema,
            List<ContractSignerDefinition> signerSchema,
            List<ContractSignFieldDefinition> signFieldSchema,
            Map<String, Object> sampleData,
            String validationStatus,
            List<String> validationErrors,
            String changeSummary,
            long rowVersionNo,
            String previewInputHash,
            String previewPdfChecksum,
            Integer previewPageCount,
            Instant previewedAt,
            SigningPolicy signingPolicy,
            Options signingOptions,
            Instant createdAt,
            Instant updatedAt,
            Instant publishedAt
    ) {
        static Version from(ContractTemplateVersion version) {
            return new Version(
                    version.id(), version.templateId(), Integer.toString(version.versionNo()),
                    version.versionName(), version.status(),
                    version.documentTemplateId(), version.documentRevisionId(), version.documentMappingId(), version.variableSchema(),
                    version.signerSchema(), version.signFieldSchema(), version.sampleData(), version.validationStatus(),
                    version.validationErrors(), version.changeSummary(), version.rowVersionNo(),
                    version.previewInputHash(), version.previewPdfChecksum(),
                    version.previewPageCount(), version.previewedAt(),
                    SigningPolicy.from(version.signingPolicy()), Options.from(version.signingOptions()),
                    version.createdAt(), version.updatedAt(), version.publishedAt()
            );
        }
    }

    public record SigningPolicy(
            Long id,
            EsignSignMode signMode,
            int signDeadlineDays,
            boolean allowRuntimeSelection,
            long versionNo
    ) {
        static SigningPolicy from(ContractTemplateSigningPolicy policy) {
            return policy == null ? null : new SigningPolicy(
                    policy.id(), policy.signMode(), policy.signDeadlineDays(),
                    policy.allowRuntimeSelection(), policy.versionNo()
            );
        }
    }

    public record Options(
            List<EntityOption> entities,
            List<SignerOption> signers,
            List<SealOption> seals
    ) {
        static Options from(SigningOptions options) {
            return new Options(
                    options.entities().stream().map(value -> new EntityOption(
                            value.id(), value.signingEntityId(), value.defaultOption()
                    )).toList(),
                    options.signers().stream().map(value -> new SignerOption(
                            value.id(), value.signingAuthorizationId(), value.defaultOption()
                    )).toList(),
                    options.seals().stream().map(value -> new SealOption(
                            value.id(), value.sealProfileId(), value.defaultOption()
                    )).toList()
            );
        }
    }

    public record EntityOption(Long id, Long signingEntityId, boolean defaultOption) {
    }

    public record SignerOption(Long id, Long signingAuthorizationId, boolean defaultOption) {
    }

    public record SealOption(Long id, Long sealProfileId, boolean defaultOption) {
    }
}
