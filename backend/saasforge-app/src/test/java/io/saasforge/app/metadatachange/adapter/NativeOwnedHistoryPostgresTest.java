package io.saasforge.app.metadatachange.adapter;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class NativeOwnedHistoryPostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static PooledDataSource dataSource;
    static JdbcTemplate jdbc;
    static TransactionTemplate tx;
    static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");
    static final String HASH = "a".repeat(64);

    @BeforeAll static void setup() throws Exception {
        dataSource = new PooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(dataSource);
        for (long app : List.of(2L, 3L)) for (long tenant : List.of(9L, 10L)) {
            io.saasforge.testsupport.PlatformSchemaFixture.seedScope(dataSource, app, tenant);
        }
        jdbc = new JdbcTemplate(dataSource);
        tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }
    ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MybatisPlusAutoConfiguration.class,
                MetadataChangePersistenceAutoConfiguration.class, MetadataChangeRuntimeAutoConfiguration.class,
                org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration.class,
                io.saasforge.usage.autoconfigure.UsageAutoConfiguration.class,
                io.saasforge.ai.autoconfigure.AiPersistenceAutoConfiguration.class,
                io.saasforge.notification.autoconfigure.NotificationPersistenceAutoConfiguration.class,
                io.saasforge.workflow.autoconfigure.WorkflowPersistenceAutoConfiguration.class,
                io.saasforge.fileparsing.autoconfigure.FileParsingPersistenceAutoConfiguration.class,
                io.saasforge.fileparsing.autoconfigure.FileParsingFoundationAutoConfiguration.class,
                io.saasforge.contract.autoconfigure.ContractPersistenceAutoConfiguration.class,
                io.saasforge.sandbox.autoconfigure.SandboxPersistenceAutoConfiguration.class,
                io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration.class,
                io.saasforge.app.metadatachange.config.AiPromptMetadataVersionConfiguration.class,
                io.saasforge.app.metadatachange.config.MessageTemplateMetadataVersionConfiguration.class,
                io.saasforge.app.metadatachange.config.WorkflowTemplateMetadataVersionConfiguration.class,
                io.saasforge.app.metadatachange.config.FileParseProfileMetadataVersionConfiguration.class,
                io.saasforge.app.metadatachange.config.ContractTemplateMetadataVersionConfiguration.class,
                io.saasforge.app.metadatachange.config.SandboxTemplateMetadataVersionConfiguration.class,
                io.saasforge.app.metadatachange.config.SandboxProfileMetadataVersionConfiguration.class,
                io.saasforge.app.metadatachange.config.SandboxProviderRouteMetadataVersionConfiguration.class,
                io.saasforge.app.metadatachange.config.IamInitializationTemplateMetadataVersionConfiguration.class))
                .withUserConfiguration(Transactions.class)
                .withPropertyValues("saasforge.sandbox.enabled=false")

                .withBean(io.saasforge.security.AppContextResolver.class, () -> org.mockito.Mockito.mock(io.saasforge.security.AppContextResolver.class))
                .withBean(io.saasforge.iam.port.IamTenantAppInitializationTrigger.class, () -> org.mockito.Mockito.mock(io.saasforge.iam.port.IamTenantAppInitializationTrigger.class))
                .withBean(DataSource.class, () -> dataSource)
                .withBean(org.springframework.transaction.PlatformTransactionManager.class, () -> new DataSourceTransactionManager(dataSource))
                .withBean(ObjectMapper.class, () -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build())
                .withBean(Clock.class, Clock::systemUTC);
    }
    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @org.springframework.transaction.annotation.EnableTransactionManagement
    static class Transactions { }
    static SecurityContext caller(long app, long tenant) { return BiExchangeMetadataVersionPostgresTest.caller(app, tenant, true, Set.of()); }
    static SecurityContext restricted(long app, long tenant, String permission, io.saasforge.security.DataScopeType scope) {
        return new SecurityContext(new TenantContext(tenant, "tenant", "ADMIN", "Tenant", 1), new AppContext(app, "app", "App", 1),
                Set.of(tenant), new SecurityActor(PrincipalType.SYS_USER, 1L, "Editor", "INTERNAL"), Set.of(), Set.of(permission),
                scope == null ? List.of() : List.of(new io.saasforge.security.SecurityDataScope(permission.substring(0, permission.lastIndexOf(':')), scope, null)),
                null, Set.of(), Set.of(), "test", AuthenticationMethod.BEARER, 55L);
    }
    static MetadataIdentity id(long app, Long owner, String type, String key) {
        return new MetadataIdentity(owner == null ? MetadataScope.APP : MetadataScope.TENANT, app, owner, type, key);
    }
    static void history(MetadataRevisionReader reader, MetadataIdentity identity, long first, String permission) {
        var context = caller(identity.appId() == null ? 2 : identity.appId(), identity.tenantId() == null ? 9 : identity.tenantId());
        var page = reader.list(context, identity, 1, 2);
        assertThat(page.total()).isEqualTo(3);
        assertThat(page.items()).extracting(MetadataRevision::id).containsExactly(first + 2, first + 1);
        var second = reader.list(context, identity, 2, 2);
        assertThat(second.total()).isEqualTo(3);
        assertThat(second.currentRevisionId()).isEqualTo(first + 2);
        assertThat(second.items()).extracting(MetadataRevision::id).containsExactly(first);
        assertThat(reader.getDetail(context, identity, first).currentRevisionId()).isEqualTo(first + 2);
        assertThat(reader.compare(context, identity, first, first + 2)).isNotNull();
        assertThatThrownBy(() -> reader.get(context, identity, first + 99999)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> reader.compare(context, identity, first, first + 99999)).isInstanceOf(RuntimeException.class);
        for (var scope : java.util.Arrays.asList(null, io.saasforge.security.DataScopeType.SELF)) {
            var denied = restricted(context.appId(), context.tenantId(), permission, scope);
            assertThatThrownBy(() -> reader.list(denied, identity, 1, 2)).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> reader.get(denied, identity, first)).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> reader.compare(denied, identity, first, first + 1)).isInstanceOf(RuntimeException.class);
        }
        assertThat(reader.get(restricted(context.appId(), context.tenantId(), permission, io.saasforge.security.DataScopeType.ALL), identity, first)).isNotNull();
        if (identity.scope() != MetadataScope.GLOBAL) {
            assertThatThrownBy(() -> reader.list(caller(context.appId() == 2 ? 3 : 2, context.tenantId()), identity, 1, 2)).isInstanceOf(RuntimeException.class);
        }
    }
    static void insert(String table, Object... pairs) {
        var fields = new java.util.LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) fields.put((String) pairs[i], pairs[i + 1]);
        jdbc.update("insert into " + table + " (" + String.join(",", fields.keySet()) + ") values ("
                + String.join(",", java.util.Collections.nCopies(fields.size(), "?")) + ")", fields.values().toArray());
    }
    static Object json(String value) {
        var json = new org.postgresql.util.PGobject();
        try { json.setType("jsonb"); json.setValue(value); return json; } catch (java.sql.SQLException failure) { throw new IllegalArgumentException(failure); }
    }
    static java.sql.Timestamp now() { return java.sql.Timestamp.from(NOW); }

    @Test void exactOwnedAiNotificationAndWorkflowHistoryAndMutableRevision() {
        runner().run(c -> {
            assertThat(c).hasNotFailed();
            var reader = c.getBean(MetadataRevisionReader.class);
            for (long app : List.of(2L, 3L)) for (Long owner : java.util.Arrays.asList(null, 9L, 10L)) {
                long base = app * 100000 + (owner == null ? 0 : owner * 1000);
                insert("ai_use_case", "id", base, "app_id", app, "tenant_id", owner, "use_case_code", "history",
                        "execution_mode", "SYNC", "model_profile_code", "model", "active_template_version", 2,
                        "created_at", now(), "updated_at", now(), "created_by", 1L, "updated_by", 1L);
                for (int n = 1; n <= 3; n++) {
                    insert("ai_prompt_template", "id", base + 100 + n, "app_id", app, "tenant_id", owner, "use_case_code", "history",
                            "template_version", n, "system_prompt_template", "System " + n, "user_prompt_template", "User",
                            "variable_schema_json", json("{}"), "output_json_schema", json("{}"), "temperature", new java.math.BigDecimal("0.5"),
                            "max_output_tokens", 100, "status", n == 2 ? "ACTIVE" : "DRAFT", "created_at", now(), "updated_at", now(), "created_by", 1L, "updated_by", 1L);
                    insert("message_template", "id", base + 200 + n, "app_id", app, "tenant_id", owner, "template_code", "history",
                            "template_name", "Message " + n, "channels", json("[\"INBOX\"]"), "message_type", "TRANSACTIONAL",
                            "version", n, "status", "DRAFT", "body_template", "Message body " + n, "created_at", now(), "updated_at", now(), "created_by", 1L, "updated_by", 1L);
                    c.getBean(io.saasforge.workflow.port.WorkflowTemplateRepository.class).insert(new io.saasforge.workflow.core.WorkflowTemplate(
                            base + 300 + n, app, owner, "history", "Flow " + n, io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, n,
                            io.saasforge.workflow.core.WorkflowTemplateStatus.DRAFT, null, List.of(), Map.of(),
                            io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty(), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:NativeOwnedHistoryPostgresTest"), java.time.Instant.EPOCH)));
                }
                history(reader, id(app, owner, "AI_PROMPT", "history"), base + 101, "ai:use-case:read");
                history(reader, id(app, owner, "MESSAGE_TEMPLATE", "history"), base + 201, "notification:message:read");
                history(reader, id(app, owner, "WORKFLOW_TEMPLATE", "history"), base + 301, "workflow:template:edit");
                var context = caller(app, owner == null ? 9 : owner);
                for (String type : List.of("AI_PROMPT", "MESSAGE_TEMPLATE", "WORKFLOW_TEMPLATE")) {
                    long revisionId = base + (type.equals("AI_PROMPT") ? 103 : type.equals("MESSAGE_TEMPLATE") ? 203 : 303);
                    var identity = id(app, owner, type, "history");
                    var before = reader.get(context, identity, revisionId);
                    String table = type.equals("AI_PROMPT") ? "ai_prompt_template" : type.equals("MESSAGE_TEMPLATE") ? "message_template" : "workflow_template";
                    String field = type.equals("AI_PROMPT") ? "system_prompt_template" : type.equals("MESSAGE_TEMPLATE") ? "body_template" : "flow_name";
                    jdbc.update("update " + table + " set " + field + " = 'Edited', version_no = version_no + 1 where id = ?", revisionId);
                    assertThat(reader.get(context, identity, revisionId).contentRevision()).isNotEqualTo(before.contentRevision());
                    assertThatThrownBy(() -> reader.get(context, id(app, owner, type, "wrong-parent"), revisionId)).isInstanceOf(RuntimeException.class);
                    if (owner != null) {
                        var otherOwner = id(app, owner == 9 ? 10L : 9L, type, "history");
                        assertThatThrownBy(() -> reader.get(caller(app, owner == 9 ? 10 : 9), otherOwner, revisionId)).isInstanceOf(RuntimeException.class);
                    }
                }
            }
        });
    }
    @Test void sandboxAppAndGlobalRowsRetainActualFactsWithoutAnEffectivePointer() {
        runner().run(c -> {
            assertThat(c).hasNotFailed();
            var repository = c.getBean(io.saasforge.sandbox.port.SandboxConfigurationRepository.class);
            var reader = c.getBean(MetadataRevisionReader.class);
            for (Long app : java.util.Arrays.asList(2L, 3L, null)) {
                var scope = app == null ? io.saasforge.metadata.MetadataScope.GLOBAL : io.saasforge.metadata.MetadataScope.APP;
                long base = app == null ? 900000 : app * 100000 + 50000;
                for (int n = 1; n <= 3; n++) {
                    repository.upsertTemplate(new io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxTemplateDraft(base + 100 + n, scope, app, "history", n, "sha256:" + HASH, "{\"image\":\"test\"}", true, NOW, PrincipalType.SYS_USER, 1L), null);
                    repository.upsertProfile(new io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxProfileDraft(base + 200 + n, scope, app, "history", n, "sha256:" + HASH, 300, false, false, true, NOW, PrincipalType.SYS_USER, 1L), null);
                    repository.upsertProviderRoute(new io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxProviderRouteDraft(base + 300 + n, scope, app, "history", n, scope, app, "history", n, "sha256:" + HASH, "provider", "v1", "sha256:" + HASH, "{\"port\":8080}", true, NOW, PrincipalType.SYS_USER, 1L), null);
                }
                int offset = 100;
                for (String type : List.of("SANDBOX_TEMPLATE", "SANDBOX_PROFILE", "SANDBOX_PROVIDER_ROUTE")) {
                    var identity = new MetadataIdentity(app == null ? MetadataScope.GLOBAL : MetadataScope.APP, app, type, "history");
                    history(reader, identity, base + offset + 1, "sandbox:config:read");
                    var revision = reader.get(caller(app == null ? 2 : app, 9), identity, base + offset + 1);
                    assertThat(revision.effective()).isNull();
                    assertThat(revision.contentRevision()).isEqualTo("sha256:" + HASH);
                    assertThat(revision.changedBy()).isEqualTo(1L);
                    assertThat(revision.changedAt()).isEqualTo(NOW);
                    offset += 100;
                }
            }
        });
    }
    @Test void fileParseRealMaintenanceFactsAndContractPages() {
        runner().run(c -> {
            assertThat(c).hasNotFailed();
            var reader = c.getBean(MetadataRevisionReader.class);
            for (long app : List.of(2L, 3L)) {
                long base = app * 100000 + 60000;
                insert("file_parse_profile", "id", base, "app_id", app, "profile_code", "history", "display_name", "History", "business_handler_code", "handler", "status", "DRAFT", "created_at", now(), "updated_at", now(), "created_by_type", "SYS_USER", "created_by_id", 1L, "updated_by_type", "SYS_USER", "updated_by_id", 1L, "row_version_no", 0);
                insert("document_template", "id", base + 10, "app_id", app, "template_code", "HISTORY_DOC", "template_version", "v1", "template_name", "History", "template_type", "DOCX_TEXT", "source_type", "LOCAL_PATH", "local_path", "/tmp/history.docx", "content_type", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "status", "ACTIVE", "config_payload", json("{}"), "created_at", now(), "updated_at", now(), "created_by_type", "SYS_USER", "created_by_id", 1L, "updated_by_type", "SYS_USER", "updated_by_id", 1L);
                insert("document_template_mapping", "id", base + 11, "app_id", app, "template_id", base + 10, "mapping_code", "history", "mapping_name", "History", "status", "ACTIVE", "mapping_definition", json("{\"fields\":[]}"), "definition_checksum", "checksum", "created_at", now(), "updated_at", now(), "created_by_type", "SYS_USER", "created_by_id", 1L, "updated_by_type", "SYS_USER", "updated_by_id", 1L);
                var document = new DocumentTemplate(base + 10, app, "HISTORY_DOC", "v1", "History",
                        DocumentTemplateType.DOCX_TEXT, DocumentTemplateSource.localPath("/tmp/history.docx"),
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", null,
                        DocumentTemplateStatus.ACTIVE, Map.of(), 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
                var mapping = new DocumentTemplateMapping(base + 11, app, base + 10, "history", "History",
                        DocumentTemplateMappingStatus.ACTIVE, new DocumentTemplateMappingDefinition(List.of()), 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
                var codec = new DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper());
                String snapshot = codec.encode(DocumentTemplateContent.from(document, List.of(mapping)));
                insert("document_template_revision", "id", base + 12, "app_id", app, "template_id", base + 10,
                        "revision_no", 1L, "snapshot_json", snapshot, "digest", codec.digest(snapshot),
                        "changed_by_type", "SYS_USER", "changed_by", 1L, "changed_at", now());
                jdbc.update("update document_template set draft_revision_id=?,content_revision_no=1,version_no=version_no+1,updated_at=now(),updated_by_type='SYS_USER',updated_by_id=1,updated_execution_reference=null where app_id=? and id=?", base + 12, app, base + 10);
                jdbc.update("update document_template set published_revision_id=?,draft_revision_id=null,version_no=version_no+1,updated_at=now(),updated_by_type='SYS_USER',updated_by_id=1,updated_execution_reference=null where app_id=? and id=?", base + 12, app, base + 10);
                insert("document_template_publication_action", "id", base + 13, "app_id", app, "template_id", base + 10,
                        "revision_id", base + 12, "published_by", 1L, "published_at", now());
                insert("contract_template", "id", base + 20, "app_id", app, "template_code", "HISTORY_CONTRACT", "template_name", "History", "biz_scene", "HISTORY", "status", "DRAFT", "created_at", now(), "updated_at", now(), "created_by", 1L, "updated_by", 1L);
                for (int n = 1; n <= 3; n++) {
                    insert("file_parse_profile_version", "id", base + 100 + n, "app_id", app, "profile_id", base, "version_no", n, "business_handler_code", "handler", "status", "DRAFT", "input_policy", json("{\"allowedContentTypes\":[\"image/png\"],\"maxBytes\":1024,\"maxPages\":1,\"maxPixelsPerPage\":1000}"), "stage_config", json("[]"), "output_schema", json("{}"), "quality_policy", json("{\"minQualityScore\":80}"), "review_policy", json("{\"required\":true}"), "retention_policy", json("{\"intermediateDays\":7}"), "content_hash", String.format("%064x", n), "created_at", now(), "updated_at", now(), "created_by_type", "SYS_USER", "created_by_id", 1L, "updated_by_type", "SYS_USER", "updated_by_id", 1L, "row_version_no", 0);
                    insert("contract_template_version", "id", base + 200 + n, "app_id", app, "template_id", base + 20, "version_no", n, "version_name", "Version " + n, "status", "DRAFT", "document_template_id", base + 10, "document_revision_id", base + 12, "document_mapping_id", base + 11, "created_at", now(), "updated_at", now(), "created_by", 1L, "updated_by", 1L);
                }
                var fileIdentity = id(app, null, "FILE_PARSE_PROFILE", "history");
                history(reader, fileIdentity, base + 101, "file-parsing:profile:read");
                history(reader, id(app, null, "CONTRACT_TEMPLATE", Long.toString(base + 20)), base + 201, "contract:template:read");
                assertThat(reader.get(caller(app, 9), id(app, null, "CONTRACT_TEMPLATE", Long.toString(base + 20)), base + 201)
                        .snapshot().canonicalJson()).contains("\"documentRevisionId\":\"" + (base + 12) + "\"");
                var before = reader.get(caller(app, 9), fileIdentity, base + 103);
                assertThat(before.changedBy()).isEqualTo(1L);
                assertThat(before.changedAt()).isEqualTo(NOW);
                jdbc.update("update file_parse_profile_version set row_version_no = 1, content_hash = ?, updated_by_type = 'SYSTEM', updated_by_id = null, updated_by_ref = 'fixture' where id = ?", "b".repeat(64), base + 103);
                var after = reader.get(caller(app, 9), fileIdentity, base + 103);
                assertThat(after.changedBy()).isNull();
                assertThat(after.contentRevision()).isNotEqualTo(before.contentRevision());
            }
        });
    }

    @Test void iamTargetAuthorizationAppendOnlyAndConcurrentParentSerialization() {
        runner().run(c -> {
            assertThat(c).hasNotFailed();
            var service = c.getBean(io.saasforge.iam.application.IamTenantAppInitializationService.class);
            var repository = c.getBean(io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository.class);
            var wrapper = c.getBean(io.saasforge.app.iam.application.IamInitializationHistoryService.class);
            var reader = c.getBean(MetadataRevisionReader.class);
            assertThat(org.springframework.aop.support.AopUtils.isAopProxy(wrapper)).isTrue();
            assertThat(org.springframework.aop.support.AopUtils.isAopProxy(service)).isTrue();
            for (long app : List.of(2L, 3L)) {
                var context = caller(2, 9);
                var template = service.createTemplate(new io.saasforge.iam.core.initialization.CreateTenantAppInitializationTemplateCommand(context, app, "history", "History", "Test"));
                var versions = new java.util.ArrayList<io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateVersion>();
                for (int n = 1; n <= 3; n++) versions.add(service.publishTemplateVersion(new io.saasforge.iam.core.initialization.PublishTenantAppInitializationVersionCommand(context, template.templateId(), "Version " + n, List.of(), List.of(), List.of(), List.of())));
                var page = wrapper.list(context, template.templateId(), 2, 2);
                assertThat(page.total()).isEqualTo(3);
                assertThat(page.items()).extracting(MetadataRevision::id).containsExactly(versions.getFirst().versionId());
                assertThat(page.currentRevisionId()).isEqualTo(versions.getLast().versionId());
                assertThat(wrapper.get(context, template.templateId(), versions.getFirst().versionId()).revision().changedBy()).isEqualTo(1L);
                assertThat(wrapper.compare(context, template.templateId(), versions.getFirst().versionId(), versions.getLast().versionId()).differences()).isNotEmpty();
                assertThatThrownBy(() -> repository.saveTemplateVersion(versions.getFirst())).isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
                assertThatThrownBy(() -> service.deleteTemplateVersion(context, template.templateId(), versions.getLast().versionId())).isInstanceOf(RuntimeException.class);
                var ordinary = restricted(2, 9, "iam:tenant-initialization:read", io.saasforge.security.DataScopeType.ALL);
                if (app == 3) {
                    assertThatThrownBy(() -> service.listTemplates(ordinary, app)).isInstanceOf(RuntimeException.class);
                    assertThatThrownBy(() -> service.listTemplateVersions(ordinary, template.templateId())).isInstanceOf(RuntimeException.class);
                    assertThatThrownBy(() -> wrapper.list(ordinary, template.templateId(), 1, 2)).isInstanceOf(RuntimeException.class);
                    assertThatThrownBy(() -> wrapper.get(ordinary, template.templateId(), versions.getFirst().versionId())).isInstanceOf(RuntimeException.class);
                    assertThatThrownBy(() -> wrapper.compare(ordinary, template.templateId(), versions.getFirst().versionId(), versions.getLast().versionId())).isInstanceOf(RuntimeException.class);
                    assertThatThrownBy(() -> reader.list(context, id(app, null, "IAM_INITIALIZATION_TEMPLATE", template.templateId().toString()), 1, 2)).isInstanceOf(RuntimeException.class);
                } else assertThat(wrapper.list(ordinary, template.templateId(), 1, 2).total()).isEqualTo(3);
                var writeDenied = restricted(2, 9, "iam:tenant-initialization:write", io.saasforge.security.DataScopeType.SELF);
                assertThatThrownBy(() -> service.publishTemplateVersion(new io.saasforge.iam.core.initialization.PublishTenantAppInitializationVersionCommand(writeDenied, template.templateId(), "Denied", List.of(), List.of(), List.of(), List.of()))).isInstanceOf(RuntimeException.class);
                try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                    var start = new java.util.concurrent.CountDownLatch(1);
                    var tasks = new java.util.ArrayList<java.util.concurrent.Future<Long>>();
                    for (int n = 0; n < 2; n++) tasks.add(pool.submit(() -> {
                        start.await();
                        return service.publishTemplateVersion(new io.saasforge.iam.core.initialization.PublishTenantAppInitializationVersionCommand(context, template.templateId(), "Concurrent", List.of(), List.of(), List.of(), List.of())).versionNo();
                    }));
                    start.countDown();
                    assertThat(List.of(tasks.get(0).get(10, java.util.concurrent.TimeUnit.SECONDS), tasks.get(1).get(10, java.util.concurrent.TimeUnit.SECONDS))).containsExactlyInAnyOrder(4L, 5L);
                } catch (Exception failure) { throw new AssertionError(failure); }
                assertThat(wrapper.list(context, template.templateId(), 1, 2).total()).isEqualTo(5);
                assertThatThrownBy(() -> service.deleteTemplateVersion(context, template.templateId(), versions.getFirst().versionId()))
                        .isInstanceOf(io.saasforge.iam.application.IamTenantAppInitializationException.class)
                        .extracting("errorCode").isEqualTo("IAM_TENANT_APP_INIT_PUBLISHED_VERSION_DELETE_FORBIDDEN");
                assertThat(wrapper.list(context, template.templateId(), 1, 2).total()).isEqualTo(5);
            }
            assertThatThrownBy(() -> io.saasforge.iam.application.IamInitializationTargetAccess.require(caller(0, 9), 3L, "read")).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> io.saasforge.iam.application.IamInitializationTargetAccess.require(caller(2, 0), 3L, "read")).isInstanceOf(RuntimeException.class);
        });
    }
    @Test void notificationChannelSpecificRuntimeSelectionsHaveNoSingleHistoryEffectivePointer() {
        runner().run(c -> {
            assertThat(c).hasNotFailed();
            var repository = c.getBean(io.saasforge.notification.port.NotificationRepository.class);
            var reader = c.getBean(MetadataRevisionReader.class);
            for (long app : List.of(2L, 3L)) for (Long owner : java.util.Arrays.asList(null, 9L, 10L)) {
                long first = app * 100000 + (owner == null ? 0 : owner * 1000) + 800;
                String code = "channel-history";
                var channels = List.of(io.saasforge.notification.domain.MessageChannel.SMS,
                        io.saasforge.notification.domain.MessageChannel.EMAIL);
                for (int index = 0; index < channels.size(); index++) {
                    var draft = io.saasforge.notification.domain.MessageTemplate.draft(first + index, app, owner,
                            code, "Channel history", channels.get(index),
                            io.saasforge.notification.domain.MessageType.TRANSACTIONAL, "en", index + 1,
                            null, "Body", null, "{}", "{}", 1L, NOW);
                    repository.saveTemplate(draft);
                    repository.saveTemplate(draft.publish(1L, NOW.plusSeconds(1)));
                }
                long runtimeTenant = owner == null ? 9L : owner;
                for (int index = 0; index < channels.size(); index++) {
                    assertThat(repository.findPublishedTemplate(app, runtimeTenant, code, channels.get(index)))
                            .get().extracting(io.saasforge.notification.domain.MessageTemplate::id)
                            .isEqualTo(first + index);
                }
                var identity = id(app, owner, "MESSAGE_TEMPLATE", code);
                var context = caller(app, runtimeTenant);
                var page = reader.list(context, identity, 1, 2);
                assertThat(page.total()).isEqualTo(2);
                assertThat(page.currentRevisionId()).isEqualTo(first + 1);
                assertThat(page.items()).extracting(MetadataRevision::id).containsExactly(first + 1, first);
                assertThat(page.items()).allSatisfy(row -> assertThat(row.effective()).isNull());
                assertThat(reader.get(context, identity, first).effective()).isNull();
                assertThat(reader.get(context, identity, first + 1).effective()).isNull();
            }
        });
    }
    @Test void notificationDraftCasRejectsStaleWritesAndPublishedContentChanges() {
        runner().run(c -> {
            assertThat(c).hasNotFailed();
            var repository = c.getBean(io.saasforge.notification.port.NotificationRepository.class);
            for (long app : List.of(2L, 3L)) for (Long owner : java.util.Arrays.asList(null, 9L, 10L)) {
                long key = app * 100000 + (owner == null ? 0 : owner * 1000) + 700;
                var draft = io.saasforge.notification.domain.MessageTemplate.draft(key, app, owner, "cas", "CAS", io.saasforge.notification.domain.MessageChannel.INBOX, io.saasforge.notification.domain.MessageType.TRANSACTIONAL, "en", 1, null, "Body", null, "{}", "{}", 1L, NOW);
                repository.saveTemplate(draft);
                var published = draft.publish(1L, NOW.plusSeconds(1));
                repository.saveTemplate(published);
                assertThatThrownBy(() -> repository.saveTemplate(published)).isInstanceOf(RuntimeException.class);
                var forged = new io.saasforge.notification.domain.MessageTemplate(published.id(), published.appId(), published.tenantId(), published.templateCode(), published.templateName(), published.channels(), published.messageType(), published.contentFormat(), published.languageTag(), published.version(), published.status(), published.subjectTemplate(), "Forged content", published.providerTemplateId(), published.variablesSchema(), published.configPayload(), published.publishedAt(), published.publishedBy(), published.createdBy(), published.updatedBy(), published.createdAt(), NOW.plusSeconds(2), published.versionNo() + 1);
                assertThatThrownBy(() -> repository.saveTemplate(forged)).isInstanceOf(RuntimeException.class);
                assertThat(repository.findExactTemplate(app, owner, "cas", key).orElseThrow().bodyTemplate()).isEqualTo("Body");
                assertThat(repository.findExactTemplate(app == 2 ? 3L : 2L, owner, "cas", key)).isEmpty();
                repository.saveTemplate(published.archive(1L, NOW.plusSeconds(2)));
                assertThat(repository.findExactTemplate(app, owner, "cas", key).orElseThrow().status()).isEqualTo(io.saasforge.notification.domain.MessageTemplateStatus.ARCHIVED);
            }
        });
    }
}
