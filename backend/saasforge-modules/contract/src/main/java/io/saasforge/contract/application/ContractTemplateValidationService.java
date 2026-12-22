package io.saasforge.contract.application;

import io.saasforge.contract.domain.ContractSealProfile;
import io.saasforge.contract.domain.ContractSignerDefinition;
import io.saasforge.contract.domain.ContractSignerProfile;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractSigningAuthorization;
import io.saasforge.contract.domain.ContractSigningEntity;
import io.saasforge.contract.domain.ContractSigningIdentityStatus;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateEntityOption;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateSealOption;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateSignerOption;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.application.DocumentTemplateVariableExtractionService;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.security.SecurityContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

public class ContractTemplateValidationService {

    private static final Set<String> VARIABLE_TYPES = Set.of(
            "string", "number", "integer", "boolean", "object", "array"
    );

    private final DocumentPublishedContentReader publishedDocuments;
    private final ContractSigningEntityRepository entityRepository;
    private final ContractSignerProfileRepository signerRepository;
    private final ContractSigningAuthorizationRepository authorizationRepository;
    private final ContractSealProfileRepository sealRepository;
    private final DocumentTemplateVariableExtractionService variableExtractionService;
    private final java.time.Clock clock;

    public ContractTemplateValidationService(
            DocumentPublishedContentReader publishedDocuments,
            ContractSigningEntityRepository entityRepository,
            ContractSignerProfileRepository signerRepository,
            ContractSigningAuthorizationRepository authorizationRepository,
            ContractSealProfileRepository sealRepository,
            DocumentTemplateVariableExtractionService variableExtractionService,
            java.time.Clock clock
    ) {
        this.publishedDocuments = Objects.requireNonNull(publishedDocuments, "publishedDocuments");
        this.entityRepository = Objects.requireNonNull(entityRepository, "entityRepository");
        this.signerRepository = Objects.requireNonNull(signerRepository, "signerRepository");
        this.authorizationRepository = Objects.requireNonNull(authorizationRepository, "authorizationRepository");
        this.sealRepository = Objects.requireNonNull(sealRepository, "sealRepository");
        this.variableExtractionService = Objects.requireNonNull(variableExtractionService, "variableExtractionService");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public ContractTemplateValidationResult validate(ContractTemplateVersion version) {
        ContractTemplateVersion requiredVersion = Objects.requireNonNull(version, "version must not be null");
        List<String> errors = new ArrayList<>();
        validateDocument(requiredVersion, errors);
        validateSchema(requiredVersion, errors, true);
        validateOptions(requiredVersion, errors);
        return errors.isEmpty()
                ? ContractTemplateValidationResult.validResult()
                : ContractTemplateValidationResult.invalid(errors);
    }

    public ContractTemplateValidationResult validateForSave(ContractTemplateVersion version) {
        ContractTemplateVersion requiredVersion = Objects.requireNonNull(version, "version must not be null");
        List<String> errors = new ArrayList<>();
        validateSchema(requiredVersion, errors, false);
        validateOptionShape(requiredVersion, errors);
        return errors.isEmpty()
                ? ContractTemplateValidationResult.validResult()
                : ContractTemplateValidationResult.invalid(errors);
    }

    /** Pure target checks against an owning service's qualified document candidate; ordinary validation stays published-only. */
    public ContractTemplateValidationResult validatePrepared(ContractTemplateVersion version, DocumentTemplateContent document) {
        Objects.requireNonNull(version); Objects.requireNonNull(document); List<String> errors = new ArrayList<>();
        validateDocument(version, document, errors); validateSchema(version, errors, false); validateOptions(version, errors);
        return errors.isEmpty() ? ContractTemplateValidationResult.validResult() : ContractTemplateValidationResult.invalid(errors);
    }

    public ContractDocumentOptionCatalog documentOptions(Long appId) {
        return documentOptions(appId, published -> variableExtractionService.extract(published.content().template()));
    }

    public ContractDocumentOptionCatalog documentOptions(SecurityContext viewer) {
        return documentOptions(viewer.appId(), published -> variableExtractionService.extractPublished(viewer, published));
    }

    private ContractDocumentOptionCatalog documentOptions(Long appId,
            Function<DocumentPublishedContentReader.Published, List<String>> extract) {
        List<ContractDocumentOptionCatalog.DocumentOption> documents = publishedDocuments.listPublished(appId).stream()
                .filter(published -> published.content().template().status() == DocumentTemplateStatus.ACTIVE)
                .map(published -> ContractDocumentOptionCatalog.DocumentOption.from(
                        published.content().template(), published.revisionId(),
                        List.copyOf(extract.apply(published)), published.content().mappings().stream()
                                .filter(mapping -> mapping.status() == DocumentTemplateMappingStatus.ACTIVE).toList()))
                .toList();
        return new ContractDocumentOptionCatalog(documents);
    }

    private void validateDocument(ContractTemplateVersion version, List<String> errors) {
        if (version.documentTemplateId() == null || version.documentRevisionId() == null || version.documentMappingId() == null) {
            errors.add("document template, pinned revision and mapping are required");
            return;
        }
        DocumentTemplateContent content = publishedDocuments.exactPublished(
                version.appId(), version.documentTemplateId(), version.documentRevisionId()).orElse(null);
        validateDocument(version, content, errors);
    }

    private static void validateDocument(ContractTemplateVersion version, DocumentTemplateContent content, List<String> errors) {
        if (version.documentTemplateId() == null || version.documentRevisionId() == null || version.documentMappingId() == null) {
            errors.add("document template, pinned revision and mapping are required"); return;
        }
        if (content == null || !content.template().appId().equals(version.appId())
                || !content.template().id().equals(version.documentTemplateId())) {
            errors.add("pinned document revision is not available in the current App");
            return;
        }
        if (content.template().status() != DocumentTemplateStatus.ACTIVE) {
            errors.add("pinned document template is not active");
            return;
        }
        if (content.mappings().stream().noneMatch(mapping -> mapping.id().equals(version.documentMappingId())
                && mapping.status() == DocumentTemplateMappingStatus.ACTIVE)) {
            errors.add("active document mapping does not belong to the pinned revision");
        }
    }

    private static void validateSchema(
            ContractTemplateVersion version,
            List<String> errors,
            boolean includePreviewPageBounds
    ) {
        validateVariableSchema(version, errors);
        if (version.signerSchema().isEmpty()) {
            errors.add("signer schema must not be empty");
        }
        Set<String> signerKeys = new HashSet<>();
        for (ContractSignerDefinition signer : version.signerSchema()) {
            if (!signerKeys.add(signer.signerKey())) {
                errors.add("duplicate signer key " + signer.signerKey());
            }
            List<ContractSignFieldDefinition> compatibleFields = version.signFieldSchema().stream()
                    .filter(field -> field.signerKey().equals(signer.signerKey()))
                    .filter(field -> supportsAllSignerTypes(field, signer))
                    .toList();
            if (signer.required() && compatibleFields.isEmpty()) {
                errors.add(signer.source() + " required signer must have at least one compatible sign field");
            }
        }
        Set<String> fieldKeys = new HashSet<>();
        for (ContractSignFieldDefinition field : version.signFieldSchema()) {
            if (!fieldKeys.add(field.fieldKey())) {
                errors.add("duplicate sign field key " + field.fieldKey());
            }
            if (!signerKeys.contains(field.signerKey())) {
                errors.add("sign field %s references unknown signer %s".formatted(
                        field.fieldKey(),
                        field.signerKey()
                ));
            }
            for (Map.Entry<EsignSignerType, EsignSignAction> action : field.actionsBySignerType().entrySet()) {
                if (!isCompatible(action.getKey(), action.getValue())) {
                    errors.add("sign field %s has incompatible action %s for %s".formatted(
                            field.fieldKey(),
                            action.getValue(),
                            action.getKey()
                    ));
                }
            }
            if (includePreviewPageBounds
                    && version.hasPreviewBaseline()
                    && field.positionType() == io.saasforge.esign.domain.EsignSignFieldPositionType.COORDINATE
                    && field.pageNo() != null
                    && field.pageNo() > version.previewPageCount()) {
                errors.add("sign field %s references page %d beyond preview page count %d".formatted(
                        field.fieldKey(), field.pageNo(), version.previewPageCount()
                ));
            }
        }
        if (version.signingPolicy() == null) {
            errors.add("signing policy is required");
        }
    }

    private static void validateVariableSchema(ContractTemplateVersion version, List<String> errors) {
        Map<String, Object> schema = version.variableSchema();
        Object rootType = schema.get("type");
        if (rootType != null && !"object".equals(rootType)) {
            errors.add("variable schema type must be object");
        }
        Object rawProperties = schema.get("properties");
        if (rawProperties != null && !(rawProperties instanceof Map<?, ?>)) {
            errors.add("variable schema properties must be an object");
            return;
        }
        Map<?, ?> properties = rawProperties instanceof Map<?, ?> values ? values : Map.of();
        for (Map.Entry<?, ?> entry : properties.entrySet()) {
            String key = entry.getKey() instanceof String text ? text : null;
            if (key == null || key.isBlank()) {
                errors.add("variable schema property key must not be blank");
                continue;
            }
            if (!(entry.getValue() instanceof Map<?, ?> definition)) {
                errors.add("variable schema property %s definition must be an object".formatted(key));
                continue;
            }
            Object type = definition.get("type");
            if (type != null && (!(type instanceof String text) || !VARIABLE_TYPES.contains(text))) {
                errors.add("variable schema property %s has unsupported type %s".formatted(key, type));
                continue;
            }
            if (type instanceof String text && version.sampleData().containsKey(key)
                    && !matchesVariableType(version.sampleData().get(key), text)) {
                errors.add("sample data property %s must match type %s".formatted(key, text));
            }
        }
        Object rawRequired = schema.get("required");
        if (rawRequired == null) {
            return;
        }
        if (!(rawRequired instanceof List<?> required)) {
            errors.add("variable schema required must be an array");
            return;
        }
        for (Object value : required) {
            if (!(value instanceof String key) || key.isBlank()) {
                errors.add("variable schema required property must be a non-blank string");
                continue;
            }
            if (!properties.containsKey(key)) {
                errors.add("variable schema required property %s is not defined".formatted(key));
                continue;
            }
            if (!version.sampleData().containsKey(key)) {
                errors.add("sample data is missing required property " + key);
            }
        }
    }

    private static boolean matchesVariableType(Object value, String type) {
        if (value == null) {
            return false;
        }
        return switch (type) {
            case "string" -> value instanceof String;
            case "number" -> value instanceof Number;
            case "integer" -> value instanceof Number number
                    && Double.isFinite(number.doubleValue())
                    && number.doubleValue() == Math.rint(number.doubleValue());
            case "boolean" -> value instanceof Boolean;
            case "object" -> value instanceof Map<?, ?>;
            case "array" -> value instanceof List<?>;
            default -> false;
        };
    }

    private void validateOptions(ContractTemplateVersion version, List<String> errors) {
        validateOptionShape(version, errors);
        List<ContractTemplateEntityOption> entityOptions = version.signingOptions().entities();
        if (entityOptions.isEmpty()) {
            return;
        }
        Set<Long> entityIds = new HashSet<>();
        Map<Long, ContractSigningAuthorization> validAuthorizations = new HashMap<>();
        Map<Long, ContractSealProfile> validSeals = new HashMap<>();
        for (ContractTemplateEntityOption option : entityOptions) {
            entityIds.add(option.signingEntityId());
            ContractSigningEntity entity = entityRepository.findById(version.appId(), option.signingEntityId())
                    .orElse(null);
            if (entity == null || entity.status() != ContractSigningIdentityStatus.ACTIVE) {
                errors.add("signing entity %d is missing or disabled".formatted(option.signingEntityId()));
            }
        }
        for (ContractTemplateSignerOption option : version.signingOptions().signers()) {
            ContractSigningAuthorization authorization = authorizationRepository
                    .findById(version.appId(), option.signingAuthorizationId())
                    .orElse(null);
            if (authorization == null
                    || !authorization.isEffective(clock.instant())) {
                errors.add("signing authorization %d is missing or disabled".formatted(
                        option.signingAuthorizationId()
                ));
                continue;
            }
            validAuthorizations.put(option.signingAuthorizationId(), authorization);
            if (!entityIds.contains(authorization.signingEntityId())) {
                errors.add("signing authorization %d does not belong to an allowed entity".formatted(
                        authorization.id()
                ));
            }
            ContractSignerProfile signer = signerRepository.findById(version.appId(), authorization.signerProfileId())
                    .orElse(null);
            if (signer == null || signer.status() != ContractSigningIdentityStatus.ACTIVE) {
                errors.add("signer profile %d is missing or disabled".formatted(authorization.signerProfileId()));
            }
        }
        for (ContractTemplateSealOption option : version.signingOptions().seals()) {
            ContractSealProfile seal = sealRepository.findById(version.appId(), option.sealProfileId()).orElse(null);
            if (seal == null || seal.status() != ContractSigningIdentityStatus.ACTIVE) {
                errors.add("seal %d is missing or disabled".formatted(option.sealProfileId()));
                continue;
            }
            validSeals.put(option.sealProfileId(), seal);
            if (!entityIds.contains(seal.signingEntityId())) {
                errors.add("seal %d does not belong to an allowed entity".formatted(seal.id()));
            }
        }
        boolean sealRequired = requiresOurSideSeal(version);
        for (Long entityId : entityIds) {
            long defaultSignerCount = version.signingOptions().signers().stream()
                    .filter(ContractTemplateSignerOption::defaultOption)
                    .map(option -> validAuthorizations.get(option.signingAuthorizationId()))
                    .filter(Objects::nonNull)
                    .filter(authorization -> authorization.signingEntityId().equals(entityId))
                    .count();
            if (defaultSignerCount != 1) {
                errors.add("entity %d must have exactly one default signer".formatted(entityId));
            }
            if (sealRequired) {
                long defaultSealCount = version.signingOptions().seals().stream()
                        .filter(ContractTemplateSealOption::defaultOption)
                        .map(option -> validSeals.get(option.sealProfileId()))
                        .filter(Objects::nonNull)
                        .filter(seal -> seal.signingEntityId().equals(entityId))
                        .count();
                if (defaultSealCount != 1) {
                    errors.add("entity %d must have exactly one default seal".formatted(entityId));
                }
            }
        }
        for (ContractTemplateSealOption option : version.signingOptions().seals()) {
            ContractSealProfile seal = validSeals.get(option.sealProfileId());
            if (seal == null) {
                continue;
            }
            boolean belongsToOptionEntity = entityIds.contains(seal.signingEntityId());
            if (!belongsToOptionEntity) {
                continue;
            }
            if (entityIds.size() == 1 && !seal.signingEntityId().equals(entityIds.iterator().next())) {
                errors.add("seal %d does not belong to entity %d".formatted(
                        seal.id(),
                        entityIds.iterator().next()
                ));
            }
        }
        if (entityIds.size() == 1) {
            Long onlyEntity = entityIds.iterator().next();
            validSeals.values().stream()
                    .filter(seal -> !seal.signingEntityId().equals(onlyEntity))
                    .forEach(seal -> errors.add("seal %d does not belong to entity %d".formatted(
                            seal.id(),
                            onlyEntity
                    )));
        }
    }

    private static void validateOptionShape(ContractTemplateVersion version, List<String> errors) {
        List<ContractTemplateEntityOption> entityOptions = version.signingOptions().entities();
        if (entityOptions.isEmpty()) {
            errors.add("at least one signing entity is required");
            return;
        }
        if (entityOptions.stream().filter(ContractTemplateEntityOption::defaultOption).count() != 1) {
            errors.add("template version must have exactly one default entity");
        }
        Set<Long> entityIds = new HashSet<>();
        for (ContractTemplateEntityOption option : entityOptions) {
            if (!entityIds.add(option.signingEntityId())) {
                errors.add("duplicate signing entity option " + option.signingEntityId());
            }
        }
        Set<Long> authorizationIds = new HashSet<>();
        for (ContractTemplateSignerOption option : version.signingOptions().signers()) {
            if (!authorizationIds.add(option.signingAuthorizationId())) {
                errors.add("duplicate signing authorization option " + option.signingAuthorizationId());
            }
        }
        Set<Long> sealIds = new HashSet<>();
        for (ContractTemplateSealOption option : version.signingOptions().seals()) {
            if (!sealIds.add(option.sealProfileId())) {
                errors.add("duplicate seal option " + option.sealProfileId());
            }
        }
    }

    private static boolean requiresOurSideSeal(ContractTemplateVersion version) {
        Set<String> ourSideSignerKeys = version.signerSchema().stream()
                .filter(ContractSignerDefinition::required)
                .filter(signer -> "OUR_SIDE".equals(signer.source()))
                .map(ContractSignerDefinition::signerKey)
                .collect(java.util.stream.Collectors.toSet());
        return version.signFieldSchema().stream()
                .filter(field -> ourSideSignerKeys.contains(field.signerKey()))
                .anyMatch(field -> field.sealPurpose() != null
                        || field.actionsBySignerType().containsValue(EsignSignAction.ORG_SEAL));
    }

    private static boolean supportsAllSignerTypes(
            ContractSignFieldDefinition field,
            ContractSignerDefinition signer
    ) {
        return signer.allowedSignerTypes().stream()
                .allMatch(type -> isCompatible(type, field.actionsBySignerType().get(type)));
    }

    private static boolean isCompatible(EsignSignerType signerType, EsignSignAction action) {
        if (action == null) {
            return false;
        }
        return switch (signerType) {
            case PERSON -> action == EsignSignAction.PERSON_SIGNATURE;
            case ORGANIZATION -> action == EsignSignAction.ORG_SEAL;
            case LEGAL_REPRESENTATIVE -> action == EsignSignAction.LEGAL_REP_SIGNATURE;
        };
    }
}
