package io.saasforge.ai.application;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.PrincipalType;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public class AiUseCaseManagementApplicationService {

    private final AiUseCaseRepository useCases;
    private final AiPromptTemplateRepository templates;
    private final AiModelProfileRegistry modelProfiles;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public AiUseCaseManagementApplicationService(
            AiUseCaseRepository useCases,
            AiPromptTemplateRepository templates,
            AiModelProfileRegistry modelProfiles,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.useCases = Objects.requireNonNull(useCases, "useCases must not be null");
        this.templates = Objects.requireNonNull(templates, "templates must not be null");
        this.modelProfiles = Objects.requireNonNull(modelProfiles, "modelProfiles must not be null");
        this.objectMapper = objectMapper == null ? new tools.jackson.databind.json.JsonMapper() : objectMapper.rebuild().build();
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional(readOnly = true)
    public List<AiUseCaseManagementViews.UseCaseSummary> list(SecurityContext context) {
        Long appId = appId(context);
        Long tenantId = tenantId(context);
        Map<String, AiUseCase> shared = new LinkedHashMap<>();
        Map<String, AiUseCase> tenant = new LinkedHashMap<>();
        for (AiUseCase useCase : useCases.listVisible(appId, tenantId)) {
            if (useCase.tenantId() == null) {
                shared.putIfAbsent(useCase.useCaseCode(), useCase);
            } else if (tenantId.equals(useCase.tenantId())) {
                tenant.putIfAbsent(useCase.useCaseCode(), useCase);
            }
        }
        return java.util.stream.Stream.concat(shared.keySet().stream(), tenant.keySet().stream())
                .distinct()
                .sorted()
                .map(code -> {
                    AiUseCase tenantRow = tenant.get(code);
                    AiUseCase sharedRow = shared.get(code);
                    AiUseCase effective = tenantRow != null ? tenantRow : sharedRow;
                    return new AiUseCaseManagementViews.UseCaseSummary(
                            effective.useCaseCode(),
                            effective.executionMode(),
                            effective.modelProfileCode(),
                            effective.activeTemplateVersion(),
                            effective.enabled(),
                            tenantRow != null
                                    ? AiUseCaseManagementViews.Scope.TENANT_OVERRIDE
                                    : AiUseCaseManagementViews.Scope.APP_SHARED,
                            tenantRow != null
                    );
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public AiUseCaseManagementViews.UseCaseDetail get(SecurityContext context, String useCaseCode) {
        Long appId = appId(context);
        Long tenantId = tenantId(context);
        String code = requireText(useCaseCode, "useCaseCode");
        Optional<AiUseCase> shared = useCases.findByScope(appId, null, code);
        Optional<AiUseCase> tenant = useCases.findByScope(appId, tenantId, code);
        if (shared.isEmpty() && tenant.isEmpty()) {
            throw AiUseCaseManagementException.notFound("AI use case not found: " + code);
        }
        List<AiPromptTemplate> visibleTemplates = templates.listVisible(appId, tenantId, code);
        return new AiUseCaseManagementViews.UseCaseDetail(
                code,
                shared.map(AiUseCaseManagementViews.UseCaseSnapshot::from).orElse(null),
                tenant.map(AiUseCaseManagementViews.UseCaseSnapshot::from).orElse(null),
                visibleTemplates.stream()
                        .filter(template -> template.tenantId() == null)
                        .map(AiUseCaseManagementViews.TemplateSnapshot::from)
                        .toList(),
                visibleTemplates.stream()
                        .filter(template -> tenantId.equals(template.tenantId()))
                        .map(AiUseCaseManagementViews.TemplateSnapshot::from)
                        .toList()
        );
    }

    @Transactional(readOnly = true)
    public List<AiUseCaseManagementViews.ModelProfileSnapshot> listModelProfiles(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        appId(context);
        tenantId(context);
        return modelProfiles.listAvailable(appId(context)).stream()
                .sorted(Comparator.comparing(profile -> profile.code()))
                .map(profile -> new AiUseCaseManagementViews.ModelProfileSnapshot(
                        profile.code(),
                        profile.providerCode(),
                        profile.modelName(),
                        profile.inputModalities().stream().sorted().toList(),
                        profile.maxInputTokens(),
                        profile.maxOutputTokens()
                ))
                .toList();
    }

    /** Ordinary authoring creates both the owned configuration and its first unpublished prompt. */
    @Transactional
    public AiUseCaseManagementViews.UseCaseDetail create(SecurityContext context, CreateUseCaseCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Long ownerTenantId = ownerTenant(context, command.ownerScope(), "ai:use-case:write");
        Long selectedAppId = appId(context);
        Long actorId = configurationActorId(context);
        if (useCases.findByScopeForUpdate(selectedAppId, ownerTenantId, command.useCaseCode()).isPresent()) {
            throw AiUseCaseManagementException.conflict("AI_USE_CASE_EXISTS", "AI use case already exists in the selected scope");
        }
        validateJsonObject(command.variableSchemaJson(), "variableSchemaJson");
        validateJsonObject(command.outputJsonSchema(), "outputJsonSchema");
        resolveModelProfile(selectedAppId, command.modelProfileCode());
        Instant now = clock.instant();
        // Construct both validated aggregates before the first write; the transaction owns both inserts.
        AiUseCase useCase = new AiUseCase(MybatisPlusIdGenerator.nextId(), selectedAppId, ownerTenantId,
                command.useCaseCode(), command.executionMode(), command.allowRawInput(), command.requiredSensitivePermission(),
                command.modelProfileCode(), 1, true, actorId, actorId, now, now, 0L);
        AiPromptTemplate draft = new AiPromptTemplate(MybatisPlusIdGenerator.nextId(), selectedAppId, ownerTenantId,
                command.useCaseCode(), 1, command.systemPromptTemplate(), command.userPromptTemplate(), command.variableSchemaJson(),
                command.outputJsonSchema(), command.temperature(), command.maxOutputTokens(), AiPromptTemplate.Status.DRAFT,
                actorId, actorId, now, now, 0L);
        try {
            insertUseCase(useCase);
            insertTemplate(draft);
        } catch (DuplicateKeyException duplicate) {
            throw AiUseCaseManagementException.conflict("AI_USE_CASE_EXISTS", "AI use case was concurrently created in the selected scope");
        }
        return get(context, command.useCaseCode());
    }

    @Transactional
    public AiUseCaseManagementViews.UseCaseDetail updateModelProfile(
            SecurityContext context, String useCaseCode, String modelProfileCode, long expectedUseCaseVersionNo
    ) {
        Long actorId = configurationActorId(context);
        Long appId = appId(context);
        Long tenantId = tenantId(context);
        String code = requireText(useCaseCode, "useCaseCode");
        String profileCode = requireText(modelProfileCode, "modelProfileCode");
        if (expectedUseCaseVersionNo < 0) {
            throw new IllegalArgumentException("expectedUseCaseVersionNo must not be negative");
        }
        AiUseCase useCase = requireTenantUseCase(appId, tenantId, code);
        requireExpectedVersion(useCase.versionNo(), expectedUseCaseVersionNo, "use case");
        resolveModelProfile(appId, profileCode);
        if (!profileCode.equals(useCase.modelProfileCode())) {
            saveUseCase(new AiUseCase(useCase.id(), appId, tenantId, code, useCase.executionMode(),
                    useCase.allowRawInput(), useCase.requiredSensitivePermission(), profileCode,
                    useCase.activeTemplateVersion(), useCase.enabled(), useCase.createdBy(), actorId,
                    useCase.createdAt(), clock.instant(), useCase.versionNo()));
        }
        return get(context, code);
    }

    @Transactional
    public AiUseCaseManagementViews.UseCaseDetail createTenantOverride(SecurityContext context, String useCaseCode) {
        Long actorId = configurationActorId(context);
        Long appId = appId(context);
        Long tenantId = tenantId(context);
        String code = requireText(useCaseCode, "useCaseCode");
        if (useCases.findByScope(appId, tenantId, code).isPresent()) {
            throw AiUseCaseManagementException.conflict(
                    "AI_USE_CASE_OVERRIDE_EXISTS",
                    "tenant override already exists: " + code
            );
        }
        AiUseCase shared = useCases.findByScope(appId, null, code)
                .orElseThrow(() -> AiUseCaseManagementException.notFound("AI use case not found: " + code));
        AiPromptTemplate source = templates.findEffectiveActive(
                        appId,
                        tenantId,
                        code,
                        shared.activeTemplateVersion()
                )
                .orElseThrow(() -> AiUseCaseManagementException.notFound(
                        "active prompt template not found: " + code + "@" + shared.activeTemplateVersion()
                ));
        Instant now = clock.instant();
        insertUseCase(copyUseCase(shared, tenantId, actorId, now));
        int ordinal=templates.listVisible(appId,tenantId,code).stream().filter(value->Objects.equals(tenantId,value.tenantId()))
                .mapToInt(AiPromptTemplate::templateVersion).max().orElse(0)+1;
        insertTemplate(copyTemplate(source, tenantId, ordinal, AiPromptTemplate.Status.DRAFT, actorId, now));
        return get(context, code);
    }

@Transactional
    public AiUseCaseManagementViews.UseCaseDetail createDraft(SecurityContext context, String useCaseCode) {
        return createDraftForOwner(context, tenantId(context), useCaseCode);
    }

    @Transactional
    public AiUseCaseManagementViews.UseCaseDetail createDraft(SecurityContext context, MetadataScope scope, String useCaseCode) {
        return createDraftForOwner(context, ownerTenant(context, scope, "ai:use-case:write"), useCaseCode);
    }

    private AiUseCaseManagementViews.UseCaseDetail createDraftForOwner(SecurityContext context, Long tenantId, String useCaseCode) {
        Long actorId = configurationActorId(context);
        Long appId = appId(context);
        String code = requireText(useCaseCode, "useCaseCode");
        AiUseCase tenantUseCase = requireTenantUseCase(appId, tenantId, code);
        List<AiPromptTemplate> tenantTemplates = templates.listVisible(appId, tenantId(context), code).stream()
                .filter(template -> Objects.equals(tenantId, template.tenantId()))
                .toList();
        if (tenantTemplates.stream().anyMatch(template -> template.status() == AiPromptTemplate.Status.DRAFT)) {
            throw AiUseCaseManagementException.conflict(
                    "AI_PROMPT_TEMPLATE_DRAFT_EXISTS",
                    "tenant prompt draft already exists: " + code
            );
        }
        AiPromptTemplate source = tenantTemplates.stream()
                .filter(template -> template.status() == AiPromptTemplate.Status.ACTIVE)
                .findFirst()
                .or(() -> tenantId == null
                        ? templates.findByScope(appId, null, code, tenantUseCase.activeTemplateVersion())
                        : templates.findEffectiveActive(appId, tenantId, code, tenantUseCase.activeTemplateVersion()))
                .orElseThrow(() -> AiUseCaseManagementException.notFound(
                        "source prompt template not found: " + code
                ));
        int nextVersion = tenantTemplates.stream()
                .mapToInt(AiPromptTemplate::templateVersion)
                .max()
                .orElse(0) + 1;
        insertTemplate(copyTemplate(source, tenantId, nextVersion, AiPromptTemplate.Status.DRAFT, actorId, clock.instant()));
        return get(context, code);
    }

    @Transactional
    public AiUseCaseManagementViews.UseCaseDetail saveDraft(SecurityContext context, SaveDraftCommand command) {
        return saveDraftForOwner(context, tenantId(context), command);
    }

    @Transactional
    public AiUseCaseManagementViews.UseCaseDetail saveDraft(SecurityContext context, MetadataScope scope, SaveDraftCommand command) {
        return saveDraftForOwner(context, ownerTenant(context, scope, "ai:use-case:write"), command);
    }

    private AiUseCaseManagementViews.UseCaseDetail saveDraftForOwner(SecurityContext context, Long tenantId, SaveDraftCommand command) {
        Long actorId = configurationActorId(context);
        Objects.requireNonNull(command, "command must not be null");
        Long appId = appId(context);
        AiUseCase tenantUseCase = requireTenantUseCase(appId, tenantId, command.useCaseCode());
        requireExpectedVersion(tenantUseCase.versionNo(), command.expectedUseCaseVersionNo(), "use case");
        AiPromptTemplate draft = templates.listVisible(appId, tenantId(context), command.useCaseCode()).stream()
                .filter(template -> Objects.equals(tenantId, template.tenantId()))
                .filter(template -> template.status() == AiPromptTemplate.Status.DRAFT)
                .findFirst()
                .orElseThrow(() -> AiUseCaseManagementException.notFound(
                        "tenant prompt draft not found: " + command.useCaseCode()
                ));
        requireExpectedVersion(draft.versionNo(), command.expectedTemplateVersionNo(), "prompt template");
        validateJsonObject(command.variableSchemaJson(), "variableSchemaJson");
        validateJsonObject(command.outputJsonSchema(), "outputJsonSchema");
        resolveModelProfile(appId, command.modelProfileCode());
        Instant now = clock.instant();
        saveUseCase(new AiUseCase(tenantUseCase.id(), appId,
                tenantId,
                tenantUseCase.useCaseCode(),
                command.executionMode(),
                command.allowRawInput(),
                command.requiredSensitivePermission(),
                command.modelProfileCode(),
                tenantUseCase.activeTemplateVersion(),
                tenantUseCase.enabled(),
                tenantUseCase.createdBy(),
                actorId,
                tenantUseCase.createdAt(),
                now,
                tenantUseCase.versionNo()));
        saveTemplate(new AiPromptTemplate(draft.id(),
                appId,
                tenantId,
                draft.useCaseCode(),
                draft.templateVersion(),
                command.systemPromptTemplate(),
                command.userPromptTemplate(),
                command.variableSchemaJson(),
                command.outputJsonSchema(),
                command.temperature(),
                command.maxOutputTokens(),
                AiPromptTemplate.Status.DRAFT,
                draft.createdBy(),
                actorId,
                draft.createdAt(),
                now,
                draft.versionNo()
        ));
        return get(context, command.useCaseCode());
    }

    @Transactional
    public AiUseCaseManagementViews.UseCaseDetail activate(
            SecurityContext context,
            String useCaseCode,
            int templateVersion,
            long expectedUseCaseVersionNo,
            long expectedTemplateVersionNo
    ) {
        return activateForOwner(context, tenantId(context), useCaseCode, templateVersion,
                expectedUseCaseVersionNo, expectedTemplateVersionNo);
    }

    @Transactional
    public AiUseCaseManagementViews.UseCaseDetail activate(SecurityContext context, MetadataScope scope,
            String useCaseCode, int templateVersion, long expectedUseCaseVersionNo, long expectedTemplateVersionNo) {
        return activateForOwner(context, ownerTenant(context, scope, "ai:use-case:publish"), useCaseCode,
                templateVersion, expectedUseCaseVersionNo, expectedTemplateVersionNo);
    }

    private AiUseCaseManagementViews.UseCaseDetail activateForOwner(SecurityContext context, Long tenantId,
            String useCaseCode, int templateVersion, long expectedUseCaseVersionNo, long expectedTemplateVersionNo) {
        Long actorId = configurationActorId(context);
        Long appId = appId(context);
        String code = requireText(useCaseCode, "useCaseCode");
        AiUseCase tenantUseCase = requireTenantUseCase(appId, tenantId, code);
        requireExpectedVersion(tenantUseCase.versionNo(), expectedUseCaseVersionNo, "use case");
        AiPromptTemplate draft = templates.findByScope(appId, tenantId, code, templateVersion)
                .orElseThrow(() -> AiUseCaseManagementException.notFound(
                        "tenant prompt template not found: " + code + "@" + templateVersion
                ));
        if (draft.status() != AiPromptTemplate.Status.DRAFT) {
            throw AiUseCaseManagementException.conflict(
                    "AI_PROMPT_TEMPLATE_NOT_DRAFT",
                    "only DRAFT prompt templates can be activated"
            );
        }
        requireExpectedVersion(draft.versionNo(), expectedTemplateVersionNo, "prompt template");
        Instant now = clock.instant();
        templates.findActiveByScope(appId, tenantId, code)
                .filter(active -> active.templateVersion() != draft.templateVersion())
                .ifPresent(active -> saveTemplate(active.retire(actorId, now)));
        saveTemplate(new AiPromptTemplate(draft.id(),
                draft.appId(),
                draft.tenantId(),
                draft.useCaseCode(),
                draft.templateVersion(),
                draft.systemPromptTemplate(),
                draft.userPromptTemplate(),
                draft.variableSchemaJson(),
                draft.outputJsonSchema(),
                draft.temperature(),
                draft.maxOutputTokens(),
                AiPromptTemplate.Status.ACTIVE,
                draft.createdBy(),
                actorId,
                draft.createdAt(),
                now,
                draft.versionNo()
        ));
        saveUseCase(new AiUseCase(tenantUseCase.id(), tenantUseCase.appId(),
                tenantUseCase.tenantId(),
                tenantUseCase.useCaseCode(),
                tenantUseCase.executionMode(),
                tenantUseCase.allowRawInput(),
                tenantUseCase.requiredSensitivePermission(),
                tenantUseCase.modelProfileCode(),
                draft.templateVersion(),
                tenantUseCase.enabled(),
                tenantUseCase.createdBy(),
                actorId,
                tenantUseCase.createdAt(),
                now,
                tenantUseCase.versionNo()));
        return get(context, code);
    }

    @Transactional
    public AiUseCaseManagementViews.UseCaseDetail setEnabled(
            SecurityContext context,
            String useCaseCode,
            boolean enabled,
            long expectedUseCaseVersionNo
    ) {
        Long actorId = configurationActorId(context);
        Long appId = appId(context);
        Long tenantId = tenantId(context);
        AiUseCase tenantUseCase = requireTenantUseCase(appId, tenantId, requireText(useCaseCode, "useCaseCode"));
        requireExpectedVersion(tenantUseCase.versionNo(), expectedUseCaseVersionNo, "use case");
        saveUseCase(new AiUseCase(tenantUseCase.id(), tenantUseCase.appId(),
                tenantUseCase.tenantId(),
                tenantUseCase.useCaseCode(),
                tenantUseCase.executionMode(),
                tenantUseCase.allowRawInput(),
                tenantUseCase.requiredSensitivePermission(),
                tenantUseCase.modelProfileCode(),
                tenantUseCase.activeTemplateVersion(),
                enabled,
                tenantUseCase.createdBy(),
                actorId,
                tenantUseCase.createdAt(),
                clock.instant(),
                tenantUseCase.versionNo()));
        return get(context, tenantUseCase.useCaseCode());
    }

    @Transactional
    public void deleteTenantOverride(SecurityContext context, String useCaseCode, long expectedUseCaseVersionNo) {
        Long actorId=configurationActorId(context);
        Long appId = appId(context);
        Long tenantId = tenantId(context);
        AiUseCase tenantUseCase = requireTenantUseCase(appId, tenantId, requireText(useCaseCode, "useCaseCode"));
        requireExpectedVersion(tenantUseCase.versionNo(), expectedUseCaseVersionNo, "use case");
        for(var active:templates.listVisible(appId,tenantId,tenantUseCase.useCaseCode()).stream()
                .filter(value->Objects.equals(tenantId,value.tenantId()) && value.status()==AiPromptTemplate.Status.ACTIVE).toList()) {
            saveTemplate(active.retire(actorId,clock.instant()));
        }
        if (!useCases.delete(tenantUseCase)) {
            throw AiUseCaseManagementException.conflict(
                    "AI_USE_CASE_VERSION_CONFLICT",
                    "tenant override was modified concurrently"
            );
        }
        templates.deleteDraftsByScope(appId, tenantId, tenantUseCase.useCaseCode());
    }

    private AiUseCase requireTenantUseCase(Long appId, Long tenantId, String useCaseCode) {
        return useCases.findByScopeForUpdate(appId, tenantId, useCaseCode)
                .orElseThrow(() -> AiUseCaseManagementException.notFound(
                        "tenant override not found: " + useCaseCode
                ));
    }

    private void insertUseCase(AiUseCase useCase) {
        useCases.insert(useCase);
    }

    private void insertTemplate(AiPromptTemplate template) {
        templates.insert(template);
    }

    private void saveUseCase(AiUseCase useCase) {
        try {
            useCases.update(useCase);
        } catch (OptimisticLockingFailureException | IllegalArgumentException exception) {
            throw wrapWriteFailure(exception, "use case");
        }
    }

    private void saveTemplate(AiPromptTemplate template) {
        try {
            templates.update(template);
        } catch (OptimisticLockingFailureException | IllegalArgumentException exception) {
            throw wrapWriteFailure(exception, "prompt template");
        }
    }

    private static RuntimeException wrapWriteFailure(RuntimeException exception, String subject) {
        if (exception instanceof OptimisticLockingFailureException) {
            return AiUseCaseManagementException.conflict(
                    "AI_USE_CASE_VERSION_CONFLICT",
                    subject + " was modified concurrently"
            );
        }
        if (exception instanceof IllegalArgumentException illegalArgumentException) {
            return AiUseCaseManagementException.badRequest(
                    "AI_USE_CASE_INVALID",
                    illegalArgumentException.getMessage()
            );
        }
        return exception;
    }

    private AiUseCase copyUseCase(AiUseCase shared, Long tenantId, Long actorId, Instant now) {
        return new AiUseCase(MybatisPlusIdGenerator.nextId(), shared.appId(),
                tenantId,
                shared.useCaseCode(),
                shared.executionMode(),
                shared.allowRawInput(),
                shared.requiredSensitivePermission(),
                shared.modelProfileCode(),
                shared.activeTemplateVersion(),
                shared.enabled(),
                actorId,
                actorId,
                now,
                now,
                0L);
    }

    private static AiPromptTemplate copyTemplate(
            AiPromptTemplate source,
            Long tenantId,
            int templateVersion,
            AiPromptTemplate.Status status,
            Long actorId,
            Instant now
    ) {
        return new AiPromptTemplate(MybatisPlusIdGenerator.nextId(),
                source.appId(),
                tenantId,
                source.useCaseCode(),
                templateVersion,
                source.systemPromptTemplate(),
                source.userPromptTemplate(),
                source.variableSchemaJson(),
                source.outputJsonSchema(),
                source.temperature(),
                source.maxOutputTokens(),
                status,
                actorId,
                actorId,
                now,
                now,
                0L
        );
    }

    private void resolveModelProfile(Long appId, String modelProfileCode) {
        try {
            modelProfiles.resolve(appId, modelProfileCode);
        } catch (RuntimeException exception) {
            throw AiUseCaseManagementException.badRequest(
                    "AI_MODEL_PROFILE_INVALID",
                    exception.getMessage()
            );
        }
    }

    private void validateJsonObject(String json, String fieldName) {
        try {
            JsonNode node = objectMapper.readTree(requireText(json, fieldName));
            if (node == null || !node.isObject()) {
                throw AiUseCaseManagementException.badRequest(
                        "AI_USE_CASE_INVALID",
                        fieldName + " must be a JSON object"
                );
            }
        } catch (JacksonException exception) {
            throw AiUseCaseManagementException.badRequest(
                    "AI_USE_CASE_INVALID",
                    fieldName + " must be valid JSON"
            );
        }
    }

    private static void requireExpectedVersion(Long actual, long expected, String subject) {
        long current = Objects.requireNonNull(actual, "versionNo must not be null");
        if (current != expected) {
            throw AiUseCaseManagementException.conflict(
                    "AI_USE_CASE_VERSION_CONFLICT",
                    subject + " was modified concurrently"
            );
        }
    }

    private static Long ownerTenant(SecurityContext context, MetadataScope scope, String permission) {
        configurationActorId(context);
        new io.saasforge.metadata.MetadataOwner(scope, context.appId(), scope == MetadataScope.TENANT ? context.tenantId() : null)
                .requireSupported(java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT));
        if (context.authMethod() != io.saasforge.security.AuthenticationMethod.BEARER
                || !context.hasPermission(permission)
                || !context.hasDataScope("ai:use-case", io.saasforge.security.DataScopeType.ALL)
                || scope == MetadataScope.APP && !"ADMIN".equals(context.tenantContext().tenantType())) {
            throw AiUseCaseManagementException.forbidden("AI_CONFIG_ACCESS_DENIED", "AI configuration permission required");
        }
        return scope == MetadataScope.APP ? null : tenantId(context);
    }

    private static Long appId(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        return Objects.requireNonNull(context.appId(), "appId must not be null");
    }

    private static Long configurationActorId(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.actor().actorType() != PrincipalType.SYS_USER) {
            throw AiUseCaseManagementException.forbidden("AI_CONFIG_ACTOR_DENIED",
                    "AI configuration requires a registered system user");
        }
        return context.actor().actorId();
    }

    private static Long tenantId(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        return Objects.requireNonNull(context.tenantId(), "tenantId must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    public record CreateUseCaseCommand(
            MetadataScope ownerScope,
            String useCaseCode,
            AiExecutionMode executionMode,
            boolean allowRawInput,
            String requiredSensitivePermission,
            String modelProfileCode,
            String systemPromptTemplate,
            String userPromptTemplate,
            String variableSchemaJson,
            String outputJsonSchema,
            BigDecimal temperature,
            int maxOutputTokens
    ) {
        public CreateUseCaseCommand {
            if (ownerScope == null) throw new IllegalArgumentException("ownerScope is required");
            useCaseCode = requireText(useCaseCode, "useCaseCode");
            if (executionMode == null) throw new IllegalArgumentException("executionMode is required");
            modelProfileCode = requireText(modelProfileCode, "modelProfileCode");
            systemPromptTemplate = requireText(systemPromptTemplate, "systemPromptTemplate");
            userPromptTemplate = requireText(userPromptTemplate, "userPromptTemplate");
            variableSchemaJson = requireText(variableSchemaJson, "variableSchemaJson");
            outputJsonSchema = requireText(outputJsonSchema, "outputJsonSchema");
            if (temperature == null) throw new IllegalArgumentException("temperature is required");
            if (maxOutputTokens < 1) throw new IllegalArgumentException("maxOutputTokens must be at least 1");
        }
    }

    public record SaveDraftCommand(
            String useCaseCode,
            AiExecutionMode executionMode,
            boolean allowRawInput,
            String requiredSensitivePermission,
            String modelProfileCode,
            String systemPromptTemplate,
            String userPromptTemplate,
            String variableSchemaJson,
            String outputJsonSchema,
            BigDecimal temperature,
            int maxOutputTokens,
            long expectedUseCaseVersionNo,
            long expectedTemplateVersionNo
    ) {

        public SaveDraftCommand {
            useCaseCode = requireText(useCaseCode, "useCaseCode");
            Objects.requireNonNull(executionMode, "executionMode must not be null");
            modelProfileCode = requireText(modelProfileCode, "modelProfileCode");
            systemPromptTemplate = requireText(systemPromptTemplate, "systemPromptTemplate");
            userPromptTemplate = requireText(userPromptTemplate, "userPromptTemplate");
            variableSchemaJson = requireText(variableSchemaJson, "variableSchemaJson");
            outputJsonSchema = requireText(outputJsonSchema, "outputJsonSchema");
            Objects.requireNonNull(temperature, "temperature must not be null");
            if (expectedUseCaseVersionNo < 0 || expectedTemplateVersionNo < 0) {
                throw new IllegalArgumentException("expected version must not be negative");
            }
        }
    }
}
