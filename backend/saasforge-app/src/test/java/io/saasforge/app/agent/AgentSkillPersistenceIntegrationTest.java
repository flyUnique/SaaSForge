package io.saasforge.app.agent;


import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.skill.AgentSkillCommands;
import io.saasforge.agent.application.skill.AgentSkillImpactService;
import io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository;
import io.saasforge.agent.application.skill.AgentSkillService;
import io.saasforge.agent.application.skill.AgentSkillViews;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityStatus;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.application.security.AgentManagementAccess;
import io.saasforge.error.ApplicationException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class AgentSkillPersistenceIntegrationTest {

    private static final Long APP_ID = 990004L;
    private static final Long OTHER_APP_ID = 990005L;
    private static final Long TENANT_ONE_ID = 990301L;
    private static final Long TENANT_TWO_ID = 990302L;
    private static final Long ACTOR_ID = 9011L;
    private static final Instant NOW = Instant.parse("2026-08-27T18:15:00Z");
    private static final String HEX = "a".repeat(64);
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AgentCapabilityRepository capabilities;

    @Autowired
    private AgentSkillDefinitionRepository skillDefinitions;

    @Autowired
    private AgentSkillReleaseRepository skillReleases;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private io.saasforge.security.AuthorizationPort authorization;

    @Autowired
    private io.saasforge.agent.port.metadata.AgentPublicationSelectionPort selections;

    @Autowired
    private AgentSkillLifecycleRepository lifecycle;

    @Autowired
    private AgentSkillImpactService impacts;

    private AgentSkillService skills;
    private AgentCurrentSecurityContextResolver identities;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void setUp() {
        AgentPostgresFixtureReset.reset(jdbcTemplate, POSTGRES);
        seedApp(APP_ID, "skill-agent-test", "Skill Agent Test");
        seedApp(OTHER_APP_ID, "skill-agent-other-test", "Skill Agent Other Test");
        seedTenant(TENANT_ONE_ID, "skill-tenant-one", "Skill Tenant One");
        seedTenant(TENANT_TWO_ID, "skill-tenant-two", "Skill Tenant Two");
        long connectionId = 881000L;
        for (Long app : List.of(APP_ID, OTHER_APP_ID)) {
            for (Long tenant : List.of(TENANT_ONE_ID, TENANT_TWO_ID)) {
                jdbcTemplate.update("""
                        insert into agent_mcp_connection (id,app_id,tenant_id,connection_code,connection_name,transport,
                            endpoint_uri,secret_refs,egress_policy,status,created_by_type,created_by_id,created_at,updated_at,version_no)
                        values (?,?,?,'documents','Documents','STREAMABLE_HTTP','https://mcp.example/runtime',
                            '{}','{}','ACTIVE','SYS_USER',1,now(),now(),0)
                        """, ++connectionId, app, tenant);
            }
        }
        AtomicLong ids = new AtomicLong(991000L);
        var executor = org.mockito.Mockito.mock(CapabilityExecutor.class);
        org.mockito.Mockito.when(executor.executionTarget()).thenReturn(AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
        org.mockito.Mockito.when(executor.supports(org.mockito.ArgumentMatchers.any())).thenReturn(true);
        identities = org.mockito.Mockito.mock(AgentCurrentSecurityContextResolver.class);
        org.mockito.Mockito.when(identities.resolve(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
            io.saasforge.agent.core.run.AgentRunIdentitySnapshot identity = invocation.getArgument(0);
            if (identity.tenantId() == 1L) return platformContext(identity.sourceAppId());
            return manager(identity.tenantId(), identity.sourceAppId(), identity.principalId(), Set.of(
                    "agent:skill:manage", "agent:skill:read", "agent:skill:publish",
                    "agent:skill:security-retire", "agent:skill:delete"));
        });
        skills = new AgentSkillService(
                skillDefinitions,
                skillReleases,
                capabilities,
                new TransactionTemplate(transactionManager),
                ids::incrementAndGet,
                Clock.fixed(NOW, ZoneOffset.UTC),
                selections, List.of(executor), new AgentManagementAccess(identities, authorization), lifecycle, impacts);
    }

    @Test
    void tenantPublicationChecksTheOwningMcpDirectoryAndSharedPublicationDefersResolution() {
        var tenant = tenantContext(TENANT_ONE_ID);
        var definition = skills.create(tenant, new AgentSkillCommands.CreateDefinition(
                MetadataScope.TENANT, "mcp-tenant", "Tenant", null));
        var staged = skills.createRelease(tenant, releaseCommand(MetadataScope.TENANT,
                definition.summary().definitionId(), "Tenant body", Set.of(), Set.of(), "tenant-skill"));
        jdbcTemplate.update("""
                update agent_mcp_connection set status='DISABLED', version_no=version_no+1
                where app_id=? and tenant_id=? and connection_code='documents'
                """, APP_ID, TENANT_ONE_ID);
        assertThatThrownBy(() -> publish(tenant, MetadataScope.TENANT, staged))
                .extracting("errorCode").isEqualTo("AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE");
        var platform = platformContext();
        var shared = skills.create(platform, new AgentSkillCommands.CreateDefinition(
                MetadataScope.APP, "mcp-shared", "Shared", null));
        var candidate = skills.createRelease(platform, releaseCommand(MetadataScope.APP,
                shared.summary().definitionId(), "Shared body", Set.of(), Set.of(), "shared-skill"));
        assertThat(publish(platform, MetadataScope.APP, candidate).status()).isEqualTo(AgentSkillReleaseStatus.ACTIVE);
    }

    @Test
    void supportsReverseLookupsWithoutRequiringTheConsumerTenant() {
        var keys = jdbcTemplate.queryForList("""
                select tablename || ':' || pg_get_indexdef(indexrelid, 1, true) || ',' ||
                       pg_get_indexdef(indexrelid, 2, true)
                from pg_indexes i
                join pg_index j on j.indexrelid = to_regclass(i.schemaname || '.' || i.indexname)
                where schemaname = current_schema() and j.indisvalid
                  and tablename in ('agent_release_skill', 'agent_skill_release_skill',
                                    'agent_run', 'agent_metadata_installation_publication')
                """, String.class);
        assertThat(keys).contains(
                "agent_release_skill:app_id,skill_release_id",
                "agent_skill_release_skill:app_id,dependency_release_id",
                "agent_run:source_app_id,agent_release_id",
                "agent_metadata_installation_publication:app_id,previous_selected_version_id");
    }

    @Test
    void explicitAppCatalogPreservesSharedChoicesWhileDefaultCatalogRetainsTenantOverrides() {
        var shared = skills.create(platformContext(), new AgentSkillCommands.CreateDefinition(
                io.saasforge.metadata.MetadataScope.APP, "shared-guide", "Shared Guide", null));
        var override = skills.create(tenantContext(TENANT_ONE_ID), new AgentSkillCommands.CreateDefinition(
                io.saasforge.metadata.MetadataScope.TENANT, "shared-guide", "Tenant Guide", null));
        var other = skills.create(platformContext(OTHER_APP_ID), new AgentSkillCommands.CreateDefinition(
                io.saasforge.metadata.MetadataScope.APP, "shared-guide", "Other App Guide", null));
        var second = skills.create(platformContext(), new AgentSkillCommands.CreateDefinition(
                io.saasforge.metadata.MetadataScope.APP, "second-guide", "Second Guide", null));

        assertThat(skills.list(tenantContext(TENANT_ONE_ID), 20, null).items())
                .extracting(AgentSkillViews.DefinitionSummary::definitionId)
                .containsExactly(override.summary().definitionId(), second.summary().definitionId());
        var firstPage = skills.list(tenantContext(TENANT_ONE_ID), io.saasforge.metadata.MetadataScope.APP, 1, null);
        assertThat(firstPage.items()).extracting(AgentSkillViews.DefinitionSummary::definitionId)
                .containsExactly(shared.summary().definitionId());
        assertThat(firstPage.nextDefinitionId()).isEqualTo(shared.summary().definitionId());
        var lastPage = skills.list(tenantContext(TENANT_ONE_ID), io.saasforge.metadata.MetadataScope.APP,
                1, firstPage.nextDefinitionId());
        assertThat(lastPage.items()).extracting(AgentSkillViews.DefinitionSummary::definitionId)
                .containsExactly(second.summary().definitionId());
        assertThat(lastPage.nextDefinitionId()).isNull();
        assertThat(skills.list(platformContext(OTHER_APP_ID), io.saasforge.metadata.MetadataScope.APP, 20, null).items())
                .extracting(AgentSkillViews.DefinitionSummary::definitionId)
                .containsExactly(other.summary().definitionId());
    }

    @Test
    void nativeLoadingKeepsFrozenSharedVersionsAfterTenantOverridesInTwoApps() {
        for (Long appId : List.of(APP_ID, OTHER_APP_ID)) {
            var platform = platformContext(appId);
            var tenant = tenantContext(TENANT_ONE_ID, appId);
            var sharedDefinition = skills.create(platform, new AgentSkillCommands.CreateDefinition(
                    io.saasforge.metadata.MetadataScope.APP, "frozen-guide", "Shared Guide", null));
            var shared = skills.createRelease(platform, nativeReleaseCommand(
                    io.saasforge.metadata.MetadataScope.APP, sharedDefinition.summary().definitionId(),
                    "Shared instructions for " + appId, Set.of(), Set.of(), "shared-" + appId));
            shared = skills.publish(platform, new AgentSkillCommands.PublishRelease(
                    io.saasforge.metadata.MetadataScope.APP, shared.definitionId(), shared.releaseId(), shared.versionNo()));
            var access = MetadataOwner.tenant(appId, TENANT_ONE_ID);
            var release = org.mockito.Mockito.mock(io.saasforge.agent.core.definition.AgentRelease.class);
            org.mockito.Mockito.when(release.scope()).thenReturn(access);
            org.mockito.Mockito.when(release.id()).thenReturn(770L);
            org.mockito.Mockito.when(release.skillBindings()).thenReturn(List.of(
                    new io.saasforge.agent.core.definition.AgentReleaseSkillBinding(
                            shared.releaseId(), new AgentSkillRef("frozen-guide", 1), shared.contentHash())));
            var nativeRepository = new io.saasforge.agent.adapter.agentscope.skill.ReleasedAgentSkillRepository(
                    access, release, skillReleases);
            assertThat(nativeRepository.getSkill("frozen-guide").getSkillContent())
                    .isEqualTo("Shared instructions for " + appId);

            var overrideDefinition = skills.create(tenant, new AgentSkillCommands.CreateDefinition(
                    io.saasforge.metadata.MetadataScope.TENANT, "frozen-guide", "Tenant Guide", null));
            var override = skills.createRelease(tenant, nativeReleaseCommand(
                    io.saasforge.metadata.MetadataScope.TENANT, overrideDefinition.summary().definitionId(),
                    "Tenant override", Set.of(), Set.of(), "override-" + appId));
            override = skills.publish(tenant, new AgentSkillCommands.PublishRelease(
                    io.saasforge.metadata.MetadataScope.TENANT, override.definitionId(), override.releaseId(), override.versionNo()));
            assertThat(skillReleases.findVisibleByDefinitionCodeAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(access), "frozen-guide", 1))
                    .get().extracting(io.saasforge.agent.core.skill.AgentSkillRelease::id)
                    .isEqualTo(override.releaseId());
            assertThat(nativeRepository.getSkill("frozen-guide").getSkillContent())
                    .isEqualTo("Shared instructions for " + appId);
            // A newly created runtime must resolve the same frozen ID, independent of cached state.
            assertThat(new io.saasforge.agent.adapter.agentscope.skill.ReleasedAgentSkillRepository(
                            access, release, skillReleases).getSkill("frozen-guide").getSkillContent())
                    .isEqualTo("Shared instructions for " + appId);
            assertThat(skillReleases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(
                    appId.equals(APP_ID) ? OTHER_APP_ID : APP_ID, TENANT_ONE_ID)), shared.releaseId())).isEmpty();
        }
    }

    @Test
    void retirementChecksExactAppAndAllConsumingTenantsWithoutExposingThem() {
        for (long app : List.of(APP_ID, OTHER_APP_ID)) {
            var platform = platformContext(app);
            var tenant = tenantContext(TENANT_ONE_ID, app);
            var root = skills.create(platform, new AgentSkillCommands.CreateDefinition(
                    MetadataScope.APP, "base-guide", "Base", null));
            var target = publish(platform, MetadataScope.APP, skills.createRelease(platform, nativeReleaseCommand(
                    MetadataScope.APP, root.summary().definitionId(), "Base", Set.of(), Set.of(), "base-v1")));
            var consumerRoot = skills.create(tenant, new AgentSkillCommands.CreateDefinition(
                    MetadataScope.TENANT, "tenant-guide", "Tenant", null));
            var staged = skills.createRelease(tenant, nativeReleaseCommand(MetadataScope.TENANT,
                    consumerRoot.summary().definitionId(), "Tenant", Set.of(new AgentSkillRef("base-guide", 1)),
                    Set.of(), "tenant-v1"));
            assertThat(preview(platform, MetadataScope.APP, target.definitionId(), target.releaseId())
                    .canRetire()).isTrue();
            var consumer = publish(tenant, MetadataScope.TENANT, staged);
            var impact = preview(platform, MetadataScope.APP, target.definitionId(), target.releaseId());
            assertThat(impact.hasOtherBlockers()).isTrue();
            assertThat(impact.canRetire()).isFalse();
            assertThat(impact.references()).isEmpty();
            assertThat(skillReleases.activeVersionReferences(MetadataOwner.app(app), target.releaseId()))
                    .singleElement().satisfies(ref -> {
                        assertThat(ref.versionId()).isEqualTo(consumer.releaseId());
                        assertThat(ref.resourceType()).isEqualTo("AGENT_SKILL_RELEASE");
                    });
            var otherApp = app == APP_ID ? OTHER_APP_ID : APP_ID;
            assertThat(skillReleases.hasBlockingReferences(MetadataOwner.app(otherApp), target.definitionId(), target.releaseId())).isFalse();
            assertThat(skillReleases.hasBlockingReferences(MetadataOwner.tenant(app, TENANT_ONE_ID), target.definitionId(), target.releaseId()))
                    .isFalse();
            assertThatThrownBy(() -> preview(platformContext(otherApp), MetadataScope.APP,
                    target.definitionId(), target.releaseId())).extracting("errorCode").isEqualTo("AGENT_SKILL_RELEASE_NOT_FOUND");
            assertThatThrownBy(() -> preview(tenantContext(TENANT_TWO_ID, app), MetadataScope.TENANT,
                    consumer.definitionId(), consumer.releaseId())).extracting("errorCode").isEqualTo("AGENT_SKILL_RELEASE_NOT_FOUND");
            assertThatThrownBy(() -> retire(platform, MetadataScope.APP, target))
                    .isInstanceOf(ApplicationException.class)
                    .hasMessageNotContaining("tenant-guide").extracting("errorCode").isEqualTo("AGENT_SKILL_RELEASE_IN_USE");

            var next = publish(platform, MetadataScope.APP, skills.createRelease(platform, nativeReleaseCommand(
                    MetadataScope.APP, target.definitionId(), "Next", Set.of(), Set.of(), "base-v2")));
            retire(platform, MetadataScope.APP, next);
            assertThatThrownBy(() -> retire(platform, MetadataScope.APP, target))
                    .extracting("errorCode").isEqualTo("AGENT_SKILL_RELEASE_IN_USE");
            retire(tenant, MetadataScope.TENANT, consumer);
            retire(platform, MetadataScope.APP, target);
            assertThat(preview(platform, MetadataScope.APP, target.definitionId(), target.releaseId())
                    .canRetire()).isFalse();
        }
    }

    @Test
    void reloadsTheSessionUnderTheReleaseLockAndBeforeReturningAnySkillReceipt() {
        var scope = MetadataScope.TENANT;
        var caller = tenantContext(TENANT_ONE_ID);
        var current = manager(TENANT_ONE_ID, APP_ID, ACTOR_ID, Set.of("agent:skill:read"));
        var target = createStagedTenantSkill(TENANT_ONE_ID, "recheck");
        var command = new AgentSkillCommands.ReleaseAction(scope, target.definitionId(), target.releaseId(),
                target.versionNo(), "no longer needed", "check-operator");
        var observer = new TransactionTemplate(transactionManager);
        observer.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        org.mockito.Mockito.doAnswer(invocation -> {
            var available = observer.execute(status -> jdbcTemplate.queryForList("""
                    select id from agent_skill_release where app_id=? and tenant_id=? and id=?
                    for update skip locked
                    """, Long.class, APP_ID, TENANT_ONE_ID, target.releaseId()));
            assertThat(available).isEmpty();
            return current;
        }).when(identities).resolve(org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(() -> skills.abandon(caller, command)).extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThat(jdbcTemplate.queryForObject("""
                select status from agent_skill_release where app_id=? and tenant_id=? and id=?
                """, String.class, APP_ID, TENANT_ONE_ID, target.releaseId())).isEqualTo("STAGED");
        org.mockito.Mockito.doReturn(caller).when(identities).resolve(org.mockito.ArgumentMatchers.any());
        var receipt = skills.abandon(caller, command);
        assertThat(receipt.status()).isEqualTo("ABANDONED");
        org.mockito.Mockito.doReturn(current).when(identities).resolve(org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(() -> skills.abandon(caller, command)).extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThatThrownBy(() -> skills.operation(caller, scope, "check-operator"))
                .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
    }

    @Test
    void stagedAbandonmentKeepsFrozenContentRequiresBothPermissionsAndIsIsolatedByApp() {
        for (long app : List.of(APP_ID, OTHER_APP_ID)) {
            var scope = MetadataScope.TENANT;
            var manager = manager(TENANT_ONE_ID, app, ACTOR_ID, Set.of("agent:skill:manage", "agent:skill:read"));
            var other = tenantContext(TENANT_ONE_ID, app == APP_ID ? OTHER_APP_ID : APP_ID);
            var root = skills.create(manager, new AgentSkillCommands.CreateDefinition(scope, "abandon", "Abandon", null));
            var target = skills.createRelease(manager, nativeReleaseCommand(scope, root.summary().definitionId(),
                    "Unreleased draft", Set.of(), Set.of(), "candidate"));
            var command = new AgentSkillCommands.ReleaseAction(scope, target.definitionId(),
                    target.releaseId(), target.versionNo(), "  superseded  ", "discard");
            var mode = AgentSkillImpactService.Mode.ABANDON;
            var preview = impacts.preview(manager, scope, target.definitionId(), target.releaseId(), mode, 1, 20);
            assertThat(preview.canAbandon()).isTrue();
            assertThat(preview.canRetire()).isFalse();
            var foreign = new AgentSkillCommands.ReleaseAction(scope, target.definitionId(),
                    target.releaseId(), target.versionNo(), "not my app", "foreign-discard");
            assertThatThrownBy(() -> skills.abandon(other, foreign)).extracting("errorCode")
                    .isEqualTo("AGENT_SKILL_DEFINITION_NOT_FOUND");
            var stale = new AgentSkillCommands.ReleaseAction(scope, target.definitionId(), target.releaseId(),
                    target.versionNo() + 1, "stale", "discard");
            assertThatThrownBy(() -> skills.abandon(manager, stale)).extracting("errorCode")
                    .isEqualTo("AGENT_SKILL_RELEASE_VERSION_CONFLICT");
            for (var permission : List.of("agent:skill:read", "agent:skill:manage")) {
                var denied = manager(TENANT_ONE_ID, app, ACTOR_ID, Set.of(permission));
                assertThatThrownBy(() -> skills.abandon(denied, command)).extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
                assertThatThrownBy(() -> impacts.preview(denied, scope, target.definitionId(), target.releaseId(), mode, 1, 20))
                        .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            }
            var result = skills.abandon(manager, command);
            assertThat(result.status()).isEqualTo("ABANDONED");
            assertThat(skills.abandon(manager, command)).isEqualTo(result);
            assertThat(skills.operation(manager, scope, "discard")).isEqualTo(result);
            assertThatThrownBy(() -> skills.abandon(manager, stale)).extracting("errorCode")
                    .isEqualTo("AGENT_SKILL_OPERATION_KEY_CONFLICT");
            var reader = manager(TENANT_ONE_ID, app, ACTOR_ID, Set.of("agent:skill:read"));
            assertThatThrownBy(() -> skills.operation(reader, scope, "discard"))
                    .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            assertThatThrownBy(() -> jdbcTemplate.update("""
                    update agent_skill_release set status='STAGED', version_no=version_no+1
                     where app_id=? and tenant_id=? and id=?
                    """, app, TENANT_ONE_ID, target.releaseId())).hasMessageContaining("lifecycle cannot be rewritten");
            assertThat(impacts.preview(manager, scope, target.definitionId(), target.releaseId(), mode, 1, 20)
                    .canAbandon()).isFalse();
            assertThatThrownBy(() -> publish(tenantContext(TENANT_ONE_ID, app), scope, target))
                    .extracting("errorCode").isEqualTo("AGENT_SKILL_RELEASE_NOT_STAGED");
            assertThat(jdbcTemplate.queryForMap("""
                    select r.status,r.content_hash,r.published_by_id,r.retired_by_id,a.actor_id,a.reason
                      from agent_skill_release r join agent_skill_lifecycle_action a on a.app_id=r.app_id
                       and a.tenant_id=r.tenant_id and a.release_id=r.id and a.action_type='ABANDON'
                     where r.app_id=? and r.tenant_id=? and r.id=? and r.updated_at=a.occurred_at
                    """, app, TENANT_ONE_ID, target.releaseId()))
                    .containsEntry("status", "ABANDONED").containsEntry("content_hash", target.contentHash())
                    .containsEntry("published_by_id", null).containsEntry("retired_by_id", null)
                    .containsEntry("actor_id", ACTOR_ID).containsEntry("reason", "superseded");
        }
    }

    @Test
    void aStagedDependencyInsertedAfterPreviewAlsoBlocksAbandonment() {
        var owner = tenantContext(TENANT_ONE_ID);
        var target = createStagedTenantSkill(TENANT_ONE_ID, "base-staged");
        var consumer = createStagedTenantSkill(TENANT_ONE_ID, "consumer-staged");
        var scope = MetadataScope.TENANT;
        var mode = AgentSkillImpactService.Mode.ABANDON;
        assertThat(impacts.preview(owner, scope, target.definitionId(), target.releaseId(), mode, 1, 20).canAbandon()).isTrue();
        jdbcTemplate.update("""
                insert into agent_skill_release_skill(id,app_id,tenant_id,skill_release_id,dependency_release_id,
                    dependency_skill_code,dependency_release_no,sort_no,created_at,updated_at)
                values(990910,?,?,?,?,'base-staged',?,0,now(),now())
                """, APP_ID, TENANT_ONE_ID, consumer.releaseId(), target.releaseId(), target.releaseNo());
        var blocked = impacts.preview(owner, scope, target.definitionId(), target.releaseId(), mode, 1, 20);
        assertThat(blocked.canAbandon()).isFalse();
        assertThat(blocked.blockingTotal()).isOne();
        assertThat(blocked.references().getFirst().blocking()).isTrue();
        var command = new AgentSkillCommands.ReleaseAction(scope, target.definitionId(), target.releaseId(),
                target.versionNo(), "unused", "blocked-discard");
        assertThatThrownBy(() -> skills.abandon(owner, command))
                .extracting("errorCode").isEqualTo("AGENT_SKILL_RELEASE_IN_USE");
        assertThatThrownBy(() -> skills.operation(owner, scope, "blocked-discard"))
                .extracting("errorCode").isEqualTo("AGENT_SKILL_OPERATION_NOT_FOUND");
    }

    @Test
    void securityRetirementCapturesTheWholeImpactAndScopesReplayToAppTenantActorAndCurrentPrivileges() {
        var grants = Set.of("agent:skill:read", "agent:skill:security-retire");
        for (long app : List.of(APP_ID, OTHER_APP_ID)) {
            var manager = tenantContext(TENANT_ONE_ID, app);
            var security = manager(TENANT_ONE_ID, app, ACTOR_ID, grants);
            var root = skills.create(manager, new AgentSkillCommands.CreateDefinition(
                    MetadataScope.TENANT, "restricted", "Restricted", null));
            var target = publish(manager, MetadataScope.TENANT, skills.createRelease(manager, nativeReleaseCommand(
                    MetadataScope.TENANT, root.summary().definitionId(), "Private body", Set.of(), Set.of(), "restrict-1")));
            var consumer = skills.create(manager, new AgentSkillCommands.CreateDefinition(
                    MetadataScope.TENANT, "downstream", "Downstream", null));
            var dependent = publish(manager, MetadataScope.TENANT, skills.createRelease(manager, nativeReleaseCommand(
                    MetadataScope.TENANT, consumer.summary().definitionId(), "Private consumer body",
                    Set.of(new AgentSkillRef("restricted", 1)), Set.of(), "dependent-1")));
            var command = new AgentSkillCommands.ReleaseAction(MetadataScope.TENANT, target.definitionId(),
                    target.releaseId(), target.versionNo(), "  security incident  ", "incident-1");

            assertThatThrownBy(() -> skills.securityRetire(manager, command))
                    .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            assertThatThrownBy(() -> skills.retire(security, command))
                    .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            assertThatThrownBy(() -> skills.retire(manager, command))
                    .extracting("errorCode").isEqualTo("AGENT_SKILL_RELEASE_IN_USE");
            var result = skills.securityRetire(security, command);
            assertThat(result.status()).isEqualTo("RETIRED");
            assertThat(result.versionNo()).isEqualTo(target.versionNo() + 1);
            assertThat(skills.securityRetire(security, command)).isEqualTo(result);
            assertThat(skills.operation(security, MetadataScope.TENANT, command.idempotencyKey())).isEqualTo(result);
            var withoutRead = manager(TENANT_ONE_ID, app, ACTOR_ID, Set.of("agent:skill:security-retire"));
            for (var denied : List.of(manager, withoutRead)) {
                assertThatThrownBy(() -> skills.operation(denied, MetadataScope.TENANT, command.idempotencyKey()))
                        .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
                assertThatThrownBy(() -> skills.securityRetire(denied, command))
                        .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            }
            assertThatThrownBy(() -> skills.retire(manager, command))
                    .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            for (var stranger : List.of(manager(TENANT_TWO_ID, app, ACTOR_ID, grants),
                    manager(TENANT_ONE_ID, app, ACTOR_ID + 1, grants))) {
                assertThatThrownBy(() -> skills.operation(stranger, MetadataScope.TENANT, command.idempotencyKey()))
                        .extracting("errorCode").isEqualTo("AGENT_SKILL_OPERATION_NOT_FOUND");
            }
            assertThatThrownBy(() -> skills.securityRetire(security, new AgentSkillCommands.ReleaseAction(
                    MetadataScope.TENANT, target.definitionId(), target.releaseId(), target.versionNo(), "changed", "incident-1")))
                    .extracting("errorCode").isEqualTo("AGENT_SKILL_OPERATION_KEY_CONFLICT");
            assertThatThrownBy(() -> skills.securityRetire(security, new AgentSkillCommands.ReleaseAction(
                    MetadataScope.TENANT, target.definitionId(), target.releaseId(), target.versionNo(), "stale", "incident-2")))
                    .extracting("errorCode").isEqualTo("AGENT_SKILL_RELEASE_VERSION_CONFLICT");
            var fact = jdbcTemplate.queryForMap("""
                    select actor_type, actor_id, tenant_id, operation_tenant_id, app_id, action_type, reason,
                           impact_snapshot::text as evidence, impact_snapshot ->> 'blocked' as blocked
                      from agent_skill_lifecycle_action where id = ?
                    """, result.operationId());
            assertThat(fact).containsEntry("actor_type", "SYS_USER").containsEntry("actor_id", ACTOR_ID)
                    .containsEntry("tenant_id", TENANT_ONE_ID).containsEntry("operation_tenant_id", TENANT_ONE_ID)
                    .containsEntry("app_id", app).containsEntry("action_type", "SECURITY_RETIRE")
                    .containsEntry("reason", "security incident").containsEntry("blocked", "true");
            assertThat(fact.get("evidence").toString()).contains("downstream", dependent.releaseId().toString())
                    .doesNotContain("Private body", "Private consumer body");
            assertThat(jdbcTemplate.queryForObject("""
                    select count(*) from agent_metadata_publication_selection where app_id = ? and tenant_id = ?
                    and parent_id = ? and selected_version_id is null
                    """, Integer.class, app, TENANT_ONE_ID, target.definitionId())).isOne();
            assertThat(jdbcTemplate.queryForObject("select status from agent_skill_release where app_id=? and id=?",
                    String.class, app, dependent.releaseId())).isEqualTo("ACTIVE");
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "update agent_skill_lifecycle_action set reason='overwrite' where id=?", result.operationId()))
                    .hasMessageContaining("immutable");
        }
        assertThat(jdbcTemplate.queryForObject("select count(*) from agent_skill_lifecycle_action", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void emptyDeleteRetainsItsIdentityAndNeverRemovesARecreatedOrAnotherAppsDirectory() {
        for (long app : List.of(APP_ID, OTHER_APP_ID)) {
            var admin = platformContext(app);
            var empty = new AgentSkillCommands.CreateDefinition(MetadataScope.APP, "empty", "Empty", null);
            var root = skills.create(admin, empty).summary();
            assertThatThrownBy(() -> skills.deleteEmpty(admin, new AgentSkillCommands.DeleteEmpty(
                    MetadataScope.APP, root.definitionId(), 1L, "stale", "key")))
                    .extracting("errorCode").isEqualTo("AGENT_SKILL_DEFINITION_VERSION_CONFLICT");
            var command = new AgentSkillCommands.DeleteEmpty(MetadataScope.APP, root.definitionId(),
                    root.versionNo(), "unused", "key");
            var result = skills.deleteEmpty(admin, command);
            assertThat(result.status()).isEqualTo("DELETED");
            assertThat(result.releaseId()).isNull();
            assertThat(skills.operation(admin, MetadataScope.APP, "key")).isEqualTo(result);
            assertThatThrownBy(() -> skills.get(admin, root.definitionId()))
                    .extracting("errorCode").isEqualTo("AGENT_SKILL_DEFINITION_NOT_FOUND");
            var replacement = skills.create(admin, empty).summary();
            assertThat(replacement.definitionId()).isNotEqualTo(root.definitionId());
            assertThat(skills.deleteEmpty(admin, command)).isEqualTo(result);
            assertThat(skills.get(admin, replacement.definitionId()).summary()).isEqualTo(replacement);
            assertThatThrownBy(() -> skills.deleteEmpty(admin, new AgentSkillCommands.DeleteEmpty(
                    MetadataScope.APP, replacement.definitionId(), replacement.versionNo(), "unused", "key")))
                    .extracting("errorCode").isEqualTo("AGENT_SKILL_OPERATION_KEY_CONFLICT");
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "delete from agent_skill_lifecycle_action where id=?", result.operationId()))
                    .hasMessageContaining("immutable");
        }
    }

    @Test
    void concurrentRetriesWithTheSameOperationKeyReturnTheOriginalEmptyDeletionReceipt() {
        var admin = platformContext();
        var empty = skills.create(admin, new AgentSkillCommands.CreateDefinition(
                MetadataScope.APP, "delete-retry", "Delete retry", null)).summary();
        var request = new AgentSkillCommands.DeleteEmpty(MetadataScope.APP, empty.definitionId(),
                empty.versionNo(), "No longer needed", "delete-retry");
        var first = java.util.concurrent.CompletableFuture.supplyAsync(() -> skills.deleteEmpty(admin, request));
        var retry = skills.deleteEmpty(admin, request);
        assertThat(first.join()).isEqualTo(retry);
        assertThat(skills.operation(admin, MetadataScope.APP, "delete-retry")).isEqualTo(retry);
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from agent_skill_lifecycle_action where app_id=? and definition_id=?
                """, Integer.class, APP_ID, empty.definitionId())).isOne();
    }

    @Test
    void publishingLocksIndirectSkillVersionsUntilTheNewConsumerIsVisibleToSecurityRetirement() {
        var admin = platformContext();
        var leaf = createPublishedSharedSkill("race-leaf");
        var mid = skills.create(admin, new AgentSkillCommands.CreateDefinition(
                MetadataScope.APP, "race-mid", "Intermediate", null)).summary();
        publish(admin, MetadataScope.APP, skills.createRelease(admin, nativeReleaseCommand(
                MetadataScope.APP, mid.definitionId(), "Intermediate", Set.of(new AgentSkillRef("race-leaf", 1)),
                Set.of(), "race-mid")));
        var root = skills.create(admin, new AgentSkillCommands.CreateDefinition(
                MetadataScope.APP, "race-root", "Root", null)).summary();
        var staged = skills.createRelease(admin, nativeReleaseCommand(MetadataScope.APP, root.definitionId(),
                "Root", Set.of(new AgentSkillRef("race-mid", 1)), Set.of(), "race-root"));
        var request = new AgentSkillCommands.ReleaseAction(MetadataScope.APP, leaf.definitionId(), leaf.releaseId(),
                leaf.versionNo(), "Revoke leaf", "revoke-race");
        var tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            publish(admin, MetadataScope.APP, staged);
            var contender = java.util.concurrent.CompletableFuture.runAsync(() -> tx.executeWithoutResult(other -> {
                jdbcTemplate.execute("set local lock_timeout = '250ms'");
                skills.securityRetire(admin, request);
            }));
            assertThatThrownBy(contender::join).rootCause().isInstanceOf(java.sql.SQLException.class)
                    .extracting(error -> ((java.sql.SQLException) error).getSQLState()).isEqualTo("55P03");
        });
        var result = skills.securityRetire(admin, request);
        assertThat(jdbcTemplate.queryForObject("""
                select impact_snapshot::text from agent_skill_lifecycle_action where app_id=? and id=?
                """, String.class, APP_ID, result.operationId())).contains("race-root", "race-mid");
    }

    @Test
    void deletingAnEmptyDirectorySerializesWithStagingAndRechecksHistoryOnRetry() {
        var admin = platformContext();
        var root = skills.create(admin, new AgentSkillCommands.CreateDefinition(
                MetadataScope.APP, "stage-race", "Race", null)).summary();
        var request = new AgentSkillCommands.DeleteEmpty(MetadataScope.APP, root.definitionId(), 0L, "remove", "remove-race");
        var tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            skills.createRelease(admin, nativeReleaseCommand(MetadataScope.APP, root.definitionId(),
                    "First version", Set.of(), Set.of(), "race-version"));
            var contender = java.util.concurrent.CompletableFuture.runAsync(() -> tx.executeWithoutResult(other -> {
                jdbcTemplate.execute("set local lock_timeout = '250ms'");
                skills.deleteEmpty(admin, request);
            }));
            assertThatThrownBy(contender::join).rootCause().isInstanceOf(java.sql.SQLException.class)
                    .extracting(error -> ((java.sql.SQLException) error).getSQLState()).isEqualTo("55P03");
        });
        assertThatThrownBy(() -> skills.deleteEmpty(admin, request))
                .extracting("errorCode").isEqualTo("AGENT_SKILL_DEFINITION_VERSION_CONFLICT");
        var refreshed = skills.get(admin, root.definitionId()).summary();
        assertThatThrownBy(() -> skills.deleteEmpty(admin, new AgentSkillCommands.DeleteEmpty(
                MetadataScope.APP, root.definitionId(), refreshed.versionNo(), "remove", "remove-race")))
                .extracting("errorCode").isEqualTo("AGENT_SKILL_DEFINITION_NOT_EMPTY");
        assertThat(jdbcTemplate.queryForObject("select count(*) from agent_skill_lifecycle_action", Integer.class)).isZero();
    }

    @Test
    void emptyDeleteRejectsAnyHistoryAndRollsBackIfItsFactCannotBeRecorded() {
        var admin = platformContext();
        var frozen = createPublishedSharedSkill("frozen");
        retire(admin, MetadataScope.APP, frozen);
        var version = skills.get(admin, frozen.definitionId()).summary().versionNo();
        assertThatThrownBy(() -> skills.deleteEmpty(admin, new AgentSkillCommands.DeleteEmpty(
                MetadataScope.APP, frozen.definitionId(), version, "remove", "frozen-key")))
                .extracting("errorCode").isEqualTo("AGENT_SKILL_DEFINITION_NOT_EMPTY");
        var selected = skills.create(admin, new AgentSkillCommands.CreateDefinition(
                MetadataScope.APP, "selection-only", "Selected", null)).summary();
        jdbcTemplate.update("""
                insert into agent_metadata_publication_selection(resource_type, app_id, tenant_id, resource_code,
                    parent_id, selected_version_id, author_absent, revision, selected_by, selected_at)
                values ('AGENT_SKILL_RELEASE', ?, null, 'selection-only', ?, null, false, 1, ?, now())
                """, APP_ID, selected.definitionId(), ACTOR_ID);
        assertThatThrownBy(() -> skills.deleteEmpty(admin, new AgentSkillCommands.DeleteEmpty(
                MetadataScope.APP, selected.definitionId(), 0L, "remove", "selection-key")))
                .extracting("errorCode").isEqualTo("AGENT_SKILL_DEFINITION_NOT_EMPTY");

        var installed = skills.create(admin, new AgentSkillCommands.CreateDefinition(
                MetadataScope.APP, "prepared-only", "Prepared", null)).summary();
        jdbcTemplate.update("""
                insert into metadata_native_installation_action(id, resource_type, owner_scope, owner_app_id,
                    resource_code, installation_id, plan_revision, material_digest, native_version_id, action,
                    before_projection, after_projection, after_state_digest, actor_type, actor_id, entry_app_id,
                    operation_tenant_id, occurred_at)
                values (993001, 'AGENT_SKILL_RELEASE', 'APP', ?, 'prepared-only', 993002, 1, ?, 993003, 'PREPARE',
                    '{}', '{}', ?, 'SYS_USER', ?, ?, 1, now())
                """, APP_ID, HEX, HEX, ACTOR_ID, APP_ID);
        assertThatThrownBy(() -> skills.deleteEmpty(admin, new AgentSkillCommands.DeleteEmpty(
                MetadataScope.APP, installed.definitionId(), 0L, "remove", "installation-key")))
                .extracting("errorCode").isEqualTo("AGENT_SKILL_DEFINITION_NOT_EMPTY");

        var empty = skills.create(admin, new AgentSkillCommands.CreateDefinition(
                MetadataScope.APP, "rollback", "Rollback", null)).summary();
        var command = new AgentSkillCommands.DeleteEmpty(MetadataScope.APP, empty.definitionId(), 0L, "remove", "rollback-key");
        jdbcTemplate.execute("alter table agent_skill_lifecycle_action add constraint reject_delete_test "
                + "check (action_type <> 'DELETE_EMPTY')");
        try {
            assertThatThrownBy(() -> skills.deleteEmpty(admin, command))
                    .hasMessageContaining("reject_delete_test");
            assertThat(skills.get(admin, empty.definitionId()).summary()).isEqualTo(empty);
            assertThatThrownBy(() -> skills.operation(admin, MetadataScope.APP, "rollback-key"))
                    .extracting("errorCode").isEqualTo("AGENT_SKILL_OPERATION_NOT_FOUND");
        } finally {
            jdbcTemplate.execute("alter table agent_skill_lifecycle_action drop constraint reject_delete_test");
        }
    }

    @Test
    void uncommittedPublicationAndRetirementExcludeOneAnotherOnTheExactVersion() {
        var target = createPublishedSharedSkill("shared-lock");
        var platform = platformContext();
        var root = skills.create(platform, new AgentSkillCommands.CreateDefinition(
                MetadataScope.APP, "consumer-lock", "Consumer", null));
        var staged = skills.createRelease(platform, nativeReleaseCommand(MetadataScope.APP,
                root.summary().definitionId(), "Consumer", Set.of(new AgentSkillRef("shared-lock", 1)), Set.of(), "consumer"));
        var tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            publish(platform, MetadataScope.APP, staged);
            // Another transaction cannot pass the retirement guard while this activation
            // is still invisible. Use an explicit PostgreSQL timeout instead of a sleep.
            var contender = java.util.concurrent.CompletableFuture.runAsync(() -> tx.executeWithoutResult(other -> {
                jdbcTemplate.execute("set local lock_timeout = '250ms'");
                retire(platform, MetadataScope.APP, target);
            }));
            assertThatThrownBy(contender::join).rootCause().isInstanceOf(java.sql.SQLException.class)
                    .extracting(error -> ((java.sql.SQLException) error).getSQLState()).isEqualTo("55P03");
        });
        var impact = preview(platform, MetadataScope.APP, target.definitionId(), target.releaseId());
        assertThat(impact.references()).singleElement().satisfies(reference -> {
            assertThat(reference.resourceCode()).isEqualTo("consumer-lock");
            assertThat(reference.versionId()).isEqualTo(staged.releaseId());
            assertThat(reference.blocking()).isTrue();
        });
        assertThat(impact.hasOtherBlockers()).isFalse();
        assertThatThrownBy(() -> retire(platform, MetadataScope.APP, target))
                .extracting("errorCode").isEqualTo("AGENT_SKILL_RELEASE_IN_USE");
    }

    @Test
    void staleStagedConsumerCannotActivateAfterItsExactDependencyRetires() {
        var target = createPublishedSharedSkill("base-guide");
        var platform = platformContext();
        var root = skills.create(platform, new AgentSkillCommands.CreateDefinition(
                MetadataScope.APP, "consumer", "Consumer", null));
        var staged = skills.createRelease(platform, nativeReleaseCommand(MetadataScope.APP,
                root.summary().definitionId(), "Use base", Set.of(new AgentSkillRef("base-guide", 1)), Set.of(), "consumer-v1"));
        retire(platform, MetadataScope.APP, target);
        assertThatThrownBy(() -> publish(platform, MetadataScope.APP, staged))
                .extracting("errorCode").isEqualTo("AGENT_SKILL_NOT_ACTIVE");
        assertThat(skills.get(platform, staged.definitionId()).releases().getFirst().status())
                .isEqualTo(AgentSkillReleaseStatus.STAGED);
    }

    private AgentSkillViews.ReleaseDetail publish(SecurityContext context, MetadataScope scope,
            AgentSkillViews.ReleaseDetail staged) {
        return skills.publish(context, new AgentSkillCommands.PublishRelease(
                scope, staged.definitionId(), staged.releaseId(), staged.versionNo()));
    }

    private AgentSkillImpactService.Preview preview(SecurityContext context, MetadataScope scope, Long parent, Long id) {
        return impacts.preview(context, scope, parent, id, AgentSkillImpactService.Mode.ORDINARY, 1, 20);
    }

    private void retire(SecurityContext context, MetadataScope scope, AgentSkillViews.ReleaseDetail active) {
        skills.retire(context, new AgentSkillCommands.ReleaseAction(
                scope, active.definitionId(), active.releaseId(), active.versionNo(), "End of use", "retire-" + active.releaseId()));
    }

    @Test
    void servicePersistsTenantReleaseWithFrozenSharedDependenciesAndLifecycleActors() {
        MetadataOwner appScope = MetadataOwner.app(APP_ID);
        capabilities.insert(capability(910001L, appScope, "sandbox.exec"));
        capabilities.insertVersion(capabilityVersion(910002L, appScope, 910001L, "sandbox.exec", 1));

        AgentSkillViews.DefinitionDetail sharedDefinition = skills.create(
                platformContext(),
                new AgentSkillCommands.CreateDefinition(
                        io.saasforge.metadata.MetadataScope.APP,
                        "document-basics",
                        "Workflow Basics",
                        "Shared HK document-support basics"
                )
        );
        AgentSkillViews.ReleaseDetail sharedRelease = skills.createRelease(
                platformContext(),
                releaseCommand(
                        io.saasforge.metadata.MetadataScope.APP,
                        sharedDefinition.summary().definitionId(),
                        "Shared document-support operating guidance.",
                        Set.of(),
                        Set.of(),
                        "shared-release-1"
                )
        );
        sharedRelease = skills.publish(
                platformContext(),
                new AgentSkillCommands.PublishRelease(
                        io.saasforge.metadata.MetadataScope.APP,
                        sharedDefinition.summary().definitionId(),
                        sharedRelease.releaseId(),
                        sharedRelease.versionNo()
                )
        );

        AgentSkillViews.DefinitionDetail tenantDefinition = skills.create(
                tenantContext(TENANT_ONE_ID),
                new AgentSkillCommands.CreateDefinition(
                        io.saasforge.metadata.MetadataScope.TENANT,
                        "tenant-style-guide",
                        "Tenant Style Guide",
                        "Tenant-specific tone and evidence guidance"
                )
        );
        AgentSkillCommands.CreateRelease tenantReleaseCommand = releaseCommand(
                io.saasforge.metadata.MetadataScope.TENANT,
                tenantDefinition.summary().definitionId(),
                "Use tenant tone and call sandbox only through declared capability dependencies.",
                Set.of(new AgentSkillRef("document-basics", sharedRelease.releaseNo())),
                Set.of(new AgentCapabilityRef("sandbox.exec", 1)),
                "tenant-release-1"
        );

        AgentSkillViews.ReleaseDetail tenantRelease = skills.createRelease(
                tenantContext(TENANT_ONE_ID),
                tenantReleaseCommand
        );
        AgentSkillViews.ReleaseDetail replay = skills.createRelease(
                tenantContext(TENANT_ONE_ID),
                tenantReleaseCommand
        );

        assertThat(replay.releaseId()).isEqualTo(tenantRelease.releaseId());
        assertThat(tenantRelease.status()).isEqualTo(AgentSkillReleaseStatus.STAGED);
        assertThat(tenantRelease.releaseNo()).isEqualTo(1);
        assertThat(tenantRelease.skillDependencies()).singleElement()
                .extracting(AgentSkillViews.SkillDependencyView::skillReleaseId)
                .isEqualTo(sharedRelease.releaseId());
        assertThat(tenantRelease.capabilityDependencies()).singleElement()
                .extracting(AgentSkillViews.CapabilityDependencyView::capabilityVersionId)
                .isEqualTo(910002L);

        Map<String, Object> releaseRow = jdbcTemplate.queryForMap(
                """
                select app_id, tenant_id, created_by_type, created_by_id, status
                from agent_skill_release
                where id = ?
                """,
                tenantRelease.releaseId()
        );
        assertThat(releaseRow)
                .containsEntry("app_id", APP_ID)
                .containsEntry("tenant_id", TENANT_ONE_ID)
                .containsEntry("created_by_type", "SYS_USER")
                .containsEntry("created_by_id", ACTOR_ID)
                .containsEntry("status", "STAGED");

        Map<String, Object> skillDependencyRow = jdbcTemplate.queryForMap(
                """
                select tenant_id, dependency_release_id, dependency_skill_code, dependency_release_no
                from agent_skill_release_skill
                where skill_release_id = ?
                """,
                tenantRelease.releaseId()
        );
        assertThat(skillDependencyRow)
                .containsEntry("tenant_id", TENANT_ONE_ID)
                .containsEntry("dependency_release_id", sharedRelease.releaseId())
                .containsEntry("dependency_skill_code", "document-basics")
                .containsEntry("dependency_release_no", sharedRelease.releaseNo());

        Map<String, Object> capabilityDependencyRow = jdbcTemplate.queryForMap(
                """
                select tenant_id, capability_version_id, capability_code, capability_version
                from agent_skill_release_capability
                where skill_release_id = ?
                """,
                tenantRelease.releaseId()
        );
        assertThat(capabilityDependencyRow)
                .containsEntry("tenant_id", TENANT_ONE_ID)
                .containsEntry("capability_version_id", 910002L)
                .containsEntry("capability_code", "sandbox.exec")
                .containsEntry("capability_version", 1);

        AgentSkillViews.ReleaseDetail active = skills.publish(
                tenantContext(TENANT_ONE_ID),
                new AgentSkillCommands.PublishRelease(
                        io.saasforge.metadata.MetadataScope.TENANT,
                        tenantDefinition.summary().definitionId(),
                        tenantRelease.releaseId(),
                        tenantRelease.versionNo()
                )
        );
        var retired = skills.retire(
                tenantContext(TENANT_ONE_ID),
                new AgentSkillCommands.ReleaseAction(
                        io.saasforge.metadata.MetadataScope.TENANT,
                        tenantDefinition.summary().definitionId(),
                        tenantRelease.releaseId(),
                        active.versionNo(), "End of use", "retire-tenant"
                )
        );

        assertThat(active.status()).isEqualTo(AgentSkillReleaseStatus.ACTIVE);
        assertThat(retired.status()).isEqualTo("RETIRED");
        assertThat(jdbcTemplate.queryForMap(
                """
                select published_by_type, published_by_id, retired_by_type, retired_by_id, version_no
                from agent_skill_release
                where id = ?
                """,
                tenantRelease.releaseId()
        ))
                .containsEntry("published_by_type", "SYS_USER")
                .containsEntry("published_by_id", ACTOR_ID)
                .containsEntry("retired_by_type", "SYS_USER")
                .containsEntry("retired_by_id", ACTOR_ID)
                .containsEntry("version_no", 2L);
    }

    @Test
    void databaseRejectsCrossTenantOrDenormalizedSkillDependencyBindings() {
        AgentSkillViews.ReleaseDetail shared = createPublishedSharedSkill("shared-guide");
        AgentSkillViews.ReleaseDetail tenantOne = createStagedTenantSkill(TENANT_ONE_ID, "tenant-one-guide");
        AgentSkillViews.ReleaseDetail tenantTwo = createStagedTenantSkill(TENANT_TWO_ID, "tenant-two-guide");

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                insert into agent_skill_release_skill (
                    id, app_id, tenant_id, skill_release_id, dependency_release_id,
                    dependency_skill_code, dependency_release_no, sort_no, created_at, updated_at
                ) values (?, ?, ?, ?, ?, ?, ?, ?, now(), now())
                """,
                990801L,
                APP_ID,
                TENANT_ONE_ID,
                tenantOne.releaseId(),
                tenantTwo.releaseId(),
                "tenant-two-guide",
                tenantTwo.releaseNo(),
                0
        ))
                .hasMessageContaining("agent skill metadata scope mismatch");

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                insert into agent_skill_release_skill (
                    id, app_id, tenant_id, skill_release_id, dependency_release_id,
                    dependency_skill_code, dependency_release_no, sort_no, created_at, updated_at
                ) values (?, ?, ?, ?, ?, ?, ?, ?, now(), now())
                """,
                990802L,
                APP_ID,
                TENANT_ONE_ID,
                tenantOne.releaseId(),
                shared.releaseId(),
                "wrong-guide",
                shared.releaseNo(),
                1
        ))
                .hasMessageContaining("agent skill metadata scope mismatch");
    }

    @Test
    void databaseRejectsCrossTenantOrDenormalizedCapabilityDependencyBindings() {
        AgentSkillViews.ReleaseDetail tenantOne = createStagedTenantSkill(TENANT_ONE_ID, "tenant-tool-guide");
        capabilities.insert(capability(
                920001L,
                MetadataOwner.tenant(APP_ID, TENANT_TWO_ID),
                "tenant-two.tool"
        ));
        capabilities.insertVersion(capabilityVersion(
                920002L,
                MetadataOwner.tenant(APP_ID, TENANT_TWO_ID),
                920001L,
                "tenant-two.tool",
                1
        ));
        capabilities.insert(capability(920003L, MetadataOwner.app(APP_ID), "shared.tool"));
        capabilities.insertVersion(capabilityVersion(
                920004L,
                MetadataOwner.app(APP_ID),
                920003L,
                "shared.tool",
                1
        ));

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                insert into agent_skill_release_capability (
                    id, app_id, tenant_id, skill_release_id, capability_version_id,
                    capability_code, capability_version, sort_no, created_at, updated_at
                ) values (?, ?, ?, ?, ?, ?, ?, ?, now(), now())
                """,
                990901L,
                APP_ID,
                TENANT_ONE_ID,
                tenantOne.releaseId(),
                920002L,
                "tenant-two.tool",
                1,
                0
        ))
                .hasMessageContaining("agent skill metadata scope mismatch");

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                insert into agent_skill_release_capability (
                    id, app_id, tenant_id, skill_release_id, capability_version_id,
                    capability_code, capability_version, sort_no, created_at, updated_at
                ) values (?, ?, ?, ?, ?, ?, ?, ?, now(), now())
                """,
                990902L,
                APP_ID,
                TENANT_ONE_ID,
                tenantOne.releaseId(),
                920004L,
                "wrong.tool",
                1,
                1
        ))
                .hasMessageContaining("agent skill metadata scope mismatch");
    }

    private AgentSkillViews.ReleaseDetail createPublishedSharedSkill(String code) {
        AgentSkillViews.DefinitionDetail definition = skills.create(
                platformContext(),
                new AgentSkillCommands.CreateDefinition(
                        io.saasforge.metadata.MetadataScope.APP,
                        code,
                        "Skill " + code,
                        null
                )
        );
        AgentSkillViews.ReleaseDetail release = skills.createRelease(
                platformContext(),
                releaseCommand(
                        io.saasforge.metadata.MetadataScope.APP,
                        definition.summary().definitionId(),
                        "Shared skill " + code,
                        Set.of(),
                        Set.of(),
                        code + "-release-1"
                )
        );
        return skills.publish(
                platformContext(),
                new AgentSkillCommands.PublishRelease(
                        io.saasforge.metadata.MetadataScope.APP,
                        definition.summary().definitionId(),
                        release.releaseId(),
                        release.versionNo()
                )
        );
    }

    private AgentSkillViews.ReleaseDetail createStagedTenantSkill(Long tenantId, String code) {
        AgentSkillViews.DefinitionDetail definition = skills.create(
                tenantContext(tenantId),
                new AgentSkillCommands.CreateDefinition(
                        io.saasforge.metadata.MetadataScope.TENANT,
                        code,
                        "Skill " + code,
                        null
                )
        );
        return skills.createRelease(
                tenantContext(tenantId),
                releaseCommand(
                        io.saasforge.metadata.MetadataScope.TENANT,
                        definition.summary().definitionId(),
                        "Tenant skill " + code,
                        Set.of(),
                        Set.of(),
                        code + "-release-1"
                )
        );
    }

    private static AgentSkillCommands.CreateRelease releaseCommand(
            io.saasforge.metadata.MetadataScope scope,
            Long definitionId,
            String body,
            Set<AgentSkillRef> skillRefs,
            Set<AgentCapabilityRef> capabilityRefs,
            String idempotencyKey
    ) {
        return new AgentSkillCommands.CreateRelease(
                scope,
                definitionId,
                body,
                array(object().put("type", "MCP_RESOURCE").put("connectionCode", "documents")
                        .put("uri", "doc://agent/skill/" + idempotencyKey)),
                object(),
                skillRefs,
                capabilityRefs,
                idempotencyKey
        );
    }

    private static AgentCapability capability(Long id, MetadataOwner scope, String code) {
        return new AgentCapability(
                id,
                scope,
                code,
                "Capability " + code,
                AgentCapabilityKind.TOOL,
                AgentCapabilityStatus.ACTIVE,
                ACTOR_ID,
                NOW,
                null,
                NOW,
                0L
        );
    }

    private static AgentCapabilityVersion capabilityVersion(
            Long id,
            MetadataOwner scope,
            Long capabilityId,
            String capabilityCode,
            int capabilityVersion
    ) {
        return new AgentCapabilityVersion(
                id,
                scope,
                capabilityId,
                new AgentCapabilityRef(capabilityCode, capabilityVersion),
                AgentCapabilityKind.TOOL,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE,
                object().put("type", "object"),
                object().put("type", "object"),
                AgentDataClassification.INTERNAL,
                Set.of("agent:test"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("admin-web"),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                AgentCapabilityIdempotencyMode.IDEMPOTENT,
                object().put("maxAttempts", 1),
                object().put("unit", "TOOL_CALL"),
                Duration.ofSeconds(5).toMillis(),
                4_096L,
                4_096L,
                null,
                HEX,
                ACTOR_ID,
                NOW,
                null,
                null,
                NOW,
                NOW,
                0L
        );
    }

    private void seedApp(Long id, String code, String name) {
        jdbcTemplate.update("""
                insert into sys_app (
                    id, app_code, app_name, app_type, status, config_payload,
                    created_at, updated_at, version_no
                ) values (
                    ?, ?, ?, 'BUSINESS', 'ACTIVE', '{}'::jsonb,
                    now(), now(), 0
                ) on conflict (id) do nothing
                """, id, code, name);
    }

    private void seedTenant(Long id, String code, String name) {
        jdbcTemplate.update("""
                insert into sys_tenant (
                    id, tenant_code, tenant_name, tenant_type, status, isolation_mode,
                    created_at, updated_at
                ) values (
                    ?, ?, ?, 'ORGANIZATION', 'ACTIVE',
                    'SHARED_SCHEMA', now(), now()
                ) on conflict (id) do nothing
                """, id, code, name);
    }

    private static AgentSkillCommands.CreateRelease nativeReleaseCommand(
            io.saasforge.metadata.MetadataScope scope, Long definitionId, String body,
            Set<AgentSkillRef> skillRefs, Set<AgentCapabilityRef> capabilityRefs, String key) {
        return new AgentSkillCommands.CreateRelease(scope, definitionId, body,
                OBJECT_MAPPER.createArrayNode(), object(), skillRefs, capabilityRefs, key);
    }

    private static SecurityContext platformContext() {
        return platformContext(APP_ID);
    }

    private static SecurityContext platformContext(Long appId) {
        return new SecurityContext(
                new TenantContext(1L, "admin", "ADMIN", "Admin", 1L),
                new AppContext(appId, "skill-agent-test", "Skill Agent Test", 1L),
                Set.of(1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, ACTOR_ID, "Agent Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of("agent:skill:manage"),
                List.of(new SecurityDataScope("agent:skill", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-agent-skill-platform",
                AuthenticationMethod.BEARER,
                990401L
        );
    }

    private static SecurityContext tenantContext(Long tenantId) {
        return tenantContext(tenantId, APP_ID);
    }

    private static SecurityContext tenantContext(Long tenantId, Long appId) {
        return manager(tenantId, appId, ACTOR_ID, Set.of("agent:skill:manage", "agent:skill:read", "agent:skill:publish"));
    }

    private static SecurityContext manager(Long tenantId, Long appId, Long actorId, Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "ADMIN", "Tenant " + tenantId, 1L),
                new AppContext(appId, "skill-agent-test", "Skill Agent Test", 1L),
                Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, actorId, "Agent Admin", "INTERNAL"),
                Set.of("AGENT_TESTER"),
                permissions,
                List.of(new SecurityDataScope("agent:skill", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-agent-skill-" + tenantId,
                AuthenticationMethod.BEARER,
                990402L
        );
    }

    private static ObjectNode object() {
        return OBJECT_MAPPER.createObjectNode();
    }

    private static ArrayNode array(ObjectNode first) {
        return OBJECT_MAPPER.createArrayNode().add(first);
    }
}
