package io.saasforge.app.db;

import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class AiAppScopePersistenceIntegrationTest {

    private static final Long TENANT_A = 997001L;
    private static final Long TENANT_B = 997002L;
    private static final String USE_CASE_CODE = "agent-scope-test";
    private static final Instant NOW = Instant.parse("2026-08-25T08:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AiUseCaseRepository useCaseRepository;

    @Autowired
    private AiPromptTemplateRepository promptTemplateRepository;
    @Autowired
    private org.springframework.transaction.support.TransactionOperations transactions;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void setUp() throws Exception {
        jdbcTemplate.execute("drop schema public cascade");
        jdbcTemplate.execute("create schema public");
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(jdbcTemplate.getDataSource());
        insertTenant(TENANT_A, "agent-scope-tenant-a");
        insertTenant(TENANT_B, "agent-scope-tenant-b");
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbcTemplate.getDataSource(), 2L, TENANT_A);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbcTemplate.getDataSource(), 2L, TENANT_B);
    }

    @Test
    void effectiveMetadataPrefersTenantRowsAndNeverFallsBackAcrossApps() throws Exception {
        insertUseCase(900001L, 1L, null, true, 1);
        insertUseCase(900002L, 1L, TENANT_A, false, 1);
        insertUseCase(900003L, 2L, null, true, 2);
        insertPrompt(901001L, 1L, null, 1, "ACTIVE", "shared app1");
        insertPrompt(901002L, 1L, TENANT_A, 1, "DRAFT", "tenant draft");
        insertPrompt(901003L, 2L, null, 2, "ACTIVE", "shared app2");

        assertThat(findEffectiveEnabled(1L, TENANT_A, USE_CASE_CODE)).isEmpty();
        assertThat(findEffectiveEnabled(2L, TENANT_A, USE_CASE_CODE))
                .hasValueSatisfying(value -> assertThat(readProperty(value, "appId")).isEqualTo(2L));
        assertThat(findEffectiveActive(1L, TENANT_A, USE_CASE_CODE, 1))
                .hasValueSatisfying(value -> assertThat(readProperty(value, "tenantId")).isNull());
        assertThat(findEffectiveActive(1L, TENANT_B, USE_CASE_CODE, 2)).isEmpty();
    }

    @Test
    void managementLookupsStayInsideAppAndCanDeleteOnlyTenantOverrideRows() {
        insertUseCase(900001L, 1L, null, true, 1);
        insertUseCase(900002L, 1L, TENANT_A, false, 1);
        insertUseCase(900003L, 2L, null, true, 2);
        insertPrompt(901001L, 1L, null, 1, "ACTIVE", "shared app1");
        insertPrompt(901002L, 1L, TENANT_A, 1, "DRAFT", "tenant draft");
        insertPrompt(901003L, 2L, null, 2, "ACTIVE", "shared app2");

        assertThat(useCaseRepository.listVisible(1L, TENANT_A))
                .filteredOn(value -> USE_CASE_CODE.equals(value.useCaseCode()))
                .extracting(value -> value.appId() + "/" + value.tenantId())
                .containsExactlyInAnyOrder("1/null", "1/" + TENANT_A);
        assertThat(useCaseRepository.listVisible(2L, TENANT_A))
                .allMatch(useCase -> useCase.appId().equals(2L));
        assertThat(promptTemplateRepository.findByScope(1L, TENANT_A, USE_CASE_CODE, 1))
                .hasValueSatisfying(template -> assertThat(template.systemPromptTemplate()).isEqualTo("tenant draft"));
        assertThat(promptTemplateRepository.deleteDraftsByScope(1L, TENANT_A, USE_CASE_CODE)).isEqualTo(1);
        Boolean deleted = transactions.execute(status -> useCaseRepository.delete(
                useCaseRepository.findByScope(1L, TENANT_A, USE_CASE_CODE).orElseThrow()));
        assertThat(deleted).isTrue();
        assertThat(useCaseRepository.findByScope(1L, null, USE_CASE_CODE)).isPresent();
        assertThat(promptTemplateRepository.findByScope(1L, null, USE_CASE_CODE, 1)).isPresent();
        assertThat(useCaseRepository.findByScope(2L, null, USE_CASE_CODE)).isPresent();
    }

    private Optional<?> findEffectiveEnabled(Long appId, Long tenantId, String useCaseCode) throws Exception {
        Method method = useCaseRepository.getClass()
                .getMethod("findEffectiveEnabled", Long.class, Long.class, String.class);
        return (Optional<?>) method.invoke(useCaseRepository, appId, tenantId, useCaseCode);
    }

    private Optional<?> findEffectiveActive(Long appId, Long tenantId, String useCaseCode, int templateVersion)
            throws Exception {
        Method method = promptTemplateRepository.getClass()
                .getMethod("findEffectiveActive", Long.class, Long.class, String.class, int.class);
        return (Optional<?>) method.invoke(promptTemplateRepository, appId, tenantId, useCaseCode, templateVersion);
    }

    private static Object readProperty(Object target, String propertyName) {
        try {
            return target.getClass().getMethod(propertyName).invoke(target);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError("Failed to read property " + propertyName, ex);
        }
    }

    private void insertTenant(Long tenantId, String tenantCode) {
        jdbcTemplate.update("""
                insert into sys_tenant (
                    id, tenant_code, tenant_name, tenant_type, status, isolation_mode, created_at, updated_at
                ) values (?, ?, ?, 'PLATFORM', 'ACTIVE', 'SHARED_SCHEMA', ?, ?)
                on conflict (id) do nothing
                """,
                tenantId,
                tenantCode,
                tenantCode,
                Timestamp.from(NOW),
                Timestamp.from(NOW)
        );
    }

    private void insertUseCase(Long id, Long appId, Long tenantId, boolean enabled, int activeTemplateVersion) {
        jdbcTemplate.update("""
                insert into ai_use_case (
                    id, app_id, tenant_id, use_case_code, execution_mode,
                    allow_raw_input, model_profile_code, active_template_version,
                    enabled, created_by, updated_by, created_at, updated_at, version_no
                ) values (?, ?, ?, ?, 'SYNC',
                    false, 'structured-default', ?, ?, 1001, 1001, ?, ?, 0)
                """,
                id,
                appId,
                tenantId,
                USE_CASE_CODE,
                activeTemplateVersion,
                enabled,
                Timestamp.from(NOW),
                Timestamp.from(NOW)
        );
    }

    private void insertPrompt(Long id, Long appId, Long tenantId, int templateVersion, String status, String prompt) {
        jdbcTemplate.update("""
                insert into ai_prompt_template (
                    id, app_id, tenant_id, use_case_code, template_version,
                    system_prompt_template, user_prompt_template, variable_schema_json,
                    output_json_schema, temperature, max_output_tokens, status,
                    created_by, updated_by, created_at, updated_at, version_no
                ) values (?, ?, ?, ?, ?, ?, 'user',
                    '{"type":"object","properties":{}}'::jsonb,
                    '{"type":"object"}'::jsonb, 0.1, 200, ?, 1001, 1001, ?, ?, 0)
                """,
                id,
                appId,
                tenantId,
                USE_CASE_CODE,
                templateVersion,
                prompt,
                status,
                Timestamp.from(NOW),
                Timestamp.from(NOW)
        );
    }
}
