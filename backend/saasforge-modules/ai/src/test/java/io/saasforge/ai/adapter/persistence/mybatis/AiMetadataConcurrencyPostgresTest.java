package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.application.AiUseCaseManagementApplicationService;
import io.saasforge.ai.application.AiUseCaseManagementException;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiModelProfileRegistry;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class AiMetadataConcurrencyPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private final Instant now = Instant.parse("2026-10-01T00:00:00Z");
    private MybatisPlusAiUseCaseRepository useCases;
    private MybatisPlusAiPromptTemplateRepository templates;
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;

    @BeforeEach void initialize() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        PlatformSchemaFixture.initialize(source);
        PlatformSchemaFixture.seedScope(source, 11L, 21L);
        PlatformSchemaFixture.seedScope(source, 22L, 21L);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        factory.setPlugins(interceptor);
        var session = new SqlSessionTemplate(factory.getObject());
        session.getConfiguration().addMapper(AiUseCaseMapper.class);
        session.getConfiguration().addMapper(AiPromptTemplateMapper.class);
        useCases = new MybatisPlusAiUseCaseRepository(session.getMapper(AiUseCaseMapper.class));
        templates = new MybatisPlusAiPromptTemplateRepository(session.getMapper(AiPromptTemplateMapper.class));
    }

    @Test void configurationAuditUsesTrustedActorsAcrossAppsAndSurvivesVersionConflicts() {
        for (String table : List.of("ai_use_case", "ai_prompt_template")) {
            assertThat(jdbc.queryForList("select column_name from information_schema.columns "
                            + "where table_schema = 'public' and table_name = ?", String.class, table))
                    .as(table).contains("created_by", "updated_by");
        }
        var profiles = new AiModelProfileRegistry() {
            @Override public AiModelProfile resolve(Long appId, String code) {
                return new AiModelProfile(code, "provider", "model", 1000, 1000);
            }
            @Override public List<AiModelProfile> listAvailable(Long appId) { return List.of(resolve(appId, "profile")); }
        };
        var service = new AiUseCaseManagementApplicationService(useCases, templates, profiles,
                new tools.jackson.databind.json.JsonMapper(), Clock.fixed(now, ZoneOffset.UTC));
        for (long app : List.of(11L, 22L)) {
            useCases.insert(new AiUseCase(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(),
                    app, null, "sample", AiExecutionMode.SYNC, false, null, "profile", 1, true, 1L, 1L, now, now, 0L));
            templates.insert(new AiPromptTemplate(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(),
                    app, null, "sample", 1, "system", "user", "{}", "{}", BigDecimal.ZERO,
                    100, AiPromptTemplate.Status.ACTIVE, 1L, 1L, now, now, 0L));
            transactions.executeWithoutResult(status -> service.createTenantOverride(context(app, 31L), "sample"));
            long useCaseId = useCases.findByScope(app, 21L, "sample").orElseThrow().id();
            long templateId = templates.findByScope(app, 21L, "sample", 1).orElseThrow().id();
            assertActors("ai_use_case", app, useCaseId, 31L, 31L, 0L);
            assertActors("ai_prompt_template", app, templateId, 31L, 31L, 0L);
            transactions.executeWithoutResult(status -> service.saveDraft(context(app, 32L),
                    new AiUseCaseManagementApplicationService.SaveDraftCommand("sample", AiExecutionMode.SYNC,
                            false, null, "profile", "edited", "user", "{}", "{}", BigDecimal.ZERO, 100, 0L, 0L)));
            assertActors("ai_use_case", app, useCaseId, 31L, 32L, 1L);
            assertActors("ai_prompt_template", app, templateId, 31L, 32L, 1L);
            transactions.executeWithoutResult(status -> service.activate(context(app, 33L), "sample", 1, 1L, 1L));
            assertActors("ai_use_case", app, useCaseId, 31L, 33L, 2L);
            assertActors("ai_prompt_template", app, templateId, 31L, 33L, 2L);
            transactions.executeWithoutResult(status -> service.createDraft(context(app, 34L), "sample"));
            long draftId = templates.findByScope(app, 21L, "sample", 2).orElseThrow().id();
            assertActors("ai_prompt_template", app, draftId, 34L, 34L, 0L);
            transactions.executeWithoutResult(status -> service.activate(context(app, 35L), "sample", 2, 2L, 0L));
            assertActors("ai_use_case", app, useCaseId, 31L, 35L, 3L);
            assertActors("ai_prompt_template", app, templateId, 31L, 35L, 3L);
            assertActors("ai_prompt_template", app, draftId, 34L, 35L, 1L);
            transactions.executeWithoutResult(status -> service.setEnabled(context(app, 36L), "sample", false, 3L));
            assertActors("ai_use_case", app, useCaseId, 31L, 36L, 4L);
            assertThatThrownBy(() -> transactions.executeWithoutResult(status ->
                    service.setEnabled(context(app, 99L), "sample", true, 3L)))
                    .isInstanceOf(AiUseCaseManagementException.class);
            assertActors("ai_use_case", app, useCaseId, 31L, 36L, 4L);
        }
        assertThat(jdbc.queryForObject("select count(*) from ai_use_case where tenant_id = 21 and created_by = 31",
                Integer.class)).isEqualTo(2);
    }

    private void assertActors(String table, long app, long id, long creator, long updater, long version) {
        var row = jdbc.queryForMap("select id, created_by, updated_by, version_no from " + table
                + " where app_id = ? and id = ?", app, id);
        assertThat(row).containsEntry("id", id).containsEntry("created_by", creator)
                .containsEntry("updated_by", updater).containsEntry("version_no", version);
    }

    private SecurityContext context(long app, long actor) {
        return new SecurityContext(new TenantContext(21L, "tenant", "INTERNAL", "Tenant", 0L),
                new AppContext(app, "app-" + app, "App", 0L),
                new SecurityActor(PrincipalType.SYS_USER, actor, "Operator", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "ai-config-test");
    }

    @Test void repositoryCasPreservesCreatorsAndRejectsStaleOrOtherAppActors() {
        for (long app : List.of(11L, 22L)) {
            useCases.insert(useCase(app));
            templates.insert(template(app));
            var useCase = useCases.findByScope(app, 21L, "sample").orElseThrow();
            var template = templates.findByScope(app, 21L, "sample", 1).orElseThrow();
            useCases.update(copy(useCase, app, 41L));
            templates.update(copy(template, app, 42L));
            assertActors("ai_use_case", app, useCase.id(), 1L, 41L, 1L);
            assertActors("ai_prompt_template", app, template.id(), 1L, 42L, 1L);
            assertThat(jdbc.queryForObject("select created_at from ai_use_case where id = ?",
                    java.sql.Timestamp.class, useCase.id()).toInstant()).isEqualTo(now);
            assertThat(jdbc.queryForObject("select created_at from ai_prompt_template where id = ?",
                    java.sql.Timestamp.class, template.id()).toInstant()).isEqualTo(now);
            assertThatThrownBy(() -> useCases.update(copy(useCase, app, 99L)))
                    .isInstanceOf(OptimisticLockingFailureException.class);
            assertThatThrownBy(() -> templates.update(copy(template, app, 99L)))
                    .isInstanceOf(OptimisticLockingFailureException.class);
            long otherApp = app == 11L ? 22L : 11L;
            assertThatThrownBy(() -> useCases.update(copy(useCase, otherApp, 99L)))
                    .isInstanceOf(OptimisticLockingFailureException.class);
            assertThatThrownBy(() -> templates.update(copy(template, otherApp, 99L)))
                    .isInstanceOf(OptimisticLockingFailureException.class);
            assertActors("ai_use_case", app, useCase.id(), 1L, 41L, 1L);
            assertActors("ai_prompt_template", app, template.id(), 1L, 42L, 1L);
        }
    }

    @Test void modelSelectionPersistsScopedVersionAndActorWithoutChangingPrompt() {
        useCases.insert(useCase(11L));
        useCases.insert(useCase(22L));
        templates.insert(template(11L));
        var promptBefore = templates.findByScope(11L, 21L, "sample", 1).orElseThrow();
        var profiles = new AiModelProfileRegistry() {
            @Override public AiModelProfile resolve(Long appId, String code) {
                if (!Set.of("profile", "selected").contains(code)) throw new IllegalArgumentException("unknown profile");
                return new AiModelProfile(code, "provider", "model-" + code, 1000, 1000);
            }
            @Override public List<AiModelProfile> listAvailable(Long appId) { return List.of(resolve(appId, "profile"), resolve(appId, "selected")); }
        };
        var service = new AiUseCaseManagementApplicationService(useCases, templates, profiles,
                new tools.jackson.databind.json.JsonMapper(), Clock.fixed(now, ZoneOffset.UTC));
        transactions.executeWithoutResult(status -> service.updateModelProfile(context(11L, 45L), "sample", "selected", 0L));
        var changed = useCases.findByScope(11L, 21L, "sample").orElseThrow();
        assertThat(changed.modelProfileCode()).isEqualTo("selected");
        assertActors("ai_use_case", 11L, changed.id(), 1L, 45L, 1L);
        assertThat(templates.findByScope(11L, 21L, "sample", 1)).contains(promptBefore);
        assertThat(useCases.findByScope(22L, 21L, "sample").orElseThrow().modelProfileCode()).isEqualTo("profile");
        assertThatThrownBy(() -> transactions.executeWithoutResult(status ->
                service.updateModelProfile(context(11L, 99L), "sample", "profile", 0L)))
                .isInstanceOf(AiUseCaseManagementException.class);
        transactions.executeWithoutResult(status -> service.updateModelProfile(context(11L, 99L), "sample", "selected", 1L));
        assertActors("ai_use_case", 11L, changed.id(), 1L, 45L, 1L);
    }

    private AiUseCase copy(AiUseCase source, long app, long updater) {
        return new AiUseCase(source.id(), app, source.tenantId(), source.useCaseCode(), source.executionMode(),
                source.allowRawInput(), source.requiredSensitivePermission(), source.modelProfileCode(),
                source.activeTemplateVersion(), source.enabled(), 999L, updater,
                now.plusSeconds(60), now.plusSeconds(60), source.versionNo());
    }

    private AiPromptTemplate copy(AiPromptTemplate source, long app, long updater) {
        return new AiPromptTemplate(source.id(), app, source.tenantId(), source.useCaseCode(), source.templateVersion(),
                source.systemPromptTemplate(), source.userPromptTemplate(), source.variableSchemaJson(),
                source.outputJsonSchema(), source.temperature(), source.maxOutputTokens(), source.status(),
                999L, updater, now.plusSeconds(60), now.plusSeconds(60), source.versionNo());
    }

    @Test void useCaseUpdateCannotTargetADeletedAndRecreatedRow() {
        useCases.insert(useCase(11L));
        var original = useCases.findByScope(11L, 21L, "sample").orElseThrow();
        jdbc.update("delete from ai_use_case where app_id=11 and tenant_id=21 and use_case_code='sample'");
        useCases.insert(useCase(11L));
        assertThatThrownBy(() -> useCases.update(original)).isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(useCases.findByScope(11L, 21L, "sample").orElseThrow().versionNo()).isZero();
    }

    @Test void templateUpdateCannotTargetADeletedAndRecreatedRow() {
        templates.insert(template(11L));
        var original = templates.findByScope(11L, 21L, "sample", 1).orElseThrow();
        jdbc.update("delete from ai_prompt_template where app_id=11 and tenant_id=21 and use_case_code='sample'");
        templates.insert(template(11L));
        assertThatThrownBy(() -> templates.update(original)).isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(templates.findByScope(11L, 21L, "sample", 1).orElseThrow().versionNo()).isZero();
    }

    @Test void staleDeleteCannotRemoveAnUpdatedOrRecreatedRow() {
        useCases.insert(useCase(11L));
        useCases.insert(useCase(22L));
        var original = useCases.findByScope(11L, 21L, "sample").orElseThrow();
        useCases.update(original);
        assertThat(transactions.<Boolean>execute(status->useCases.delete(original))).isFalse();
        var current = useCases.findByScope(11L, 21L, "sample").orElseThrow();
        assertThat(current.versionNo()).isEqualTo(1L);
        assertThat(transactions.<Boolean>execute(status->useCases.delete(current))).isTrue();
        useCases.insert(useCase(11L));
        assertThat(transactions.<Boolean>execute(status->useCases.delete(current))).isFalse();
        assertThat(useCases.findByScope(11L, 21L, "sample")).isPresent();
        assertThat(useCases.findByScope(22L, 21L, "sample")).isPresent();
    }

    private AiUseCase useCase(Long appId) {
        return new AiUseCase(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), appId, 21L, "sample", AiExecutionMode.SYNC, false, null, "profile", 1, true, 1L, 1L, now, now, 0L);
    }
    private AiPromptTemplate template(Long appId) {
        return new AiPromptTemplate(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), appId, 21L, "sample", 1, "system", "user", "{\"type\":\"object\"}",
                "{\"type\":\"object\"}", BigDecimal.ZERO, 100, AiPromptTemplate.Status.DRAFT, 1L, 1L, now, now, 0L);
    }
}
