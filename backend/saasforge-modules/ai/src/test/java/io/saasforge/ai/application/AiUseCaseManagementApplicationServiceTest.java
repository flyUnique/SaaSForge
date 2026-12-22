package io.saasforge.ai.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiUseCaseManagementApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-31T15:00:00Z");
    private static final String USE_CASE = "document-summary";

    private final InMemoryUseCaseRepository useCases = new InMemoryUseCaseRepository();
    private final InMemoryTemplateRepository templates = new InMemoryTemplateRepository();
    private final AiUseCaseManagementApplicationService service = new AiUseCaseManagementApplicationService(
            useCases,
            templates,
            new StaticProfileRegistry(),
            new tools.jackson.databind.json.JsonMapper(),
            Clock.fixed(NOW, ZoneOffset.UTC)
    );

    @BeforeEach
    void seedShared() {
        useCases.insert(sharedUseCase(1L, 1, true));
        templates.insert(sharedTemplate(1L, 1, "shared system"));
        useCases.insert(sharedUseCase(2L, 2, true));
        templates.insert(sharedTemplate(2L, 2, "app2 system"));
    }

    @Test
    void configurationCannotBeMaintainedByCustomerActors() {
        var customer = new SecurityContext(
                new TenantContext(101L, "tenant-101", "TCSP", "Tenant", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 77L, "Customer", null),
                Set.of(), Set.of(), List.of(), "customer-maintenance");

        assertThatThrownBy(() -> service.createTenantOverride(customer, USE_CASE))
                .isInstanceOf(AiUseCaseManagementException.class)
                .extracting("errorCode").isEqualTo("AI_CONFIG_ACTOR_DENIED");
        assertThat(useCases.findByScope(1L, 101L, USE_CASE)).isEmpty();
        assertThat(templates.findByScope(1L, 101L, USE_CASE, 1)).isEmpty();
    }

    @Test
    void everyConfigurationMutationRejectsSystemExecutionBeforeChangingRows() {
        service.createTenantOverride(context(1L, 101L), USE_CASE);
        var system = SecurityContext.systemExecution(
                new TenantContext(101L, "tenant-101", "TCSP", "Tenant", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                "system-maintenance", "test:AiUseCaseManagementApplicationServiceTest");
        var useCaseBefore = useCases.findByScope(1L, 101L, USE_CASE).orElseThrow();
        var templateBefore = templates.findByScope(1L, 101L, USE_CASE, 1).orElseThrow();
        var command = new AiUseCaseManagementApplicationService.SaveDraftCommand(USE_CASE,
                AiExecutionMode.SYNC, false, null, "structured-default", "system", "user", "{}", "{}",
                BigDecimal.ZERO, 100, 0L, 0L);
        for (Runnable mutation : List.<Runnable>of(
                () -> service.createTenantOverride(system, USE_CASE),
                () -> service.createDraft(system, USE_CASE),
                () -> service.saveDraft(system, command),
                () -> service.updateModelProfile(system, USE_CASE, "alternate", 0L),
                () -> service.activate(system, USE_CASE, 1, 0L, 0L),
                () -> service.setEnabled(system, USE_CASE, false, 0L),
                () -> service.deleteTenantOverride(system, USE_CASE, 0L))) {
            assertThatThrownBy(mutation::run).isInstanceOf(AiUseCaseManagementException.class)
                    .extracting("errorCode").isEqualTo("AI_CONFIG_ACTOR_DENIED");
            assertThat(useCases.findByScope(1L, 101L, USE_CASE)).contains(useCaseBefore);
            assertThat(templates.findByScope(1L, 101L, USE_CASE, 1)).contains(templateBefore);
        }
    }

    @Test
    void listsMergedUseCasesWithoutCrossingApps() {
        service.createTenantOverride(context(1L, 101L), USE_CASE);

        List<AiUseCaseManagementViews.UseCaseSummary> app1 = service.list(context(1L, 101L));
        assertThat(app1).extracting(AiUseCaseManagementViews.UseCaseSummary::useCaseCode).containsExactly(USE_CASE);
        assertThat(app1.getFirst().scope()).isEqualTo(AiUseCaseManagementViews.Scope.TENANT_OVERRIDE);
        assertThat(app1.getFirst().hasTenantOverride()).isTrue();

        List<AiUseCaseManagementViews.UseCaseSummary> app2 = service.list(context(2L, 101L));
        assertThat(app2).hasSize(1);
        assertThat(app2.getFirst().scope()).isEqualTo(AiUseCaseManagementViews.Scope.APP_SHARED);
        assertThat(app2.getFirst().activeTemplateVersion()).isEqualTo(2);

        List<AiUseCaseManagementViews.UseCaseSummary> otherTenant = service.list(context(1L, 202L));
        assertThat(otherTenant.getFirst().scope()).isEqualTo(AiUseCaseManagementViews.Scope.APP_SHARED);
    }

    @Test
    void createOverrideCopiesTenantDraftAndKeepsSharedRuntimeUntilActivate() {
        AiUseCaseManagementViews.UseCaseDetail detail = service.createTenantOverride(context(1L, 101L), USE_CASE);

        assertThat(detail.tenantUseCase()).isNotNull();
        assertThat(detail.tenantUseCase().activeTemplateVersion()).isEqualTo(1);
        assertThat(detail.tenantTemplates()).hasSize(1);
        assertThat(detail.tenantTemplates().getFirst().status()).isEqualTo(AiPromptTemplate.Status.DRAFT);
        assertThat(detail.tenantTemplates().getFirst().systemPromptTemplate()).isEqualTo("shared system");
        assertThat(useCases.findEffectiveEnabled(1L, 101L, USE_CASE)).isPresent();
        assertThat(templates.findEffectiveActive(1L, 101L, USE_CASE, 1))
                .hasValueSatisfying(template -> assertThat(template.tenantId()).isNull());
    }

    @Test
    void createOverrideRejectsMissingSharedAndExistingOverride() {
        assertThatThrownBy(() -> service.createTenantOverride(context(1L, 101L), "missing-code"))
                .isInstanceOf(AiUseCaseManagementException.class)
                .extracting("errorCode")
                .isEqualTo("AI_USE_CASE_NOT_FOUND");

        service.createTenantOverride(context(1L, 101L), USE_CASE);
        assertThatThrownBy(() -> service.createTenantOverride(context(1L, 101L), USE_CASE))
                .isInstanceOf(AiUseCaseManagementException.class)
                .extracting("errorCode")
                .isEqualTo("AI_USE_CASE_OVERRIDE_EXISTS");
    }

    @Test
    void saveDraftUpdatesOnlyTenantRowsAndActivateSwitchesRuntimeTemplate() {
        SecurityContext context = context(1L, 101L);
        service.createTenantOverride(context, USE_CASE);
        AiUseCaseManagementViews.UseCaseDetail before = service.get(context, USE_CASE);

        service.saveDraft(context, saveDraftCommand(
                before,
                "tenant system",
                """
                        {"type":"object","properties":{"document":{"type":"string"}}}
                        """
        ));
        AiUseCaseManagementViews.UseCaseDetail saved = service.get(context, USE_CASE);
        assertThat(saved.sharedTemplates().getFirst().systemPromptTemplate()).isEqualTo("shared system");
        assertThat(saved.tenantTemplates().getFirst().systemPromptTemplate()).isEqualTo("tenant system");
        assertThat(saved.tenantTemplates().getFirst().status()).isEqualTo(AiPromptTemplate.Status.DRAFT);

        service.activate(
                context,
                USE_CASE,
                1,
                saved.tenantUseCase().versionNo(),
                saved.tenantTemplates().getFirst().versionNo()
        );
        assertThat(templates.findEffectiveActive(1L, 101L, USE_CASE, 1))
                .hasValueSatisfying(template -> {
                    assertThat(template.tenantId()).isEqualTo(101L);
                    assertThat(template.systemPromptTemplate()).isEqualTo("tenant system");
                    assertThat(template.status()).isEqualTo(AiPromptTemplate.Status.ACTIVE);
                });
        assertThat(useCases.findByScope(1L, 101L, USE_CASE))
                .hasValueSatisfying(useCase -> assertThat(useCase.activeTemplateVersion()).isEqualTo(1));
    }

    @Test
    void saveDraftRejectsStaleVersionAndSharedMutationAttemptsAreImpossible() {
        SecurityContext context = context(1L, 101L);
        service.createTenantOverride(context, USE_CASE);
        AiUseCaseManagementViews.UseCaseDetail detail = service.get(context, USE_CASE);
        assertThatThrownBy(() -> service.saveDraft(context, new AiUseCaseManagementApplicationService.SaveDraftCommand(USE_CASE,
                AiExecutionMode.SYNC,
                false,
                null,
                "structured-default",
                "x",
                "user {{document}}",
                "{}",
                "{\"type\":\"object\"}",
                new BigDecimal("0.2"),
                400,
                99L,
                detail.tenantTemplates().getFirst().versionNo())))
                .isInstanceOf(AiUseCaseManagementException.class)
                .extracting("errorCode")
                .isEqualTo("AI_USE_CASE_VERSION_CONFLICT");
        assertThat(useCases.findByScope(1L, null, USE_CASE))
                .hasValueSatisfying(useCase -> assertThat(useCase.tenantId()).isNull());
    }

    @Test
    void disableShieldsSharedAndDeleteRestoresShared() {
        SecurityContext context = context(1L, 101L);
        service.createTenantOverride(context, USE_CASE);
        AiUseCaseManagementViews.UseCaseDetail created = service.get(context, USE_CASE);
        service.setEnabled(context, USE_CASE, false, created.tenantUseCase().versionNo());
        assertThat(useCases.findEffectiveEnabled(1L, 101L, USE_CASE)).isEmpty();
        assertThat(useCases.findEffectiveEnabled(1L, 202L, USE_CASE)).isPresent();

        AiUseCaseManagementViews.UseCaseDetail disabled = service.get(context, USE_CASE);
        service.deleteTenantOverride(context, USE_CASE, disabled.tenantUseCase().versionNo());
        assertThat(useCases.findByScope(1L, 101L, USE_CASE)).isEmpty();
        assertThat(templates.listVisible(1L, 101L, USE_CASE))
                .allMatch(template -> template.tenantId() == null);
        assertThat(useCases.findEffectiveEnabled(1L, 101L, USE_CASE))
                .hasValueSatisfying(useCase -> assertThat(useCase.tenantId()).isNull());
    }

    @Test
    void listModelProfilesIncludesSelectionMetadataWithoutCredentials() {
        List<AiUseCaseManagementViews.ModelProfileSnapshot> profiles = service.listModelProfiles(context(1L, 101L));
        assertThat(profiles).extracting(AiUseCaseManagementViews.ModelProfileSnapshot::code)
                .containsExactly("alternate", "structured-default");
        assertThat(AiUseCaseManagementViews.ModelProfileSnapshot.class.getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName)
                .contains("providerCode", "modelName", "inputModalities")
                .doesNotContain("apiKey", "baseUrl", "headers");
    }

    @Test
    void switchesTenantModelWithoutDraftAndPreservesOtherAppsAndTenants() {
        var target = context(1L, 101L);
        service.createTenantOverride(target, USE_CASE);
        service.createTenantOverride(context(2L, 101L), USE_CASE);
        service.createTenantOverride(context(1L, 202L), USE_CASE);
        service.activate(target, USE_CASE, 1, 0L, 0L);
        var before = service.get(target, USE_CASE);

        var changed = service.updateModelProfile(target, USE_CASE, "alternate", before.tenantUseCase().versionNo());

        assertThat(changed.tenantUseCase().modelProfileCode()).isEqualTo("alternate");
        assertThat(changed.tenantUseCase().versionNo()).isEqualTo(before.tenantUseCase().versionNo() + 1);
        assertThat(changed.tenantTemplates()).isEqualTo(before.tenantTemplates());
        assertThat(changed.sharedUseCase()).isEqualTo(before.sharedUseCase());
        assertThat(useCases.findEffectiveEnabled(1L, 101L, USE_CASE).orElseThrow().modelProfileCode()).isEqualTo("alternate");
        assertThat(useCases.findByScope(1L, 101L, USE_CASE).orElseThrow().updatedBy()).isEqualTo(100L);
        assertThat(service.get(context(2L, 101L), USE_CASE).tenantUseCase().modelProfileCode()).isEqualTo("structured-default");
        assertThat(service.get(context(1L, 202L), USE_CASE).tenantUseCase().modelProfileCode()).isEqualTo("structured-default");
    }

    @Test
    void modelSwitchRejectsStaleVersionUnknownProfileAndMissingOverrideWithoutChangingRows() {
        var context = context(1L, 101L);
        assertThatThrownBy(() -> service.updateModelProfile(context, USE_CASE, "alternate", 0L))
                .isInstanceOf(AiUseCaseManagementException.class).extracting("errorCode").isEqualTo("AI_USE_CASE_NOT_FOUND");
        service.createTenantOverride(context, USE_CASE);
        var before = service.get(context, USE_CASE);
        assertThatThrownBy(() -> service.updateModelProfile(context, USE_CASE, "missing", 0L))
                .isInstanceOf(AiUseCaseManagementException.class).extracting("errorCode").isEqualTo("AI_MODEL_PROFILE_INVALID");
        assertThatThrownBy(() -> service.updateModelProfile(context, USE_CASE, "alternate", 1L))
                .isInstanceOf(AiUseCaseManagementException.class).extracting("errorCode").isEqualTo("AI_USE_CASE_VERSION_CONFLICT");
        assertThat(service.get(context, USE_CASE)).isEqualTo(before);
    }

    @Test
    void createDraftAfterActivateCopiesTenantActiveAsNextVersion() {
        SecurityContext context = context(1L, 101L);
        service.createTenantOverride(context, USE_CASE);
        AiUseCaseManagementViews.UseCaseDetail created = service.get(context, USE_CASE);
        service.activate(
                context,
                USE_CASE,
                1,
                created.tenantUseCase().versionNo(),
                created.tenantTemplates().getFirst().versionNo()
        );
        service.createDraft(context, USE_CASE);
        AiUseCaseManagementViews.UseCaseDetail after = service.get(context, USE_CASE);
        assertThat(after.tenantTemplates()).hasSize(2);
        assertThat(after.tenantTemplates())
                .anyMatch(template -> template.templateVersion() == 2 && template.status() == AiPromptTemplate.Status.DRAFT);
        assertThatThrownBy(() -> service.createDraft(context, USE_CASE))
                .extracting("errorCode")
                .isEqualTo("AI_PROMPT_TEMPLATE_DRAFT_EXISTS");
    }

    @Test
    void explicitlyPublishesAppDraftWithoutChangingOtherAppOrTenantOverride() {
        var operator = appOperator(1L);
        service.createTenantOverride(context(1L, 101L), USE_CASE);
        service.createDraft(operator, io.saasforge.metadata.MetadataScope.APP, USE_CASE);
        var draft = templates.findByScope(1L, null, USE_CASE, 2).orElseThrow();
        service.activate(operator, io.saasforge.metadata.MetadataScope.APP, USE_CASE,
                2, 0L, draft.versionNo());
        assertThat(templates.findByScope(1L, null, USE_CASE, 2).orElseThrow().status())
                .isEqualTo(AiPromptTemplate.Status.ACTIVE);
        assertThat(templates.findByScope(1L, null, USE_CASE, 1).orElseThrow().status())
                .isEqualTo(AiPromptTemplate.Status.RETIRED);
        assertThat(useCases.findByScope(1L, null, USE_CASE).orElseThrow().activeTemplateVersion()).isEqualTo(2);
        assertThat(templates.findByScope(2L, null, USE_CASE, 2).orElseThrow().systemPromptTemplate()).isEqualTo("app2 system");
        assertThat(templates.findByScope(1L, 101L, USE_CASE, 1).orElseThrow().status()).isEqualTo(AiPromptTemplate.Status.DRAFT);
    }

    @Test
    void appPublicationRequiresExplicitAdminPermissionAndRejectsStaleDraft() {
        assertThatThrownBy(() -> service.createDraft(context(1L, 101L),
                io.saasforge.metadata.MetadataScope.APP, USE_CASE))
                .isInstanceOf(AiUseCaseManagementException.class);
        var operator = appOperator(1L);
        service.createDraft(operator, io.saasforge.metadata.MetadataScope.APP, USE_CASE);
        assertThatThrownBy(() -> service.activate(operator, io.saasforge.metadata.MetadataScope.APP,
                USE_CASE, 2, 0L, 99L)).isInstanceOf(AiUseCaseManagementException.class)
                .extracting("errorCode").isEqualTo("AI_USE_CASE_VERSION_CONFLICT");
        assertThat(useCases.findByScope(1L, null, USE_CASE).orElseThrow().activeTemplateVersion()).isEqualTo(1);
        assertThat(templates.findByScope(1L, null, USE_CASE, 2).orElseThrow().status()).isEqualTo(AiPromptTemplate.Status.DRAFT);
    }

    private static SecurityContext appOperator(Long appId) {
        return new SecurityContext(new TenantContext(101L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(appId, "app-" + appId, "App", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 100L, "Publisher", "INTERNAL"),
                Set.of("OPS"), Set.of("ai:use-case:read", "ai:use-case:write", "ai:use-case:publish"),
                List.of(new io.saasforge.security.SecurityDataScope("ai:use-case",
                        io.saasforge.security.DataScopeType.ALL, null)), "app-publish-test");
    }

    private static AiUseCaseManagementApplicationService.SaveDraftCommand saveDraftCommand(
            AiUseCaseManagementViews.UseCaseDetail detail,
            String systemPrompt,
            String variableSchema
    ) {
        return new AiUseCaseManagementApplicationService.SaveDraftCommand(USE_CASE,
                AiExecutionMode.SYNC,
                false,
                null,
                "structured-default",
                systemPrompt,
                "user {{document}}",
                variableSchema,
                "{\"type\":\"object\"}",
                new BigDecimal("0.2"),
                400,
                detail.tenantUseCase().versionNo(),
                detail.tenantTemplates().getFirst().versionNo());
    }

    private AiUseCase sharedUseCase(Long appId, int activeVersion, boolean enabled) {
        return new AiUseCase(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), appId,
                null,
                USE_CASE,
                AiExecutionMode.SYNC,
                false,
                null,
                "structured-default",
                activeVersion,
                enabled,
                1L,
                1L,
                NOW,
                NOW,
                0L);
    }

    private AiPromptTemplate sharedTemplate(Long appId, int version, String systemPrompt) {
        return new AiPromptTemplate(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(),
                appId,
                null,
                USE_CASE,
                version,
                systemPrompt,
                "user {{document}}",
                "{\"type\":\"object\"}",
                "{\"type\":\"object\"}",
                new BigDecimal("0.1"),
                200,
                AiPromptTemplate.Status.ACTIVE,
                1L,
                1L,
                NOW,
                NOW,
                0L
        );
    }

    private static SecurityContext context(Long appId, Long tenantId) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "TCSP", "Tenant " + tenantId, 0L),
                new AppContext(appId, "app-" + appId, "App " + appId, 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 100L, "AI operator", "INTERNAL"),
                Set.of("OPS"),
                Set.of(),
                List.of(),
                "trace-ai-use-case"
        );
    }

    private static final class StaticProfileRegistry implements AiModelProfileRegistry {

        @Override
        public AiModelProfile resolve(Long appId, String code) {
            if (!Set.of("structured-default", "alternate").contains(code)) {
                throw new IllegalArgumentException("unknown profile");
            }
            return new AiModelProfile(code, "secret-provider", "hidden-model", 16_000, 2_000);
        }

        @Override
        public List<AiModelProfile> listAvailable(Long appId) {
            return List.of(resolve(appId, "structured-default"), resolve(appId, "alternate"));
        }
    }

    private static final class InMemoryUseCaseRepository implements AiUseCaseRepository {

        private final Map<String, AiUseCase> rows = new LinkedHashMap<>();

        @Override
        public void insert(AiUseCase useCase) {
            String key = key(useCase.appId(), useCase.tenantId(), useCase.useCaseCode());
            if (rows.putIfAbsent(key, useCase) != null) {
                throw new OptimisticLockingFailureException("Duplicate metadata");
            }
        }

        @Override
        public void update(AiUseCase useCase) {
            String key = key(useCase.appId(), useCase.tenantId(), useCase.useCaseCode());
            AiUseCase existing = rows.get(key);
            if (existing == null) {
                throw new OptimisticLockingFailureException("Missing metadata");
            }
            long expected = existing.versionNo();
            long incoming = useCase.versionNo();
            if (expected != incoming || !existing.id().equals(useCase.id())) {
                throw new OptimisticLockingFailureException("conflict");
            }
            rows.put(key, new AiUseCase(useCase.id(), useCase.appId(),
                useCase.tenantId(),
                useCase.useCaseCode(),
                useCase.executionMode(),
                useCase.allowRawInput(),
                useCase.requiredSensitivePermission(),
                useCase.modelProfileCode(),
                useCase.activeTemplateVersion(),
                useCase.enabled(),
                existing.createdBy(),
                useCase.updatedBy(),
                useCase.createdAt(),
                useCase.updatedAt(),
                expected + 1));
        }

        @Override
        public Optional<AiUseCase> findEffectiveEnabled(Long appId, Long tenantId, String useCaseCode) {
            Optional<AiUseCase> tenant = findByScope(appId, tenantId, useCaseCode);
            if (tenant.isPresent()) {
                return tenant.filter(AiUseCase::enabled);
            }
            return findByScope(appId, null, useCaseCode).filter(AiUseCase::enabled);
        }

        @Override
        public Optional<AiUseCase> findByScope(Long appId, Long tenantId, String useCaseCode) {
            return Optional.ofNullable(rows.get(key(appId, tenantId, useCaseCode)));
        }

        @Override
        public List<AiUseCase> listVisible(Long appId, Long tenantId) {
            return rows.values().stream()
                    .filter(useCase -> appId.equals(useCase.appId()))
                    .filter(useCase -> useCase.tenantId() == null || tenantId.equals(useCase.tenantId()))
                    .toList();
        }

        @Override
        public boolean delete(AiUseCase expected) {
            String key = key(expected.appId(), expected.tenantId(), expected.useCaseCode());
            return rows.remove(key, expected);
        }

        @Override
        public Optional<AiUseCase> findByScopeForUpdate(Long appId, Long tenantId, String useCaseCode) {
            return findByScope(appId, tenantId, useCaseCode);
        }
    }

    private static final class InMemoryTemplateRepository implements AiPromptTemplateRepository {
        @Override public List<AiPromptTemplate> pageExact(Long appId, Long ownerTenantId, String code, int offset, int limit) {
            throw new UnsupportedOperationException("Native history tested with PostgreSQL");
        }
        @Override public long countExact(Long appId, Long ownerTenantId, String code) {
            throw new UnsupportedOperationException("Native history tested with PostgreSQL");
        }
        @Override public Optional<AiPromptTemplate> findExactById(Long appId, Long ownerTenantId, String code, Long id) {
            throw new UnsupportedOperationException("Native history tested with PostgreSQL");
        }


        private final Map<String, AiPromptTemplate> rows = new LinkedHashMap<>();

        @Override
        public void insert(AiPromptTemplate template) {
            String key = key(template.appId(), template.tenantId(), template.useCaseCode()) + "/" + template.templateVersion();
            if (rows.putIfAbsent(key, template) != null) {
                throw new OptimisticLockingFailureException("Duplicate metadata");
            }
        }

        @Override
        public void update(AiPromptTemplate template) {
            String key = key(template.appId(), template.tenantId(), template.useCaseCode()) + "/" + template.templateVersion();
            AiPromptTemplate existing = rows.get(key);
            if (existing == null) {
                throw new OptimisticLockingFailureException("Missing metadata");
            }
            long expected = existing.versionNo();
            long incoming = template.versionNo();
            if (expected != incoming || !existing.id().equals(template.id())) {
                throw new OptimisticLockingFailureException("conflict");
            }
            rows.put(key, new AiPromptTemplate(template.id(),
                    template.appId(), template.tenantId(), template.useCaseCode(), template.templateVersion(),
                    template.systemPromptTemplate(), template.userPromptTemplate(), template.variableSchemaJson(),
                    template.outputJsonSchema(), template.temperature(), template.maxOutputTokens(), template.status(),
                    existing.createdBy(),
                    template.updatedBy(),
                    template.createdAt(), template.updatedAt(), expected + 1
            ));
        }

        @Override
        public Optional<AiPromptTemplate> findEffectiveActive(
                Long appId,
                Long tenantId,
                String useCaseCode,
                int templateVersion
        ) {
            return findByScope(appId, tenantId, useCaseCode, templateVersion)
                    .filter(AiPromptTemplate::isActive)
                    .or(() -> findByScope(appId, null, useCaseCode, templateVersion).filter(AiPromptTemplate::isActive));
        }

        @Override
        public Optional<AiPromptTemplate> findByScope(Long appId, Long tenantId, String useCaseCode, int templateVersion) {
            return Optional.ofNullable(rows.get(key(appId, tenantId, useCaseCode) + "/" + templateVersion));
        }

        @Override
        public Optional<AiPromptTemplate> findActiveByScope(Long appId, Long tenantId, String useCaseCode) {
            return rows.values().stream()
                    .filter(template -> appId.equals(template.appId()))
                    .filter(template -> Objects.equals(tenantId, template.tenantId()))
                    .filter(template -> useCaseCode.equals(template.useCaseCode()))
                    .filter(AiPromptTemplate::isActive)
                    .findFirst();
        }

        @Override
        public List<AiPromptTemplate> listVisible(Long appId, Long tenantId, String useCaseCode) {
            List<AiPromptTemplate> visible = new ArrayList<>();
            for (AiPromptTemplate template : rows.values()) {
                if (!appId.equals(template.appId()) || !useCaseCode.equals(template.useCaseCode())) {
                    continue;
                }
                if (template.tenantId() == null || tenantId.equals(template.tenantId())) {
                    visible.add(template);
                }
            }
            visible.sort(Comparator.comparingInt(AiPromptTemplate::templateVersion).reversed());
            return visible;
        }

        @Override
        public int deleteDraftsByScope(Long appId, Long tenantId, String useCaseCode) {
            List<String> keys = rows.entrySet().stream()
                    .filter(entry -> appId.equals(entry.getValue().appId()))
                    .filter(entry -> tenantId.equals(entry.getValue().tenantId()))
                    .filter(entry -> useCaseCode.equals(entry.getValue().useCaseCode()))
                    .filter(entry -> entry.getValue().status()==AiPromptTemplate.Status.DRAFT)
                    .map(Map.Entry::getKey)
                    .toList();
            keys.forEach(rows::remove);
            return keys.size();
        }
    }

    private static String key(Long appId, Long tenantId, String useCaseCode) {
        return appId + "/" + tenantId + "/" + useCaseCode;
    }
}
