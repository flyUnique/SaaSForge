package io.saasforge.contract.application;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.application.ContractTemplatePreviewApplicationService.SavePreviewProof;
import io.saasforge.contract.application.command.ContractTemplateVersionActionCommand;
import io.saasforge.contract.application.command.CreateContractTemplateCommand;
import io.saasforge.contract.application.command.SaveContractTemplateVersionCommand;
import io.saasforge.contract.application.command.UpdateContractTemplateCommand;
import io.saasforge.contract.domain.ContractSignerDefinition;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateStatus;
import io.saasforge.contract.domain.ContractTemplateSigningPolicy;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateVersionStatus;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateEntityOption;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateSealOption;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateSignerOption;
import io.saasforge.contract.domain.ContractTemplateVersion.SigningOptions;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractTemplateOptionRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateRepository.ContractTemplateChange;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public class ContractTemplateApplicationService {
    private final ContractTemplateDefinitionCodec contentCodec = new ContractTemplateDefinitionCodec();

    private static final TypeReference<Map<String, Object>> OBJECT_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<ContractSignerDefinition>> SIGNER_LIST_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<ContractSignFieldDefinition>> FIELD_LIST_TYPE = new TypeReference<>() { };

    private final ContractTemplateRepository templateRepository;
    private final ContractTemplateVersionRepository versionRepository;
    private final ContractTemplateOptionRepository optionRepository;
    private final ContractTemplateValidationService validationService;
    private final Supplier<Long> idGenerator;
    private final Clock clock;
    private final ObjectMapper objectMapper;
    private final ContractTemplatePreviewApplicationService previewService;
    private final ContractPdfLayoutValidator layoutValidator;
    private final ContractInstanceRepository instanceRepository;

    public ContractTemplateApplicationService(
            ContractTemplateRepository templateRepository,
            ContractTemplateVersionRepository versionRepository,
            ContractTemplateOptionRepository optionRepository,
            ContractTemplateValidationService validationService,
            Supplier<Long> idGenerator,
            Clock clock,
            ObjectMapper objectMapper
    ) {
        this(
                templateRepository,
                versionRepository,
                optionRepository,
                validationService,
                idGenerator,
                clock,
                objectMapper,
                null,
                new ContractPdfLayoutValidator(),
                null
        );
    }

    public ContractTemplateApplicationService(
            ContractTemplateRepository templateRepository,
            ContractTemplateVersionRepository versionRepository,
            ContractTemplateOptionRepository optionRepository,
            ContractTemplateValidationService validationService,
            Supplier<Long> idGenerator,
            Clock clock,
            ObjectMapper objectMapper,
            ContractTemplatePreviewApplicationService previewService,
            ContractPdfLayoutValidator layoutValidator
    ) {
        this(
                templateRepository,
                versionRepository,
                optionRepository,
                validationService,
                idGenerator,
                clock,
                objectMapper,
                previewService,
                layoutValidator,
                null
        );
    }

    public ContractTemplateApplicationService(
            ContractTemplateRepository templateRepository,
            ContractTemplateVersionRepository versionRepository,
            ContractTemplateOptionRepository optionRepository,
            ContractTemplateValidationService validationService,
            Supplier<Long> idGenerator,
            Clock clock,
            ObjectMapper objectMapper,
            ContractTemplatePreviewApplicationService previewService,
            ContractPdfLayoutValidator layoutValidator,
            ContractInstanceRepository instanceRepository
    ) {
        this.templateRepository = Objects.requireNonNull(templateRepository, "templateRepository");
        this.versionRepository = Objects.requireNonNull(versionRepository, "versionRepository");
        this.optionRepository = Objects.requireNonNull(optionRepository, "optionRepository");
        this.validationService = Objects.requireNonNull(validationService, "validationService");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper").rebuild()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        this.previewService = previewService;
        this.layoutValidator = Objects.requireNonNull(layoutValidator, "layoutValidator");
        this.instanceRepository = instanceRepository;
    }

    @Transactional
    public ContractTemplate createTemplate(SecurityContext context, CreateContractTemplateCommand command) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        CreateContractTemplateCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        Instant now = clock.instant();
        ContractTemplate template = ContractTemplate.create(
                nextId(),
                requiredContext.appId(),
                requiredCommand.templateCode(),
                requiredCommand.templateName(),
                requiredCommand.bizScene(),
                requiredCommand.description(),
                requiredContext.actor().actorId(),
                now
        );
        templateRepository.findByCode(template.appId(), template.templateCode())
                .ifPresent(existing -> { throw ContractException.templateConflict(); });
        templateRepository.insert(template);
        appendChange(requiredContext, template, null, "CREATE_TEMPLATE", null, now);
        return template;
    }

    @Transactional
    public ContractTemplate updateTemplate(SecurityContext context, UpdateContractTemplateCommand command) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        UpdateContractTemplateCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        ContractTemplate template = findTemplate(requiredContext.appId(), requiredCommand.templateId());
        ensureVersion(template.versionNo(), requiredCommand.versionNo());
        Instant now = clock.instant();
        ContractTemplate updated = template.updateDetails(
                requiredCommand.templateName(),
                requiredCommand.bizScene(),
                requiredCommand.description(),
                requiredContext.actor().actorId(),
                now
        );
        updateTemplateOrThrow(updated, template.versionNo());
        appendChange(requiredContext, updated, null, "UPDATE_TEMPLATE", "metadata updated", now);
        return updated;
    }

    @Transactional
    public ContractTemplate disableTemplate(SecurityContext context, Long templateId, long versionNo, String reason) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        ContractTemplate template = findTemplate(requiredContext.appId(), templateId);
        ensureVersion(template.versionNo(), versionNo);
        Instant now = clock.instant();
        ContractTemplate disabled = template.disable(requiredContext.actor().actorId(), now);
        updateTemplateOrThrow(disabled, template.versionNo());
        appendChange(requiredContext, disabled, null, "DISABLE_TEMPLATE", reason, now);
        return disabled;
    }

    @Transactional
    public ContractTemplate enableTemplate(SecurityContext context, Long templateId, long versionNo, String reason) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        ContractTemplate template = findTemplate(requiredContext.appId(), templateId);
        ensureVersion(template.versionNo(), versionNo);
        Instant now = clock.instant();
        ContractTemplate enabled = template.enable(requiredContext.actor().actorId(), now);
        updateTemplateOrThrow(enabled, template.versionNo());
        appendChange(requiredContext, enabled, null, "ENABLE_TEMPLATE", reason, now);
        return enabled;
    }

    @Transactional
    public ContractTemplateVersion createDraft(
            SecurityContext context,
            Long templateId,
            String versionName,
            String changeSummary
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        ContractTemplate template = findTemplate(requiredContext.appId(), templateId);
        ContractTemplateVersion source = versionRepository.findCurrentPublished(template.appId(), template.id())
                .or(() -> versionRepository.findPage(template.appId(), template.id(), 0, 1).stream().findFirst())
                .orElseThrow(() -> ContractException.templateSchemaInvalid(
                        "first contract template draft requires a document template and mapping"
                ));
        ContractTemplateVersion draft = createDraft(
                requiredContext,
                templateId,
                versionName,
                changeSummary,
                source.documentTemplateId(),
                source.documentRevisionId(),
                source.documentMappingId()
        );
        return clonePublishedConfiguration(requiredContext, draft, source, changeSummary);
    }

    @Transactional
    public ContractTemplateVersion createDraft(
            SecurityContext context,
            Long templateId,
            String versionName,
            String changeSummary,
            Long documentTemplateId,
            Long documentRevisionId,
            Long documentMappingId
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        ContractTemplate template = findTemplate(requiredContext.appId(), templateId);
        Instant now = clock.instant();
        ContractTemplateVersion draft = ContractTemplateVersion.draft(
                nextId(),
                template.appId(),
                template.id(),
                versionRepository.findLatestVersionNo(template.appId(), template.id()) + 1,
                versionName,
                documentTemplateId,
                documentRevisionId,
                documentMappingId,
                requiredContext.actor().actorId(),
                now
        );
        versionRepository.insert(draft);
        appendChange(requiredContext, template, draft, "CREATE_DRAFT", changeSummary, now);
        return draft;
    }

    private ContractTemplateVersion clonePublishedConfiguration(
            SecurityContext context,
            ContractTemplateVersion draft,
            ContractTemplateVersion source,
            String changeSummary
    ) {
        Instant now = clock.instant();
        ContractTemplateVersion cloned = draft.saveConfiguration(
                source.documentTemplateId(),
                source.documentRevisionId(),
                source.documentMappingId(),
                source.variableSchema(),
                source.signerSchema(),
                source.signFieldSchema(),
                source.sampleData(),
                cloneSigningPolicy(draft, source, now),
                new SigningOptions(
                        source.signingOptions().entities().stream()
                                .map(option -> new ContractTemplateEntityOption(
                                        nextId(), option.signingEntityId(), option.defaultOption()
                                )).toList(),
                        source.signingOptions().signers().stream()
                                .map(option -> new ContractTemplateSignerOption(
                                        nextId(), option.signingAuthorizationId(), option.defaultOption()
                                )).toList(),
                        source.signingOptions().seals().stream()
                                .map(option -> new ContractTemplateSealOption(
                                        nextId(), option.sealProfileId(), option.defaultOption()
                                )).toList()
                ),
                changeSummary,
                context.actor().actorId(),
                now
        );
        updateVersionOrThrow(cloned, draft.rowVersionNo());
        optionRepository.replaceDraftOptions(cloned);
        return cloned;
    }

    private ContractTemplateSigningPolicy cloneSigningPolicy(
            ContractTemplateVersion draft,
            ContractTemplateVersion source,
            Instant now
    ) {
        ContractTemplateSigningPolicy policy = source.signingPolicy();
        return new ContractTemplateSigningPolicy(
                nextId(),
                draft.appId(),
                draft.id(),
                policy == null ? io.saasforge.esign.domain.EsignSignMode.SEQUENTIAL : policy.signMode(),
                policy == null ? 7 : policy.signDeadlineDays(),
                policy != null && policy.allowRuntimeSelection(),
                now,
                now,
                0
        );
    }

    @Transactional
    public void deleteDraftVersion(
            SecurityContext context,
            Long templateId,
            Long versionId,
            long rowVersionNo,
            String reason
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        ContractTemplate template = findTemplate(requiredContext.appId(), templateId);
        ContractTemplateVersion version = findVersion(requiredContext.appId(), versionId);
        if (!version.templateId().equals(template.id())) {
            throw ContractException.templateNotFound();
        }
        ensureVersion(version.rowVersionNo(), rowVersionNo);
        if (version.status() != ContractTemplateVersionStatus.DRAFT) {
            throw ContractException.templateVersionImmutable();
        }
        optionRepository.deleteDraftOptions(requiredContext.appId(), version.id());
        templateRepository.detachChangeVersion(requiredContext.appId(), template.id(), version.id());
        if (!versionRepository.deleteDraft(requiredContext.appId(), version.id(), rowVersionNo)) {
            throw ContractException.templateVersionConflict();
        }
        Instant now = clock.instant();
        appendChange(requiredContext, template, null, "DELETE_DRAFT", reason, now);
    }

    @Transactional
    public void deleteTemplate(SecurityContext context, Long templateId, long versionNo, String reason) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        ContractInstanceRepository requiredInstanceRepository = Objects.requireNonNull(
                instanceRepository,
                "instanceRepository must be configured before deleting contract templates"
        );
        ContractTemplate template = findTemplate(requiredContext.appId(), templateId);
        ensureVersion(template.versionNo(), versionNo);
        if (template.status() != ContractTemplateStatus.DISABLED) {
            throw ContractException.templateVersionImmutable();
        }
        if (requiredInstanceRepository.countBySourceAppAndTemplate(template.appId(), template.id()) > 0) {
            throw ContractException.templateInUse();
        }
        if (templateRepository.hasRetainedHistory(template.appId(), template.id())) {
            throw ContractException.templateHistoryRetained();
        }
        if (!templateRepository.detachCurrentPublishedVersion(template.appId(), template.id(), versionNo)) {
            throw ContractException.templateVersionConflict();
        }
        templateRepository.deleteChanges(template.appId(), template.id());
        optionRepository.deleteTemplateOptions(template.appId(), template.id());
        versionRepository.deleteByTemplate(template.appId(), template.id());
        if (!templateRepository.deleteTemplate(template.appId(), template.id(), versionNo)) {
            throw ContractException.templateVersionConflict();
        }
        Instant now = clock.instant();
    }

    @Transactional
    public ContractTemplateVersion saveDraft(SecurityContext context, SaveContractTemplateVersionCommand command) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        SaveContractTemplateVersionCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        ContractTemplateVersion current = findVersion(requiredContext.appId(), requiredCommand.versionId());
        ensureVersion(current.rowVersionNo(), requiredCommand.rowVersionNo());
        Instant now = clock.instant();
        ParsedDraft parsed;
        try {
            JsonNode signFieldSchema = objectMapper.readTree(requiredCommand.signFieldSchemaJson());
            validateNewSignFieldSchema(signFieldSchema);
            parsed = new ParsedDraft(
                    requiredCommand.versionName(),
                    requiredCommand.documentTemplateId(),
                    requiredCommand.documentRevisionId(),
                    requiredCommand.documentMappingId(),
                    objectMapper.readValue(requiredCommand.variableSchemaJson(), OBJECT_TYPE),
                    objectMapper.readValue(requiredCommand.signerSchemaJson(), SIGNER_LIST_TYPE),
                    objectMapper.convertValue(signFieldSchema, FIELD_LIST_TYPE),
                    objectMapper.readValue(requiredCommand.sampleDataJson(), OBJECT_TYPE),
                    new ContractTemplateSigningPolicy(
                            nextId(),
                            current.appId(),
                            current.id(),
                            requiredCommand.signMode(),
                            requiredCommand.signDeadlineDays(),
                            requiredCommand.allowRuntimeSelection(),
                            now,
                            now,
                            0
                    ),
                    signingOptions(requiredCommand),
                    requiredCommand.changeSummary()
            );
        } catch (JacksonException | IllegalArgumentException ex) {
            throw ContractException.templateSchemaInvalid("contract template schema is invalid", ex);
        }
        ContractTemplateVersion candidate = configuredVersion(
                current,
                parsed,
                parsed.signFields(),
                current.previewInputHash(),
                current.previewPdfChecksum(),
                current.previewPageCount(),
                current.previewedAt(),
                requiredContext.actor().actorId(),
                now
        );
        ContractTemplateValidationResult structural = validationService.validateForSave(candidate);
        if (!structural.valid()) {
            throw ContractException.templateSchemaInvalid("contract template schema is invalid");
        }
        String previewId = optionalText(requiredCommand.previewId());
        String suppliedChecksum = optionalText(requiredCommand.previewPdfChecksum());
        if ((previewId == null) != (suppliedChecksum == null)) {
            throw ContractException.templatePreviewStale();
        }
        boolean layoutChanged;
        try {
            layoutChanged = layoutChanged(current, candidate);
        } catch (IllegalArgumentException exception) {
            throw ContractException.templateSchemaInvalid("contract template layout is invalid", exception);
        }
        if (layoutChanged && previewId == null) {
            throw ContractException.templatePreviewStale();
        }
        if (previewId != null) {
            if (previewService == null) {
                throw ContractException.pdfConversionUnavailable();
            }
            SavePreviewProof proof;
            try {
                proof = previewService.requireAvailableForSave(
                        requiredContext,
                        current.templateId(),
                        current.id(),
                        current.rowVersionNo(),
                        previewId
                );
            } catch (IllegalStateException exception) {
                throw ContractException.pdfConversionUnavailable();
            }
            String candidateInputHash;
            try {
                candidateInputHash = previewInputHash(candidate);
            } catch (IllegalArgumentException exception) {
                throw ContractException.templateSchemaInvalid("contract template layout is invalid", exception);
            }
            if (!candidateInputHash.equals(proof.inputHash())
                    || !suppliedChecksum.equals(proof.pdfChecksum())
                    || proof.pageCount() != proof.pages().size()) {
                throw ContractException.templatePreviewStale();
            }
            ContractPdfLayoutValidator.ValidationResult layout = layoutValidator.validate(
                    proof.pages(), proof.keywordMatches(), candidate.signFieldSchema()
            );
            candidate = configuredVersion(
                    current,
                    parsed,
                    layout.normalizedFields(),
                    proof.inputHash(),
                    proof.pdfChecksum(),
                    proof.pageCount(),
                    now,
                    requiredContext.actor().actorId(),
                    now
            );
        }
        ContractTemplateVersion saved = candidate;
        updateVersionOrThrow(saved, requiredCommand.rowVersionNo());
        optionRepository.replaceDraftOptions(saved);
        ContractTemplate template = findTemplate(requiredContext.appId(), saved.templateId());
        appendChange(requiredContext, template, saved, "UPDATE_DRAFT", saved.changeSummary(), now);
        return saved;
    }

    private static void validateNewSignFieldSchema(JsonNode schema) {
        if (!schema.isArray()) {
            throw new IllegalArgumentException("sign field schema must be an array");
        }
        for (JsonNode field : schema) {
            if (!field.isObject()) {
                throw new IllegalArgumentException("sign field must be an object");
            }
            String positionType = field.path("positionType").asText(null);
            if ("KEYWORD".equals(positionType)) {
                JsonNode occurrence = field.get("keywordOccurrence");
                if (occurrence == null || !occurrence.isIntegralNumber() || occurrence.intValue() < 1) {
                    throw new IllegalArgumentException("keyword occurrence must be positive");
                }
            }
            if ("COORDINATE".equals(positionType)
                    && !"PDF_BOTTOM_LEFT".equals(field.path("coordinateOrigin").asText(null))) {
                throw new IllegalArgumentException("coordinate origin must be PDF_BOTTOM_LEFT");
            }
        }
    }

    @Transactional
    public ContractTemplateVersion saveDraft(
            SecurityContext context,
            Long templateId,
            SaveContractTemplateVersionCommand command
    ) {
        requireVersionOfTemplate(context, templateId, command.versionId());
        return saveDraft(context, command);
    }

    @Transactional
    public ContractTemplateValidationResult validate(
            SecurityContext context,
            ContractTemplateVersionActionCommand command
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        ContractTemplateVersionActionCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        ContractTemplateVersion current = findVersion(requiredContext.appId(), requiredCommand.versionId());
        ensureVersion(current.rowVersionNo(), requiredCommand.rowVersionNo());
        requireCurrentPreviewBaseline(current);
        ContractTemplateValidationResult result = validationService.validate(current);
        Instant now = clock.instant();
        ContractTemplateVersion validated = current.markValidation(
                result.errors(),
                requiredContext.actor().actorId(),
                now
        );
        updateVersionOrThrow(validated, requiredCommand.rowVersionNo());
        ContractTemplate template = findTemplate(requiredContext.appId(), current.templateId());
        appendChange(requiredContext, template, validated, "VALIDATE", requiredCommand.reason(), now);
        return result;
    }

    @Transactional
    public ContractTemplateValidationResult validate(
            SecurityContext context,
            Long templateId,
            ContractTemplateVersionActionCommand command
    ) {
        requireVersionOfTemplate(context, templateId, command.versionId());
        return validate(context, command);
    }

    @Transactional
    public ContractTemplateVersion publish(SecurityContext context, ContractTemplateVersionActionCommand command) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        ContractTemplateVersionActionCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        ContractTemplateVersion current = findVersion(requiredContext.appId(), requiredCommand.versionId());
        ensureVersion(current.rowVersionNo(), requiredCommand.rowVersionNo());
        requireCurrentPreviewBaseline(current);
        if (current.status() != ContractTemplateVersionStatus.VALIDATED
                || !"VALID".equals(current.validationStatus())) {
            throw ContractException.templateValidationFailed();
        }
        ContractTemplateValidationResult result = validationService.validate(current);
        if (!result.valid()) {
            throw ContractException.templateValidationFailed();
        }
        Instant now = clock.instant();
        Long actorId = requiredContext.actor().actorId();
        ContractTemplateVersion published = current.publish(actorId, now);
        ContractTemplate template = findTemplate(requiredContext.appId(), current.templateId());
        ContractTemplateVersion previous = versionRepository
                .findCurrentPublished(requiredContext.appId(), template.id())
                .filter(version -> !version.id().equals(current.id()))
                .orElse(null);
        if (previous != null) {
            ContractTemplateVersion retired = previous.retire(actorId, now);
            updateVersionOrThrow(retired, previous.rowVersionNo());
            appendChange(requiredContext, template, retired, "RETIRE", "superseded by " + current.id(), now);
        }
        updateVersionOrThrow(published, requiredCommand.rowVersionNo());
        ContractTemplate activated = template.publish(published.id(), actorId, now);
        if (!templateRepository.update(activated, template.versionNo())) {
            throw ContractException.templateVersionConflict();
        }
        appendChange(requiredContext, activated, published, "PUBLISH", requiredCommand.reason(), now);
        return published;
    }

    @Transactional
    public ContractTemplateVersion publish(
            SecurityContext context,
            Long templateId,
            ContractTemplateVersionActionCommand command
    ) {
        requireVersionOfTemplate(context, templateId, command.versionId());
        return publish(context, command);
    }

    @Transactional
    public ContractTemplateVersion restoreHistoricalVersion(
            SecurityContext context,
            ContractTemplateVersionActionCommand command
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        ContractTemplateVersionActionCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        ContractTemplateVersion current = findVersion(requiredContext.appId(), requiredCommand.versionId());
        ensureVersion(current.rowVersionNo(), requiredCommand.rowVersionNo());
        if (current.status() != ContractTemplateVersionStatus.RETIRED) {
            throw ContractException.templateVersionImmutable();
        }
        if (!"VALID".equals(current.validationStatus())) {
            throw ContractException.templateValidationFailed();
        }
        requireCurrentPreviewBaseline(current);
        ContractTemplateValidationResult result = validationService.validate(current);
        if (!result.valid()) {
            throw ContractException.templateValidationFailed();
        }
        Instant now = clock.instant();
        Long actorId = requiredContext.actor().actorId();
        ContractTemplate template = findTemplate(requiredContext.appId(), current.templateId());
        ContractTemplateVersion previous = versionRepository
                .findCurrentPublished(requiredContext.appId(), template.id())
                .filter(version -> !version.id().equals(current.id()))
                .orElse(null);
        ContractTemplateVersion restored = current.restorePublished(actorId, now);
        if (previous != null) {
            ContractTemplateVersion retired = previous.retire(actorId, now);
            updateVersionOrThrow(retired, previous.rowVersionNo());
            appendChange(requiredContext, template, retired, "RETIRE", "restored historical version " + current.id(), now);
        }
        updateVersionOrThrow(restored, requiredCommand.rowVersionNo());
        ContractTemplate activated = template.publish(restored.id(), actorId, now);
        if (!templateRepository.update(activated, template.versionNo())) {
            throw ContractException.templateVersionConflict();
        }
        appendChange(requiredContext, activated, restored, "RESTORE_PUBLISHED", requiredCommand.reason(), now);
        return restored;
    }

    @Transactional
    public ContractTemplateVersion restoreHistoricalVersion(
            SecurityContext context,
            Long templateId,
            ContractTemplateVersionActionCommand command
    ) {
        requireVersionOfTemplate(context, templateId, command.versionId());
        return restoreHistoricalVersion(context, command);
    }

    @Transactional(readOnly = true)
    public ContractTemplatePage listTemplates(SecurityContext context, int pageNo, int pageSize) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        requirePage(pageNo, pageSize);
        long offset = (long) (pageNo - 1) * pageSize;
        return new ContractTemplatePage(
                templateRepository.findPage(requiredContext.appId(), offset, pageSize),
                templateRepository.count(requiredContext.appId())
        );
    }

    @Transactional(readOnly = true)
    public ContractTemplateVersionPage listVersions(
            SecurityContext context,
            Long templateId,
            int pageNo,
            int pageSize
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        findTemplate(requiredContext.appId(), Objects.requireNonNull(templateId, "templateId must not be null"));
        requirePage(pageNo, pageSize);
        long offset = (long) (pageNo - 1) * pageSize;
        return new ContractTemplateVersionPage(
                versionRepository.findPage(requiredContext.appId(), templateId, offset, pageSize),
                versionRepository.count(requiredContext.appId(), templateId)
        );
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public ContractDocumentOptionCatalog documentOptions(SecurityContext context) {
        return validationService.documentOptions(Objects.requireNonNull(context, "context must not be null"));
    }

    @Transactional(readOnly = true)
    public ContractTemplateVersion findCurrentPublished(Long appId, String templateCode) {
        ContractTemplate template = templateRepository.findByCode(appId, templateCode)
                .orElseThrow(ContractException::templateNotFound);
        if (template.currentPublishedVersionId() == null) {
            throw ContractException.templateNotFound();
        }
        return findVersion(appId, template.currentPublishedVersionId());
    }

    private ContractTemplateVersion configuredVersion(
            ContractTemplateVersion current,
            ParsedDraft parsed,
            List<ContractSignFieldDefinition> signFields,
            String previewInputHash,
            String previewPdfChecksum,
            Integer previewPageCount,
            Instant previewedAt,
            Long actorId,
            Instant now
    ) {
        return current.saveConfiguration(
                parsed.versionName(),
                parsed.documentTemplateId(),
                parsed.documentRevisionId(),
                parsed.documentMappingId(),
                parsed.variableSchema(),
                parsed.signers(),
                signFields,
                parsed.sampleData(),
                parsed.signingPolicy(),
                parsed.signingOptions(),
                parsed.changeSummary(),
                previewInputHash,
                previewPdfChecksum,
                previewPageCount,
                previewedAt,
                actorId,
                now
        );
    }

    private static boolean layoutChanged(
            ContractTemplateVersion current,
            ContractTemplateVersion candidate
    ) {
        return !previewInputHash(current).equals(previewInputHash(candidate))
                || !layoutProjection(current.signFieldSchema()).equals(
                        layoutProjection(candidate.signFieldSchema()));
    }

    private static String previewInputHash(ContractTemplateVersion version) {
        return ContractTemplatePreviewDigest.calculate(
                version.appId(),
                version.templateId(),
                version.id(),
                version.documentTemplateId(),
                version.documentRevisionId(),
                version.documentMappingId(),
                version.sampleData(),
                version.signFieldSchema()
        );
    }

    private static List<LayoutField> layoutProjection(List<ContractSignFieldDefinition> fields) {
        List<LayoutField> projection = new ArrayList<>(fields.size());
        for (ContractSignFieldDefinition field : fields) {
            if (field.positionType() == EsignSignFieldPositionType.COORDINATE) {
                projection.add(new LayoutField(
                        field.fieldKey(), field.positionType().name(), field.pageNo(),
                        canonicalDecimal(field.x()), canonicalDecimal(field.y()),
                        canonicalDecimal(field.width()), canonicalDecimal(field.height()),
                        field.coordinateOrigin() == null ? null : field.coordinateOrigin().name(),
                        null, null, null, null
                ));
            } else {
                projection.add(new LayoutField(
                        field.fieldKey(), field.positionType().name(), null,
                        null, null, canonicalDecimal(field.width()), canonicalDecimal(field.height()),
                        null, field.keyword(), canonicalOptionalDecimal(field.keywordOffsetX()),
                        canonicalOptionalDecimal(field.keywordOffsetY()), field.keywordOccurrence()
                ));
            }
        }
        return List.copyOf(projection);
    }

    private static String canonicalOptionalDecimal(String value) {
        return value == null || value.isBlank() ? null : canonicalDecimal(value);
    }

    private static String canonicalDecimal(String value) {
        if (value == null || value.isBlank() || value.length() > 256) {
            throw new IllegalArgumentException("layout decimal is invalid");
        }
        BigDecimal decimal;
        try {
            decimal = boundedDecimal(new BigDecimal(value));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("layout decimal is invalid", exception);
        }
        if (decimal.signum() == 0) {
            return "0";
        }
        return boundedDecimal(decimal.stripTrailingZeros()).toPlainString();
    }

    private static BigDecimal boundedDecimal(BigDecimal value) {
        int scale = value.scale();
        int precision = value.precision();
        long exponent = (long) precision - scale - 1L;
        if (scale < -128 || scale > 128 || precision > 128 || exponent < -128 || exponent > 128) {
            throw new IllegalArgumentException("layout decimal exceeds the normalization limit");
        }
        return value;
    }

    private static String optionalText(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static void requireCurrentPreviewBaseline(ContractTemplateVersion version) {
        if (!version.hasPreviewBaseline()) {
            throw ContractException.templatePreviewStale();
        }
        String currentInputHash;
        try {
            currentInputHash = previewInputHash(version);
        } catch (IllegalArgumentException exception) {
            throw ContractException.templatePreviewStale();
        }
        if (!currentInputHash.equals(version.previewInputHash())) {
            throw ContractException.templatePreviewStale();
        }
        for (ContractSignFieldDefinition field : version.signFieldSchema()) {
            if (field.positionType() == EsignSignFieldPositionType.COORDINATE
                    && (field.pageNo() == null || field.pageNo() > version.previewPageCount())) {
                throw ContractException.templatePreviewStale();
            }
        }
    }

    private record ParsedDraft(
            String versionName,
            Long documentTemplateId,
            Long documentRevisionId,
            Long documentMappingId,
            Map<String, Object> variableSchema,
            List<ContractSignerDefinition> signers,
            List<ContractSignFieldDefinition> signFields,
            Map<String, Object> sampleData,
            ContractTemplateSigningPolicy signingPolicy,
            SigningOptions signingOptions,
            String changeSummary
    ) { }

    private record LayoutField(
            String fieldKey,
            String positionType,
            Integer pageNo,
            String x,
            String y,
            String width,
            String height,
            String coordinateOrigin,
            String keyword,
            String keywordOffsetX,
            String keywordOffsetY,
            Integer keywordOccurrence
    ) { }

    private static void requirePage(int pageNo, int pageSize) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("invalid contract page request");
        }
    }

    private SigningOptions signingOptions(SaveContractTemplateVersionCommand command) {
        return new SigningOptions(
                command.entityOptions().stream()
                        .map(option -> new ContractTemplateEntityOption(
                                nextId(), option.signingEntityId(), option.defaultOption()
                        ))
                        .toList(),
                command.signerOptions().stream()
                        .map(option -> new ContractTemplateSignerOption(
                                nextId(), option.signingAuthorizationId(), option.defaultOption()
                        ))
                        .toList(),
                command.sealOptions().stream()
                        .map(option -> new ContractTemplateSealOption(
                                nextId(), option.sealProfileId(), option.defaultOption()
                        ))
                        .toList()
        );
    }

    private void appendChange(
            SecurityContext context,
            ContractTemplate template,
            ContractTemplateVersion version,
            String action,
            String reason,
            Instant now
    ) {
        Map<String, Object> snapshot = version == null
                ? Map.of("templateCode", template.templateCode(), "status", template.status().name())
                : Map.of("templateCode", template.templateCode(), "versionNo", version.versionNo(),
                        "status", version.status().name());
        if ("PUBLISH".equals(action) || "RESTORE_PUBLISHED".equals(action)) {
            var publication = new java.util.LinkedHashMap<String, Object>(snapshot);
            publication.put("publicationContent", contentCodec.snapshot(
                    io.saasforge.contract.domain.ContractTemplateDefinition.from(template, Objects.requireNonNull(version))));
            snapshot = io.saasforge.common.json.JsonValues.immutableJsonMap(publication, "publication snapshot");
        }
        templateRepository.appendChange(new ContractTemplateChange(
                nextId(),
                template.appId(),
                template.id(),
                version == null ? null : version.id(),
                action,
                context.actor().actorId(),
                snapshot,
                reason,
                now
        ));
    }

    private ContractTemplate findTemplate(Long appId, Long templateId) {
        return templateRepository.findById(appId, templateId).orElseThrow(ContractException::templateNotFound);
    }

    private ContractTemplateVersion findVersion(Long appId, Long versionId) {
        return versionRepository.findById(appId, versionId).orElseThrow(ContractException::templateNotFound);
    }

    private void requireVersionOfTemplate(SecurityContext context, Long templateId, Long versionId) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        Long requiredTemplateId = Objects.requireNonNull(templateId, "templateId must not be null");
        ContractTemplateVersion version = findVersion(
                requiredContext.appId(),
                Objects.requireNonNull(versionId, "versionId must not be null")
        );
        if (!version.templateId().equals(requiredTemplateId)) {
            throw ContractException.templateNotFound();
        }
    }

    private void updateVersionOrThrow(ContractTemplateVersion version, long expectedVersionNo) {
        if (!versionRepository.update(version, expectedVersionNo)) {
            throw ContractException.templateVersionConflict();
        }
    }

    private void updateTemplateOrThrow(ContractTemplate template, long expectedVersionNo) {
        if (!templateRepository.update(template, expectedVersionNo)) {
            throw ContractException.templateVersionConflict();
        }
    }

    private static void ensureVersion(long actual, long expected) {
        if (actual != expected) {
            throw ContractException.templateVersionConflict();
        }
    }

    private Long nextId() {
        Long value = idGenerator.get();
        if (value == null || value <= 0) {
            throw new IllegalStateException("generated contract template id must be positive");
        }
        return value;
    }

}
