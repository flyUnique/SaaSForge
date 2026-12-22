package io.saasforge.ai.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.OptimisticLockingFailureException;

import java.lang.reflect.InvocationTargetException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiUseCaseFirstCreationApplicationServiceTest {
    private static final Instant NOW = Instant.parse("2026-10-08T03:00:00Z");
    private final UseCases useCases = new UseCases();
    private final Templates templates = new Templates();
    private final AiModelProfileRegistry profiles = new AiModelProfileRegistry() {
        public AiModelProfile resolve(Long appId, String code) {
            if (!"registered-model".equals(code)) throw new IllegalArgumentException("unknown model");
            return new AiModelProfile(code, "configured-provider", "actual-model", 8000, 4096);
        }
        public List<AiModelProfile> listAvailable(Long appId) { return List.of(resolve(appId, "registered-model")); }
    };
    private final AiUseCaseManagementApplicationService service = new AiUseCaseManagementApplicationService(
            useCases, templates, profiles, new tools.jackson.databind.json.JsonMapper(), Clock.fixed(NOW, ZoneOffset.UTC));

    @ParameterizedTest @CsvSource({"1,APP", "2,APP", "1,TENANT", "2,TENANT"})
    void firstCreationProducesOwnedDraftWithoutExistingSharedRootThenOrdinarySaveAndActivateWork(long app, MetadataScope scope) {
        var context = context(app, 101L, 701L, PrincipalType.SYS_USER, AuthenticationMethod.BEARER, true, true, "ADMIN");
        String code = "first-source";
        var created = create(context, scope, code, "registered-model", schema(), output(), "Original {{name}}");
        Long tenant = scope == MetadataScope.APP ? null : context.tenantId();
        var root = useCases.findByScope(app, tenant, code).orElseThrow();
        var draft = templates.findByScope(app, tenant, code, 1).orElseThrow();
        assertThat(root.appId()).isEqualTo(app);
        assertThat(root.tenantId()).isEqualTo(tenant);
        assertThat(root.createdBy()).isEqualTo(701L);
        assertThat(root.updatedBy()).isEqualTo(701L);
        assertThat(root.versionNo()).isZero();
        assertThat(draft.createdBy()).isEqualTo(701L);
        assertThat(draft.updatedBy()).isEqualTo(701L);
        assertThat(draft.status()).isEqualTo(AiPromptTemplate.Status.DRAFT);
        assertThat(draft.temperature()).isEqualByComparingTo("0.123456789012345678");
        assertThat(draft.variableSchemaJson()).isEqualTo(schema());
        assertThat(draft.outputJsonSchema()).isEqualTo(output());
        assertThat(templates.findEffectiveActive(app, 101L, code, 1)).isEmpty();
        assertThat(useCases.findByScope(app == 1L ? 2L : 1L, tenant, code)).isEmpty();
        if (scope == MetadataScope.TENANT) assertThat(created.sharedUseCase()).isNull();
        var editor = context(app, 101L, 702L, PrincipalType.SYS_USER, AuthenticationMethod.BEARER, true, true, "ADMIN");
        service.saveDraft(editor, scope, new AiUseCaseManagementApplicationService.SaveDraftCommand(code,
                AiExecutionMode.ASYNC, false, null, "registered-model", "Edited {{name}}", "Input {{name}}",
                schema(), output(), new BigDecimal("0.3"), 777, 0L, 0L));
        var edited = templates.findByScope(app, tenant, code, 1).orElseThrow();
        var updated = useCases.findByScope(app, tenant, code).orElseThrow();
        assertThat(edited.createdBy()).isEqualTo(701L);
        assertThat(edited.updatedBy()).isEqualTo(702L);
        var publisher = context(app, 101L, 703L, PrincipalType.SYS_USER, AuthenticationMethod.BEARER, true, true, "ADMIN");
        service.activate(publisher, scope, code, 1, updated.versionNo(), edited.versionNo());
        assertThat(templates.findEffectiveActive(app, 101L, code, 1)).hasValueSatisfying(active -> {
            assertThat(active.systemPromptTemplate()).isEqualTo("Edited {{name}}");
            assertThat(active.updatedBy()).isEqualTo(703L);
            assertThat(active.createdBy()).isEqualTo(701L);
        });
        assertThat(useCases.findEffectiveEnabled(app, 101L, code)).hasValueSatisfying(active -> {
            assertThat(active.executionMode()).isEqualTo(AiExecutionMode.ASYNC);
            assertThat(active.activeTemplateVersion()).isEqualTo(1);
            assertThat(active.updatedBy()).isEqualTo(703L);
        });
    }

    @Test
    void duplicateSameOwnerIsRejectedWhileSameCodeDifferentAppAndTenantRemainIndependent() {
        var first = context(1L, 101L, 701L, PrincipalType.SYS_USER, AuthenticationMethod.BEARER, true, true, "ADMIN");
        create(first, MetadataScope.TENANT, "independent", "registered-model", schema(), output(), "First");
        assertThatThrownBy(() -> create(first, MetadataScope.TENANT, "independent", "registered-model", schema(), output(), "Overwrite"))
                .isInstanceOf(AiUseCaseManagementException.class).extracting("errorCode").isEqualTo("AI_USE_CASE_EXISTS");
        create(context(2L, 101L, 702L, PrincipalType.SYS_USER, AuthenticationMethod.BEARER, true, true, "ADMIN"),
                MetadataScope.TENANT, "independent", "registered-model", schema(), output(), "App two");
        create(context(1L, 202L, 703L, PrincipalType.SYS_USER, AuthenticationMethod.BEARER, true, true, "ADMIN"),
                MetadataScope.TENANT, "independent", "registered-model", schema(), output(), "Tenant two");
        assertThat(templates.findByScope(1L, 101L, "independent", 1).orElseThrow().systemPromptTemplate()).isEqualTo("First");
        assertThat(templates.findByScope(2L, 101L, "independent", 1).orElseThrow().systemPromptTemplate()).isEqualTo("App two");
        assertThat(templates.findByScope(1L, 202L, "independent", 1).orElseThrow().systemPromptTemplate()).isEqualTo("Tenant two");
    }

    @ParameterizedTest @CsvSource({"missing-model,{},{}", "registered-model,[],{}", "registered-model,{},[]"})
    void invalidModelOrSchemaIsRejectedBeforeAnyConfigurationIsInserted(String model, String variables, String output) {
        var trusted = context(1L, 101L, 701L, PrincipalType.SYS_USER, AuthenticationMethod.BEARER, true, true, "ADMIN");
        assertThatThrownBy(() -> create(trusted, MetadataScope.APP, "invalid", model, variables, output, "Input"))
                .isInstanceOf(AiUseCaseManagementException.class);
        assertThat(useCases.rows).isEmpty();
        assertThat(templates.rows).isEmpty();
    }

    @ParameterizedTest @CsvSource({"CUSTOMER,BEARER,true,true,ADMIN", "SYS_USER,API_KEY,true,true,ADMIN",
            "SYS_USER,BEARER,false,true,ADMIN", "SYS_USER,BEARER,true,false,ADMIN", "SYS_USER,BEARER,true,true,BUSINESS"})
    void appCreationRequiresRegisteredSysUserBearerWriteAllAndAdministrativeTenant(PrincipalType actor, AuthenticationMethod method,
            boolean write, boolean all, String tenantType) {
        var denied = context(1L, 101L, 701L, actor, method, write, all, tenantType);
        assertThatThrownBy(() -> create(denied, MetadataScope.APP, "forbidden", "registered-model", schema(), output(), "Input"))
                .isInstanceOf(AiUseCaseManagementException.class);
        assertThat(useCases.rows).isEmpty();
        assertThat(templates.rows).isEmpty();
    }

    /** Reflection keeps this behavioral RED compileable before the missing use case exists. */
    private AiUseCaseManagementViews.UseCaseDetail create(SecurityContext context, MetadataScope scope, String code,
            String profile, String variables, String output, String system) {
        try {
            var commandType = Class.forName(AiUseCaseManagementApplicationService.class.getName() + "$CreateUseCaseCommand");
            var command = commandType.getConstructor(MetadataScope.class, String.class, AiExecutionMode.class, boolean.class,
                    String.class, String.class, String.class, String.class, String.class, String.class, BigDecimal.class, int.class)
                    .newInstance(scope, code, AiExecutionMode.SYNC, false, null, profile, system, "Input {{name}}", variables, output,
                            new BigDecimal("0.123456789012345678"), 777);
            return (AiUseCaseManagementViews.UseCaseDetail) service.getClass().getMethod("create", SecurityContext.class, commandType)
                    .invoke(service, context, command);
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof RuntimeException cause) throw cause;
            throw new AssertionError(failure.getCause());
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Missing ordinary AI first creation contract", failure);
        }
    }
    private static String schema() { return "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}},\"required\":[\"name\"]}"; }
    private static String output() { return "{\"type\":\"object\",\"properties\":{\"summary\":{\"type\":\"string\"}},\"required\":[\"summary\"]}"; }
    private static SecurityContext context(long app, long tenant, long actor, PrincipalType type, AuthenticationMethod auth,
            boolean write, boolean all, String tenantType) {
        return new SecurityContext(new TenantContext(tenant, "tenant-" + tenant, tenantType, "Tenant", 1L),
                new AppContext(app, "app-" + app, "App", 1L), new SecurityActor(type, actor, "Operator", type == PrincipalType.SYS_USER ? "INTERNAL" : null),
                Set.of(), write ? Set.of("ai:use-case:read", "ai:use-case:write", "ai:use-case:publish") : Set.of("ai:use-case:read"),
                all ? List.of(new SecurityDataScope("ai:use-case", DataScopeType.ALL, null)) : List.of(),
                null, Set.of(), Set.of(), "first-create", auth).withSessionId(901L);
    }
    private static String key(Long app, Long tenant, String code) { return app + "/" + tenant + "/" + code; }
    private static final class UseCases implements AiUseCaseRepository {
        private final Map<String, AiUseCase> rows = new LinkedHashMap<>();
        public void insert(AiUseCase row) { if (rows.putIfAbsent(key(row.appId(), row.tenantId(), row.useCaseCode()), row) != null) throw new OptimisticLockingFailureException("duplicate"); }
        public void update(AiUseCase row) {
            var k = key(row.appId(), row.tenantId(), row.useCaseCode());
            var old = rows.get(k);
            if (old == null || !old.id().equals(row.id()) || !old.versionNo().equals(row.versionNo())) throw new OptimisticLockingFailureException("CAS");
            rows.put(k, new AiUseCase(row.id(), row.appId(), row.tenantId(), row.useCaseCode(), row.executionMode(), row.allowRawInput(),
                    row.requiredSensitivePermission(), row.modelProfileCode(), row.activeTemplateVersion(), row.enabled(), row.createdBy(), row.updatedBy(),
                    row.createdAt(), row.updatedAt(), row.versionNo() + 1));
        }
        public Optional<AiUseCase> findByScope(Long app, Long tenant, String code) { return Optional.ofNullable(rows.get(key(app, tenant, code))); }
        public Optional<AiUseCase> findByScopeForUpdate(Long app, Long tenant, String code) { return findByScope(app, tenant, code); }
        public Optional<AiUseCase> findEffectiveEnabled(Long app, Long tenant, String code) { return findByScope(app, tenant, code).or(() -> findByScope(app, null, code)).filter(AiUseCase::enabled); }
        public List<AiUseCase> listVisible(Long app, Long tenant) { return rows.values().stream().filter(r -> app.equals(r.appId()) && (r.tenantId() == null || tenant.equals(r.tenantId()))).toList(); }
        public boolean delete(AiUseCase row) { return rows.remove(key(row.appId(), row.tenantId(), row.useCaseCode()), row); }
    }
    private static final class Templates implements AiPromptTemplateRepository {
        private final Map<String, AiPromptTemplate> rows = new LinkedHashMap<>();
        public void insert(AiPromptTemplate row) { if (rows.putIfAbsent(key(row.appId(), row.tenantId(), row.useCaseCode()) + "/" + row.templateVersion(), row) != null) throw new OptimisticLockingFailureException("duplicate"); }
        public void update(AiPromptTemplate row) {
            var k = key(row.appId(), row.tenantId(), row.useCaseCode()) + "/" + row.templateVersion();
            var old = rows.get(k);
            if (old == null || !old.id().equals(row.id()) || !old.versionNo().equals(row.versionNo())) throw new OptimisticLockingFailureException("CAS");
            rows.put(k, new AiPromptTemplate(row.id(), row.appId(), row.tenantId(), row.useCaseCode(), row.templateVersion(), row.systemPromptTemplate(),
                    row.userPromptTemplate(), row.variableSchemaJson(), row.outputJsonSchema(), row.temperature(), row.maxOutputTokens(), row.status(), row.createdBy(),
                    row.updatedBy(), row.createdAt(), row.updatedAt(), row.versionNo() + 1));
        }
        public Optional<AiPromptTemplate> findByScope(Long app, Long tenant, String code, int ordinal) { return Optional.ofNullable(rows.get(key(app, tenant, code) + "/" + ordinal)); }
        public Optional<AiPromptTemplate> findEffectiveActive(Long app, Long tenant, String code, int ordinal) { return findByScope(app, tenant, code, ordinal).filter(AiPromptTemplate::isActive).or(() -> findByScope(app, null, code, ordinal).filter(AiPromptTemplate::isActive)); }
        public Optional<AiPromptTemplate> findActiveByScope(Long app, Long tenant, String code) { return listVisible(app, tenant, code).stream().filter(r -> Objects.equals(tenant, r.tenantId()) && r.isActive()).findFirst(); }
        public List<AiPromptTemplate> listVisible(Long app, Long tenant, String code) { return rows.values().stream().filter(r -> app.equals(r.appId()) && code.equals(r.useCaseCode()) && (r.tenantId() == null || Objects.equals(tenant, r.tenantId()))).toList(); }
        public List<AiPromptTemplate> pageExact(Long app, Long tenant, String code, int offset, int limit) { return listVisible(app, tenant, code).stream().filter(r -> Objects.equals(tenant, r.tenantId())).skip(offset).limit(limit).toList(); }
        public long countExact(Long app, Long tenant, String code) { return pageExact(app, tenant, code, 0, Integer.MAX_VALUE).size(); }
        public Optional<AiPromptTemplate> findExactById(Long app, Long tenant, String code, Long id) { return pageExact(app, tenant, code, 0, Integer.MAX_VALUE).stream().filter(r -> id.equals(r.id())).findFirst(); }
        public int deleteDraftsByScope(Long app, Long tenant, String code) { int before = rows.size(); rows.values().removeIf(r -> app.equals(r.appId()) && Objects.equals(tenant, r.tenantId()) && code.equals(r.useCaseCode()) && r.status() == AiPromptTemplate.Status.DRAFT); return before - rows.size(); }
    }
}
