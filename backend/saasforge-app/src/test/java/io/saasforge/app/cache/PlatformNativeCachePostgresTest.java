package io.saasforge.app.cache;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.adapter.transaction.SpringCacheReadGuard;
import io.saasforge.cache.core.CacheLoadCoordinator;
import io.saasforge.cache.core.DefaultCacheGateway;
import io.saasforge.cache.core.ResolvedCachePolicy;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.contract.adapter.persistence.mybatis.ContractTemplateMapper;
import io.saasforge.contract.adapter.persistence.mybatis.ContractTemplateOptionMapper;
import io.saasforge.contract.adapter.persistence.mybatis.ContractTemplateVersionMapper;
import io.saasforge.contract.adapter.persistence.mybatis.MybatisPlusContractTemplateRepositories;
import io.saasforge.document.adapter.persistence.mybatis.DocumentTemplateRevisionMapper;
import io.saasforge.document.adapter.persistence.mybatis.MybatisDocumentTemplateRevisionRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseProfileMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseProfileVersionMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParsingEntityConverter;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseProfileRepository;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamInitializationPublicationMapper;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationExecutionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationTemplateMapper;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationTemplateVersionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.MybatisPlusIamTenantAppInitializationRepository;
import io.saasforge.notification.adapter.persistence.mybatis.MessageEventRuleMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageTemplateMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageDeliveryMapper;
import io.saasforge.notification.adapter.persistence.mybatis.InboxMessageMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageChannelAccountMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MybatisPlusNotificationRepository;
import io.saasforge.notification.adapter.persistence.mybatis.NotificationEntityConverter;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.workflow.adapter.persistence.mybatis.template.WorkflowTemplateMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.template.WorkflowTemplateEntityConverter;
import io.saasforge.workflow.adapter.persistence.mybatis.template.MybatisPlusWorkflowTemplateRepository;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Native Repository and migrated PostgreSQL proof; no mocked descriptor/body SQL. */
@Testcontainers
class PlatformNativeCachePostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    DriverManagerDataSource source;
    JdbcTemplate jdbc;
    SqlSessionTemplate sessions;
    NativeMetadataContentCache cache;
    CacheLoadCoordinator loads;
    SqlCounter counter;
    final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    final Clock clock = Clock.systemUTC();

    @BeforeEach void setup() throws Exception {
        source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source); jdbc.execute("drop schema public cascade"); jdbc.execute("create schema public");
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(source);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 1L, 10L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 2L, 10L);
        var configuration = new MybatisConfiguration();
        for (var mapper : List.of(WorkflowTemplateMapper.class, FileParseProfileMapper.class, FileParseProfileVersionMapper.class,
                DocumentTemplateRevisionMapper.class, ContractTemplateMapper.class, ContractTemplateVersionMapper.class,
                ContractTemplateOptionMapper.class, IamTenantAppInitializationTemplateMapper.class,
                IamTenantAppInitializationTemplateVersionMapper.class, IamInitializationPublicationMapper.class, MessageEventRuleMapper.class)) {
            configuration.addMapper(mapper);
        }
        counter = new SqlCounter(); var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source); factory.setConfiguration(configuration); factory.setPlugins(counter);
        assertThat(configuration.getLocalCacheScope()).isEqualTo(org.apache.ibatis.session.LocalCacheScope.SESSION);
        sessions = new SqlSessionTemplate(factory.getObject()); loads = new CacheLoadCoordinator(4, Duration.ofSeconds(3));
        cache = new NativeMetadataContentCache(new DefaultCacheGateway("platform-native-test",
                (scene, scope) -> new ResolvedCachePolicy(io.saasforge.workflow.adapter.persistence.mybatis.template.WorkflowTemplateContent.DEFINITION.scene().defaultPolicy(), "one"), new CaffeineCacheLayer(clock, 4194304),
                null, loads, new SpringCacheReadGuard(), clock));
    }
    @AfterEach void close() { if (loads != null) loads.close(); }

    @Test void workflowUsesRealRevisionAndNeverSharesAnAppBody() {
        var repository = new MybatisPlusWorkflowTemplateRepository(sessions.getMapper(WorkflowTemplateMapper.class),
                new WorkflowTemplateEntityConverter(json, clock), () -> { }, cache);
        for (long app : List.of(1L, 2L)) {
            jdbc.update("""
                    insert into workflow_template(id,app_id,flow_code,flow_name,version,status,flow_mode,nodes_payload,config_payload,
                    graph_payload,compiled_payload,designer_payload,created_at,updated_at,version_no,
                    created_by_type,created_by_id,updated_by_type,updated_by_id)
                    values (?,?,'generic','Generic',1,'PUBLISHED','GRAPH','[]',?::jsonb,'{"edges":[],"limits":{}}','{}','{}',now(),now(),0,
                    'SYS_USER',1001,'SYS_USER',1001)
                    """, 100 + app, app, "{\"app\":" + app + "}");
            assertThat(repository.findByIdForRuntime(app, 10L, 100 + app).orElseThrow().templateConfig().get("app")).isEqualTo((int) app);
            repository.findByIdForRuntime(app, 10L, 100 + app);
            assertThat(repository.findByIdForRuntime(app == 1 ? 2L : 1L, 10L, 100 + app)).isEmpty();
        }
        assertThat(counter.body("workflow_template", "nodes_payload")).isEqualTo(2);
        jdbc.update("update workflow_template set status='ARCHIVED',version_no=version_no+1,updated_at=now() where id=101");
        assertThat(repository.findByIdForRuntime(1L, 10L, 101L).orElseThrow().status().name()).isEqualTo("ARCHIVED");
        assertThat(counter.body("workflow_template", "nodes_payload")).isEqualTo(3);
    }

    @Test void fileParsingPreservesJsonAndFreshProfileSelectionAcrossApps() {
        var repository = new MybatisFileParseProfileRepository(sessions.getMapper(FileParseProfileMapper.class),
                sessions.getMapper(FileParseProfileVersionMapper.class), new FileParsingEntityConverter(json), cache);
        for (long app : List.of(1L, 2L)) {
            long parent = 200 + app, version = 210 + app;
            fileProfile(app);
            var first = repository.findCurrentPublishedVersion(app, "generic").orElseThrow();
            ((tools.jackson.databind.node.ObjectNode) first.outputSchema()).put("caller", true);
            assertThat(repository.findCurrentPublishedVersion(app, "generic").orElseThrow().outputSchema().has("caller")).isFalse();
            assertThat(repository.findVersionById(app == 1 ? 2L : 1L, version)).isEmpty();
            jdbc.update("update file_parse_profile set current_version_id=null,status='DISABLED' where id=?", parent);
            assertThat(repository.findCurrentPublishedVersion(app, "generic")).isEmpty();
        }
        assertThat(counter.body("file_parse_profile_version", "input_policy")).isEqualTo(2);
    }

    @Test void documentExactSnapshotAndPublicationPointerStayAppScoped() {
        var repository = new MybatisDocumentTemplateRevisionRepository(sessions.getMapper(DocumentTemplateRevisionMapper.class), cache);
        for (long app : List.of(1L, 2L)) {
            long parent = 300 + app, revision = 310 + app;
            String snapshot = document(app, parent, revision);
            assertThat(repository.find(app, parent, revision).orElseThrow().snapshotJson()).isEqualTo(snapshot);
            repository.find(app, parent, revision);
            assertThat(repository.find(app == 1 ? 2L : 1L, parent, revision)).isEmpty();
            assertThat(repository.published(app, parent)).isEmpty();
        }
        assertThat(counter.body("document_template_revision", "snapshot_json")).isEqualTo(2);
    }

    @Test void contractBodiesAndLiveOptionsUseExactAppAndOnePageBatch() {
        var repository = new MybatisPlusContractTemplateRepositories(sessions.getMapper(ContractTemplateMapper.class),
                sessions.getMapper(ContractTemplateVersionMapper.class), sessions.getMapper(ContractTemplateOptionMapper.class), json, cache).versions();
        for (long app : List.of(1L, 2L)) {
            document(app, 300 + app, 310 + app);
            jdbc.update("insert into contract_template(id,app_id,template_code,template_name,biz_scene,status,created_by,updated_by,created_at,updated_at,version_no) values (?,?,'GENERIC','Generic','generic','ACTIVE',1001,1001,now(),now(),0)", 400 + app, app);
            for (int ordinal : List.of(1, 2)) {
                long id = 410 + app * 10 + ordinal;
                jdbc.update("""
                        insert into contract_template_version(id,app_id,template_id,version_no,status,document_template_id,document_revision_id,document_mapping_id,
                        variable_schema,signer_schema,sign_field_schema,sample_data,created_by,updated_by,created_at,updated_at,row_version_no)
                        values (?,?,?,?,'DRAFT',?,?,?,'{}','[]','[]',?::jsonb,1001,1001,now(),now(),0)
                        """, id, app, 400 + app, ordinal, 300 + app, 310 + app, 320 + app, "{\"app\":" + app + "}");
            }
            var page = repository.findPage(app, 400 + app, 0, 20);
            assertThat(page).hasSize(2);
            assertThat(repository.findPage(app, 400 + app, 0, 20)).extracting(row -> row.id()).containsExactlyElementsOf(page.stream().map(row -> row.id()).toList());
            assertThat(repository.findById(app == 1 ? 2L : 1L, page.getFirst().id())).isEmpty();
        }
        assertThat(counter.body("contract_template_version", "sample_data")).isEqualTo(2);
        assertThat(counter.statements.stream().filter(sql -> sql.contains(" from contract_template_signing_policy ")).count()).isEqualTo(4);
    }

    @Test void iamUsesPublicationDigestAndCurrentWithdrawalWithExplicitApp() {
        var repository = new MybatisPlusIamTenantAppInitializationRepository(sessions.getMapper(IamTenantAppInitializationTemplateMapper.class),
                sessions.getMapper(IamTenantAppInitializationTemplateVersionMapper.class), mock(IamTenantAppInitializationExecutionMapper.class),
                json, sessions.getMapper(IamInitializationPublicationMapper.class), cache);
        for (long app : List.of(1L, 2L)) {
            long parent = 500 + app, version = 510 + app;
            iamProfile(app);
            assertThat(repository.findExactVersion(app, parent, version)).isPresent(); repository.findExactVersion(app, parent, version);
            jdbc.update("update sys_tenant_app_initialization_template_version set status='DISABLED' where id=?", version);
            assertThat(repository.findExactVersion(app, parent, version).orElseThrow().status().name()).isEqualTo("DISABLED");
            assertThat(repository.findTemplateVersionById(app == 1 ? 2L : 1L, version)).isEmpty();
        }
        assertThat(counter.body("sys_tenant_app_initialization_template_version", "role_definitions")).isEqualTo(2);
    }

    @Test void notificationRulesPreserveDisabledPrivateShadowingOnActualSql() {
        var repository = new MybatisPlusNotificationRepository( mock(MessageTemplateMapper.class), sessions.getMapper(MessageEventRuleMapper.class),
                mock(MessageRequestMapper.class), mock(MessageDeliveryMapper.class), mock(InboxMessageMapper.class),
                mock(MessageChannelAccountMapper.class), new NotificationEntityConverter(), cache);
        for (long app : List.of(1L, 2L)) {
            for (Long tenant : java.util.Arrays.asList(null, 10L)) {
                long id = 600 + app * 10 + (tenant == null ? 1 : 2);
                jdbc.update("""
                        insert into message_event_rule(id,app_id,tenant_id,rule_code,rule_name,trigger_kind,trigger_code,trigger_schema_version,status,priority,
                        condition_payload,recipient_strategy,template_bindings,context_enrichments,throttle_policy,idempotency_policy,created_by,updated_by,created_at,updated_at,version_no)
                        values (?,?,?,'generic','Generic','EVENT','generic.event',1,'ENABLED',0,?::jsonb,'[]','[]','[]','{}','{}',1001,1001,now(),now(),0)
                        """, id, app, tenant, "{\"app\":" + app + "}");
            }
            var key = MessageTriggerKey.event("generic.event", 1);
            assertThat(repository.findEnabledEventRules(app, 10L, key)).extracting(row -> row.id()).containsExactly(600 + app * 10 + 2);
            repository.findEnabledEventRules(app, 10L, key);
            jdbc.update("update message_event_rule set status='DISABLED',version_no=version_no+1 where id=?", 600 + app * 10 + 2);
            assertThat(repository.findEnabledEventRules(app, 10L, key)).isEmpty();
        }
        assertThat(counter.body("message_event_rule", "condition_payload")).isEqualTo(2);
    }

    private void fileProfile(long app) {
        long parent = 200 + app, version = 210 + app;
            jdbc.update("""
                    insert into file_parse_profile(id,app_id,profile_code,display_name,business_handler_code,status,created_at,updated_at,
                    created_by_type,created_by_id,updated_by_type,updated_by_id,row_version_no)
                    values (?,?,'generic','Generic','generic','ACTIVE',now(),now(),'SYS_USER',1001,'SYS_USER',1001,0)
                    """, parent, app);
            jdbc.update("""
                    insert into file_parse_profile_version(id,app_id,profile_id,version_no,business_handler_code,status,input_policy,stage_config,
                    output_schema,quality_policy,review_policy,retention_policy,content_hash,created_at,updated_at,published_at,
                    created_by_type,created_by_id,updated_by_type,updated_by_id,published_by_type,published_by_id,published_display_name,row_version_no)
                    values (?,?,?,1,'generic','PUBLISHED','{"allowedContentTypes":["image/png"],"maxBytes":1024,"maxPages":1,"maxPixelsPerPage":1000}',
                    '[]',?::jsonb,'{"minQualityScore":80}','{"required":true}','{"intermediateDays":7}',?,
                    now(),now(),now(),'SYS_USER',1001,'SYS_USER',1001,'SYS_USER',1001,'Generic',0)
                    """, version, app, parent, "{\"type\":\"object\",\"app\":" + app + "}", "a".repeat(64));
            jdbc.update("update file_parse_profile set current_version_id=? where id=?", version, parent);
    }

    private void iamProfile(long app) {
        long parent = 500 + app, version = 510 + app;
            jdbc.update("""
                    insert into sys_tenant_app_initialization_template(id,app_id,template_code,template_name,status,created_by_type,created_by_id,
                    updated_by_type,updated_by_id,created_at,updated_at) values (?,?,'generic','Generic','DISABLED','SYS_USER',1001,'SYS_USER',1001,now(),now())
                    """, parent, app);
            jdbc.update("""
                    insert into sys_tenant_app_initialization_template_version(id,app_id,template_id,version_no,status,created_by_type,created_by_id,created_at,published_at)
                    values (?,?,?,1,'PUBLISHED','SYS_USER',1001,now(),now())
                    """, version, app, parent);
            jdbc.update("""
                    insert into sys_tenant_app_initialization_publication(app_id,template_id,version_id,snapshot_json,digest,actor_type,actor_id,published_at)
                    select app_id,template_id,id,'{}',?,'SYS_USER',1001,published_at from sys_tenant_app_initialization_template_version where id=?
                    """, "a".repeat(64), version);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("helperIsolationCases")
    void fileParsingEmptyCurrentSelectionHonorsDatabaseIsolation(org.springframework.transaction.annotation.Isolation isolation, boolean helper) {
        fileProfile(1L);
        jdbc.update("update file_parse_profile set status='DISABLED',current_version_id=null where id=201");
        var repository = new MybatisFileParseProfileRepository(sessions.getMapper(FileParseProfileMapper.class),
                sessions.getMapper(FileParseProfileVersionMapper.class), new FileParsingEntityConverter(json), helper ? cache : null);
        readOnly(isolation, () -> {
            assertThat(repository.findCurrentPublishedVersion(1L, "generic")).isEmpty();
            assertThat(repository.findCurrentPublishedVersion(1L, "generic")).isEmpty();
            outside().update("update file_parse_profile set status='ACTIVE',current_version_id=211 where id=201");
            if (isolation == org.springframework.transaction.annotation.Isolation.REPEATABLE_READ) {
                assertThat(repository.findCurrentPublishedVersion(1L, "generic")).isEmpty();
            } else {
                assertThat(repository.findCurrentPublishedVersion(1L, "generic")).isPresent();
                assertThat(repository.findCurrentPublishedVersion(1L, "generic")).isPresent();
                outside().update("update file_parse_profile set status='DISABLED',current_version_id=null where id=201");
                assertThat(repository.findCurrentPublishedVersion(1L, "generic")).isEmpty();
            }
        });
        assertThat(counter.statements.stream().filter(sql -> sql.contains(" from file_parse_profile ")).count()).isGreaterThanOrEqualTo(3);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("helperIsolationCases")
    void iamEmptyActiveSelectionHonorsDatabaseIsolation(org.springframework.transaction.annotation.Isolation isolation, boolean helper) {
        iamProfile(1L);
        var repository = new MybatisPlusIamTenantAppInitializationRepository(sessions.getMapper(IamTenantAppInitializationTemplateMapper.class),
                sessions.getMapper(IamTenantAppInitializationTemplateVersionMapper.class), mock(IamTenantAppInitializationExecutionMapper.class),
                json, sessions.getMapper(IamInitializationPublicationMapper.class), helper ? cache : null);
        readOnly(isolation, () -> {
            assertThat(repository.findActiveVersionByAppId(1L)).isEmpty();
            assertThat(repository.findActiveVersionByAppId(1L)).isEmpty();
            outside().update("update sys_tenant_app_initialization_template set status='ACTIVE',active_version_id=511 where id=501");
            if (isolation == org.springframework.transaction.annotation.Isolation.REPEATABLE_READ) {
                assertThat(repository.findActiveVersionByAppId(1L)).isEmpty();
            } else {
                assertThat(repository.findActiveVersionByAppId(1L)).isPresent();
                assertThat(repository.findActiveVersionByAppId(1L)).isPresent();
                outside().update("update sys_tenant_app_initialization_template set status='DISABLED',active_version_id=null where id=501");
                assertThat(repository.findActiveVersionByAppId(1L)).isEmpty();
            }
        });
        assertThat(counter.statements.stream().filter(sql -> sql.contains(" from sys_tenant_app_initialization_template ")).count()).isGreaterThanOrEqualTo(3);
    }

    @Test void absentHelperIamExactLockAlwaysExecutesJdbc() {
        iamProfile(1L);
        var repository = new MybatisPlusIamTenantAppInitializationRepository(sessions.getMapper(IamTenantAppInitializationTemplateMapper.class),
                sessions.getMapper(IamTenantAppInitializationTemplateVersionMapper.class), mock(IamTenantAppInitializationExecutionMapper.class),
                json, sessions.getMapper(IamInitializationPublicationMapper.class), null);
        new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source))
                .executeWithoutResult(status -> {
                    assertThat(repository.lockExactTemplate(1L, 501L)).isPresent();
                    assertThat(repository.lockExactTemplate(1L, 501L)).isPresent();
                });
        assertThat(counter.statements.stream().filter(sql -> sql.contains(" from sys_tenant_app_initialization_template ")
                && sql.endsWith("for update")).count()).isEqualTo(2);
    }

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> helperIsolationCases() {
        return java.util.stream.Stream.of(org.springframework.transaction.annotation.Isolation.READ_COMMITTED,
                org.springframework.transaction.annotation.Isolation.REPEATABLE_READ).flatMap(isolation ->
                java.util.stream.Stream.of(true, false).map(helper -> org.junit.jupiter.params.provider.Arguments.of(isolation, helper)));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = org.springframework.transaction.annotation.Isolation.class,
            names = {"READ_COMMITTED", "REPEATABLE_READ"})
    void absentHelperWorkflowEmptySelectionStillExecutesJdbc(org.springframework.transaction.annotation.Isolation isolation) {
        var repository = new MybatisPlusWorkflowTemplateRepository(sessions.getMapper(WorkflowTemplateMapper.class),
                new WorkflowTemplateEntityConverter(json, clock), () -> { }, null);
        readOnly(isolation, () -> {
            assertThat(repository.findCurrentPublished(1L, 10L, "generic")).isEmpty();
            assertThat(repository.findCurrentPublished(1L, 10L, "generic")).isEmpty();
            outside().update("""
                    insert into workflow_template(id,app_id,flow_code,flow_name,version,status,flow_mode,nodes_payload,config_payload,
                    graph_payload,compiled_payload,designer_payload,created_at,updated_at,version_no,
                    created_by_type,created_by_id,updated_by_type,updated_by_id)
                    values (101,1,'generic','Generic',1,'PUBLISHED','GRAPH','[]','{}','{"edges":[],"limits":{}}','{}','{}',now(),now(),0,
                    'SYS_USER',1001,'SYS_USER',1001)
                    """);
            assertThat(repository.findCurrentPublished(1L, 10L, "generic").isPresent())
                    .isEqualTo(isolation == org.springframework.transaction.annotation.Isolation.READ_COMMITTED);
        });
        assertThat(counter.statements.stream().filter(sql -> sql.contains(" from workflow_template ")).count()).isEqualTo(3);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = org.springframework.transaction.annotation.Isolation.class,
            names = {"READ_COMMITTED", "REPEATABLE_READ"})
    void absentHelperNotificationEmptyRuleSelectionStillExecutesJdbc(org.springframework.transaction.annotation.Isolation isolation) {
        var repository = new MybatisPlusNotificationRepository( mock(MessageTemplateMapper.class), sessions.getMapper(MessageEventRuleMapper.class),
                mock(MessageRequestMapper.class), mock(MessageDeliveryMapper.class), mock(InboxMessageMapper.class),
                mock(MessageChannelAccountMapper.class), new NotificationEntityConverter(), null);
        var key = MessageTriggerKey.event("generic.event", 1);
        readOnly(isolation, () -> {
            assertThat(repository.findEnabledEventRules(1L, 10L, key)).isEmpty();
            assertThat(repository.findEnabledEventRules(1L, 10L, key)).isEmpty();
            outside().update("""
                    insert into message_event_rule(id,app_id,rule_code,rule_name,trigger_kind,trigger_code,trigger_schema_version,status,priority,
                    condition_payload,recipient_strategy,template_bindings,context_enrichments,throttle_policy,idempotency_policy,created_by,updated_by,created_at,updated_at,version_no)
                    values (611,1,'generic','Generic','EVENT','generic.event',1,'ENABLED',0,'{}','[]','[]','[]','{}','{}',1001,1001,now(),now(),0)
                    """);
            assertThat(repository.findEnabledEventRules(1L, 10L, key).isEmpty())
                    .isEqualTo(isolation == org.springframework.transaction.annotation.Isolation.REPEATABLE_READ);
        });
        assertThat(counter.statements.stream().filter(sql -> sql.contains(" from message_event_rule ")).count()).isEqualTo(3);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("contractParentCases")
    void contractParentItselfReloadsAbsentAndNoCurrentUnderSession(org.springframework.transaction.annotation.Isolation isolation, boolean byCode) {
        document(1L, 301L, 311L);
        var repository = new MybatisPlusContractTemplateRepositories(sessions.getMapper(ContractTemplateMapper.class),
                sessions.getMapper(ContractTemplateVersionMapper.class), sessions.getMapper(ContractTemplateOptionMapper.class), json, cache).templates();
        java.util.function.Supplier<java.util.Optional<io.saasforge.contract.domain.ContractTemplate>> parent = () ->
                byCode ? repository.findByCode(1L, "GENERIC") : repository.findById(1L, 401L);
        readOnly(isolation, () -> {
            assertThat(parent.get()).isEmpty(); assertThat(parent.get()).isEmpty();
            outside().update("insert into contract_template(id,app_id,template_code,template_name,biz_scene,status,created_by,updated_by,created_at,updated_at,version_no) values (401,1,'GENERIC','Generic','generic','ACTIVE',1001,1001,now(),now(),0)");
            var noCurrent = parent.get();
            if (isolation == org.springframework.transaction.annotation.Isolation.READ_COMMITTED) {
                assertThat(noCurrent.orElseThrow().currentPublishedVersionId()).isNull();
            } else assertThat(noCurrent).isEmpty();
            outside().update("""
                    insert into contract_template_version(id,app_id,template_id,version_no,status,document_template_id,document_revision_id,document_mapping_id,
                    variable_schema,signer_schema,sign_field_schema,sample_data,created_by,updated_by,created_at,updated_at,row_version_no)
                    values (411,1,401,1,'DRAFT',301,311,321,'{}','[]','[]','{}',1001,1001,now(),now(),0)
                    """);
            outside().update("update contract_template_version set status='PUBLISHED',published_by=1001,published_at=now() where id=411");
            outside().update("update contract_template set current_published_version_id=411 where id=401");
            var published = parent.get();
            if (isolation == org.springframework.transaction.annotation.Isolation.READ_COMMITTED) {
                assertThat(published.orElseThrow().currentPublishedVersionId()).isEqualTo(411L);
            } else assertThat(published).isEmpty();
        });
        // No version Repository read can flush or conceal a stale parent probe in this test.
        assertThat(counter.statements.stream().filter(sql -> sql.contains(" from contract_template ")).count()).isEqualTo(4);
    }

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> contractParentCases() {
        return helperIsolationCases();
    }

    private void readOnly(org.springframework.transaction.annotation.Isolation isolation, Runnable work) {
        var transaction = new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
        transaction.setReadOnly(true); transaction.setIsolationLevel(isolation.value());
        transaction.executeWithoutResult(status -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
            work.run();
        });
    }
    private JdbcTemplate outside() {
        return new JdbcTemplate(new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword()));
    }

    private String document(long app, long parent, long revision) {
        jdbc.update("""
                insert into document_template(id,app_id,template_code,template_version,template_name,template_type,source_type,local_path,content_type,status,created_at,updated_at,created_by_type,created_by_id,updated_by_type,updated_by_id)
                values (?,?,'generic','v1','Generic','PDF_ACROFORM','LOCAL_PATH','fixture.pdf','application/pdf','DRAFT',now(),now(),'SYS_USER',1001,'SYS_USER',1001)
                """, parent, app);
        String snapshot = "{\"template\":{\"appId\":" + app + ",\"id\":" + parent + ",\"templateCode\":\"generic\",\"templateVersion\":\"v1\"},\"mappings\":[{\"appId\":" + app + ",\"templateId\":" + parent + ",\"id\":" + (320 + app) + "}]}";
        jdbc.update("insert into document_template_revision(id,app_id,template_id,revision_no,snapshot_json,digest,changed_by_type,changed_by,changed_at) values (?,?,?,1,?,?,'SYS_USER',1001,now())",
                revision, app, parent, snapshot, Sha256Digests.bytes(snapshot.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        return snapshot;
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
    static class SqlCounter implements Interceptor {
        final List<String> statements = new CopyOnWriteArrayList<>();
        @Override public Object intercept(Invocation invocation) throws Throwable {
            statements.add(((StatementHandler) invocation.getTarget()).getBoundSql().getSql().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ").trim());
            return invocation.proceed();
        }
        long body(String table, String column) { return statements.stream().filter(sql -> sql.startsWith("select") && sql.contains(" from " + table + " ") && (sql.substring(0, sql.indexOf(" from ")).contains(column) || sql.substring(0, sql.indexOf(" from ")).contains("*"))).count(); }
    }
}
