package io.saasforge.app.agent;


import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.runtime.AgentMetadataSourceValidator;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityStatus;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.application.directory.AgentDirectoryService;
import io.saasforge.agent.application.directory.AgentLifecycleService;
import io.saasforge.agent.core.directory.AgentLifecycle;
import io.saasforge.agent.core.directory.AgentDirectories.Action;
import io.saasforge.agent.core.directory.AgentDirectories.Command;
import io.saasforge.agent.core.directory.AgentDirectories.Kind;
import io.saasforge.agent.core.directory.AgentDirectories.Target;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentDefinitionStatus;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.agent.core.definition.AgentReleaseNumberAllocation;
import io.saasforge.agent.core.idempotency.AgentIdempotencyConflictException;
import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.skill.AgentSkillDefinitionStatus;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository;
import io.saasforge.agent.port.metadata.AgentLifecycleRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.springframework.dao.DataIntegrityViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class AgentMetadataPersistenceIntegrationTest {

    private static final Long PLATFORM_APP_ID = 1L;
    private static final Long SECONDARY_APP_ID = 990002L;
    private static final Long TENANT_ONE_ID = 990101L;
    private static final Long TENANT_TWO_ID = 990102L;
    private static final Long ACTOR_ID = 9001L;
    private static final Instant NOW = Instant.parse("2026-08-26T08:00:00Z");
    private static final String HEX = "a".repeat(64);
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AgentDefinitionRepository definitions;

    @Autowired
    private AgentReleaseRepository releases;

    @Autowired
    private AgentAliasRepository aliases;

    @Autowired
    private AgentCapabilityRepository capabilities;

    @Autowired
    private AgentPolicyRepository policies;

    @Autowired
    private AgentSkillDefinitionRepository skillDefinitions;

    @Autowired
    private AgentSkillReleaseRepository skillReleases;

    @Autowired
    private io.saasforge.agent.application.skill.AgentSkillService skillService;

    @Autowired
    private AgentDirectoryService directories;

    @Autowired
    private io.saasforge.agent.port.session.AgentSessionLeaseRepository leases;

    @Autowired
    private io.saasforge.agent.adapter.persistence.mybatis.session.AgentSessionSourceMapper sessionSources;

    @Autowired
    private AgentRunRepository runs;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate transactionTemplate;

    @Autowired private io.saasforge.agent.application.definition.AgentDefinitionService definitionService;
    @Autowired private io.saasforge.agent.application.studio.AgentDraftService draftService;
    @Autowired private io.saasforge.agent.application.studio.AgentDefinitionCopyService copyService;
    @Autowired private io.saasforge.agent.port.metadata.AgentDraftRepository draftRepository;

    @ParameterizedTest
    @ValueSource(strings = {"APP", "TENANT"})
    void nativeDefinitionCodeIndexesTranslateTheirConflictAndKeepOtherOwnersIndependent(String scope) {
        MetadataOwner owner = "APP".equals(scope) ? MetadataOwner.app(PLATFORM_APP_ID)
                : MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID);
        definitions.insert(definition(990301L, owner, "native-code-conflict", "First"));
        assertThatThrownBy(() -> definitions.insert(definition(990302L, owner, "native-code-conflict", "Duplicate")))
                .isInstanceOf(io.saasforge.agent.core.definition.AgentDefinitionCodeConflictException.class);
        MetadataOwner otherApp = "APP".equals(scope) ? MetadataOwner.app(SECONDARY_APP_ID)
                : MetadataOwner.tenant(SECONDARY_APP_ID, TENANT_ONE_ID);
        definitions.insert(definition(990303L, otherApp, "native-code-conflict", "Other App"));
        definitions.insert(definition(990304L, MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_TWO_ID),
                "native-code-conflict", "Other tenant"));
        assertThat(jdbcTemplate.queryForObject("select count(*) from agent_definition where agent_code = 'native-code-conflict'", Long.class))
                .isEqualTo(3L);
    }

    @Test
    void nativeCopyRetriesRestoreOnlyTheirOwnExactCommandAcrossAppsAndTenants() {
        for (long app : List.of(PLATFORM_APP_ID, SECONDARY_APP_ID)) {
            for (long tenant : List.of(TENANT_ONE_ID, TENANT_TWO_ID)) {
                var caller = historyCaller(app, tenant, true, "agent:definition:manage", io.saasforge.security.DataScopeType.ALL);
                var source = definitionService.create(caller, new io.saasforge.agent.application.definition.AgentDefinitionCommands.CreateDefinition(
                        io.saasforge.metadata.MetadataScope.TENANT, "native-copy-source", "Source", null));
                Long sourceId = source.definition().definitionId();
                draftService.save(caller, sourceId, new io.saasforge.agent.application.studio.AgentDraftCommands.SaveDraft(
                        0L, "source-draft", io.saasforge.agent.core.definition.AgentDraftContent.empty()));
                var command = new io.saasforge.agent.application.studio.AgentDefinitionCopyService.CopyDefinition(
                        io.saasforge.agent.application.studio.AgentDefinitionCopyService.SourceType.DRAFT, null,
                        "native-copy-result", "Result", null, "same-browser-key");
                var first = copyService.copy(caller, sourceId, command);
                String marker = draftRepository.find(MetadataOwner.tenant(app, tenant), first.definitionId()).orElseThrow().lastMutationId();
                assertThat(copyService.copy(caller, sourceId, command)).isEqualTo(first);
                var otherActor = new io.saasforge.security.SecurityContext(caller.tenantContext(), caller.appContext(), caller.tenantIds(),
                        new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, ACTOR_ID + 1L, "Another author", "INTERNAL"),
                        caller.roleCodes(), caller.permissionCodes(), caller.dataScopes(), caller.primaryOrgId(), caller.orgIds(), caller.positionIds(),
                        caller.traceId(), caller.authMethod(), caller.sessionId(), caller.executionReference());
                assertThatThrownBy(() -> copyService.copy(otherActor, sourceId, command))
                        .isInstanceOf(io.saasforge.agent.core.definition.AgentDefinitionCodeConflictException.class);
                var otherTenant = historyCaller(app, tenant == TENANT_ONE_ID ? TENANT_TWO_ID : TENANT_ONE_ID,
                        true, "agent:definition:manage", io.saasforge.security.DataScopeType.ALL);
                assertThatThrownBy(() -> copyService.copy(otherTenant, sourceId, command)).isInstanceOf(AgentMetadataNotFoundException.class);
                var otherApp = historyCaller(app == PLATFORM_APP_ID ? SECONDARY_APP_ID : PLATFORM_APP_ID, tenant,
                        true, "agent:definition:manage", io.saasforge.security.DataScopeType.ALL);
                assertThatThrownBy(() -> copyService.copy(otherApp, sourceId, command)).isInstanceOf(AgentMetadataNotFoundException.class);
                assertThat(definitions.findExactByCode(MetadataOwner.tenant(app, tenant), command.code()))
                        .map(AgentDefinition::id).contains(first.definitionId());
                assertThatThrownBy(() -> copyService.copy(caller, sourceId,
                        new io.saasforge.agent.application.studio.AgentDefinitionCopyService.CopyDefinition(command.sourceType(), null,
                                command.code(), "Changed request", null, command.mutationId())))
                        .isInstanceOf(io.saasforge.agent.core.definition.AgentDefinitionCodeConflictException.class);
                assertThatThrownBy(() -> definitionService.create(caller,
                        new io.saasforge.agent.application.definition.AgentDefinitionCommands.CreateDefinition(
                                io.saasforge.metadata.MetadataScope.TENANT, command.code(), "Duplicate", null)))
                        .isInstanceOf(io.saasforge.agent.core.definition.AgentDefinitionCodeConflictException.class);
                var edited = draftService.save(caller, first.definitionId(), new io.saasforge.agent.application.studio.AgentDraftCommands.SaveDraft(
                        first.draftVersionNo(), "subsequent-edit", io.saasforge.agent.core.definition.AgentDraftContent.empty()));
                assertThatThrownBy(() -> copyService.copy(caller, sourceId, command))
                        .isInstanceOf(io.saasforge.agent.core.definition.AgentDefinitionCodeConflictException.class);
                var changed = io.saasforge.agent.core.definition.AgentDraftContent.empty()
                        .withModelParameterOverrides(java.util.Map.of("temperature", new java.math.BigDecimal("0.25")));
                var markerRestored = draftService.save(caller, first.definitionId(),
                        new io.saasforge.agent.application.studio.AgentDraftCommands.SaveDraft(edited.versionNo(), marker, changed));
                assertThat(markerRestored.versionNo()).isEqualTo(3L);
                assertThatThrownBy(() -> copyService.copy(caller, sourceId, command))
                        .isInstanceOf(io.saasforge.agent.core.definition.AgentDefinitionCodeConflictException.class);
            }
        }
        assertThat(jdbcTemplate.queryForObject("select count(*) from agent_definition where agent_code = 'native-copy-result'", Long.class))
                .isEqualTo(4L);
    }

    @Test
    void appCopyRecoveryDoesNotReuseAnotherTrustedTenantsMarker() {
        var caller = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, true, "agent:definition:manage", io.saasforge.security.DataScopeType.ALL);
        var secondTenant = historyCaller(PLATFORM_APP_ID, TENANT_TWO_ID, true, "agent:definition:manage", io.saasforge.security.DataScopeType.ALL);
        Long sourceId = definitionService.create(caller, new io.saasforge.agent.application.definition.AgentDefinitionCommands.CreateDefinition(
                io.saasforge.metadata.MetadataScope.APP, "app-copy-source", "Source", null)).definition().definitionId();
        draftService.save(caller, sourceId, new io.saasforge.agent.application.studio.AgentDraftCommands.SaveDraft(
                0L, "source-draft", io.saasforge.agent.core.definition.AgentDraftContent.empty()));
        var command = new io.saasforge.agent.application.studio.AgentDefinitionCopyService.CopyDefinition(
                io.saasforge.agent.application.studio.AgentDefinitionCopyService.SourceType.DRAFT, null,
                "app-copy-target", "Result", null, "one-copy-command");
        var created = copyService.copy(caller, sourceId, command);
        assertThatThrownBy(() -> copyService.copy(secondTenant, sourceId, command))
                .isInstanceOf(io.saasforge.agent.core.definition.AgentDefinitionCodeConflictException.class);
        assertThat(copyService.copy(caller, sourceId, command)).isEqualTo(created);
    }

    @Test
    void concurrentNativeCopiesWithOneCommandCommitOnlyOneTargetDefinition() throws Exception {
        var caller = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, true, "agent:definition:manage", io.saasforge.security.DataScopeType.ALL);
        Long sourceId = definitionService.create(caller, new io.saasforge.agent.application.definition.AgentDefinitionCommands.CreateDefinition(
                io.saasforge.metadata.MetadataScope.TENANT, "concurrent-copy-source", "Source", null)).definition().definitionId();
        draftService.save(caller, sourceId, new io.saasforge.agent.application.studio.AgentDraftCommands.SaveDraft(
                0L, "source-draft", io.saasforge.agent.core.definition.AgentDraftContent.empty()));
        var command = new io.saasforge.agent.application.studio.AgentDefinitionCopyService.CopyDefinition(
                io.saasforge.agent.application.studio.AgentDefinitionCopyService.SourceType.DRAFT, null,
                "concurrent-copy-target", "Result", null, "same-concurrent-command");
        var start = new java.util.concurrent.CountDownLatch(1);
        var ready = new java.util.concurrent.CountDownLatch(2);
        java.util.concurrent.Callable<io.saasforge.agent.application.studio.AgentDefinitionCopyService.CopyResult> action = () -> {
            ready.countDown();
            if (!start.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("copy start timed out");
            return copyService.copy(caller, sourceId, command);
        };
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = executor.submit(action);
            var second = executor.submit(action);
            assertThat(ready.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(first.get(20, java.util.concurrent.TimeUnit.SECONDS))
                    .isEqualTo(second.get(20, java.util.concurrent.TimeUnit.SECONDS));
        }
        assertThat(jdbcTemplate.queryForObject("select count(*) from agent_definition where agent_code = 'concurrent-copy-target'", Long.class))
                .isEqualTo(1L);
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void setUp() {
        AgentPostgresFixtureReset.reset(jdbcTemplate, POSTGRES);
        // Persistence fixtures use synthetic historical actors.
        when(identities.resolve(any())).thenAnswer(call -> {
            AgentRunIdentitySnapshot snapshot = call.getArgument(0);
            return historyCaller(snapshot.sourceAppId(), snapshot.tenantId(), true, "agent:definition:read", null);
        });
        jdbcTemplate.update("""
                insert into sys_app (
                    id, app_code, app_name, app_type, status, config_payload,
                    created_at, updated_at, version_no
                ) values (
                    ?, 'app-b-agent-test', 'Secondary App Agent Test', 'BUSINESS', 'ACTIVE', '{}'::jsonb,
                    now(), now(), 0
                ) on conflict (id) do nothing
                """, SECONDARY_APP_ID);
        jdbcTemplate.update("""
                insert into sys_tenant (
                    id, tenant_code, tenant_name, tenant_type, status, isolation_mode,
                    created_at, updated_at
                ) values (
                    ?, 'agent-tenant-one', 'Agent Tenant One', 'ORGANIZATION', 'ACTIVE',
                    'SHARED_SCHEMA', now(), now()
                ) on conflict (id) do nothing
                """, TENANT_ONE_ID);
        jdbcTemplate.update("""
                insert into sys_tenant (
                    id, tenant_code, tenant_name, tenant_type, status, isolation_mode,
                    created_at, updated_at
                ) values (
                    ?, 'agent-tenant-two', 'Agent Tenant Two', 'ORGANIZATION', 'ACTIVE',
                    'SHARED_SCHEMA', now(), now()
                ) on conflict (id) do nothing
                """, TENANT_TWO_ID);

        transactionTemplate = new TransactionTemplate(transactionManager);
    }


    @Autowired private io.saasforge.metadatachange.port.MetadataRevisionReader metadataReader;
    @Autowired private io.saasforge.metadatachange.core.MetadataResourceRegistry metadataRegistry;

    @Test
    @org.springframework.transaction.annotation.Transactional
    void allThreeNativeAgentHistoriesUseExactOwnersAndProtectedSummaries() {
        long sequence = 880000L;
        for (long app : List.of(PLATFORM_APP_ID, SECONDARY_APP_ID)) {
            for (Long tenant : java.util.Arrays.asList(null, TENANT_ONE_ID, TENANT_TWO_ID)) {
                long base = sequence;
                sequence += 1000;
                var owner = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(app, tenant);
                definitions.insert(definition(base, owner, "history", "History"));
                skillDefinitions.insert(skillDefinition(base + 10, owner, "history", "History", 3));
                capabilities.insert(capability(base + 20, owner, "history"));
                for (int n = 1; n <= 3; n++) {
                    publishFixture(releases, release(base + 100 + n, owner, base, n, "history-" + (base + n), HEX, List.of(), List.of()));
                    skillReleases.insert(skillRelease(base + 200 + n, owner, base + 10, n, AgentSkillReleaseStatus.ACTIVE, HEX));
                    capabilities.insertVersion(capabilityVersion(base + 300 + n, owner, base + 20, "history", n));
                }
                var caller = historyCaller(app, tenant == null ? TENANT_ONE_ID : tenant, true, "agent:definition:read", null);
                String[] types = {"AGENT_RELEASE", "AGENT_SKILL_RELEASE", "AGENT_CAPABILITY"};
                String[] permissions = {"agent:definition:read", "agent:skill:read", "agent:capability:read"};
                String[] keys = {Long.toString(base), Long.toString(base + 10), "history"};
                for (int index = 0; index < types.length; index++) {
                    var identity = new io.saasforge.metadatachange.core.MetadataIdentity(tenant == null ? io.saasforge.metadata.MetadataScope.APP : io.saasforge.metadata.MetadataScope.TENANT, app, tenant, types[index], keys[index]);
                    long firstId = base + (index + 1) * 100 + 1;
                    var page = metadataReader.list(caller, identity, 1, 2);
                    assertThat(page.total()).isEqualTo(3);
                    assertThat(page.items()).extracting(io.saasforge.metadatachange.core.MetadataRevision::id).containsExactly(firstId + 2, firstId + 1);
                    var second = metadataReader.list(caller, identity, 2, 2);
                    assertThat(second.currentRevisionId()).isEqualTo(firstId + 2);
                    assertThat(second.items()).extracting(io.saasforge.metadatachange.core.MetadataRevision::id).containsExactly(firstId);
                    var revision = metadataReader.get(caller, identity, firstId);
                    assertThat(revision.effective()).isNull();
                    assertThat(revision.snapshot().canonicalJson()).doesNotContain("You are a workflow assistant.", "Use platform workflow validation checks.");
                    assertThat(metadataReader.compare(caller, identity, firstId, firstId + 2)).isNotNull();
                    assertThatThrownBy(() -> metadataReader.get(caller, identity, firstId + 9999)).isInstanceOf(RuntimeException.class);
                    assertThatThrownBy(() -> metadataReader.compare(caller, identity, firstId, firstId + 9999)).isInstanceOf(RuntimeException.class);
                    for (var dataScope : java.util.Arrays.asList(null, io.saasforge.security.DataScopeType.SELF)) {
                        var denied = historyCaller(app, caller.tenantId(), false, permissions[index], dataScope);
                        assertThatThrownBy(() -> metadataReader.list(denied, identity, 1, 2)).isInstanceOf(RuntimeException.class);
                        assertThatThrownBy(() -> metadataReader.get(denied, identity, firstId)).isInstanceOf(RuntimeException.class);
                        assertThatThrownBy(() -> metadataReader.compare(denied, identity, firstId, firstId + 1)).isInstanceOf(RuntimeException.class);
                    }
                    var allowed = historyCaller(app, caller.tenantId(), false, permissions[index], io.saasforge.security.DataScopeType.ALL);
                    assertThat(metadataReader.get(allowed, identity, firstId)).isNotNull();
                }
                assertThat(releases.findExactHistory(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(app, tenant == null ? TENANT_ONE_ID : null), base, base + 101)).isEmpty();
                assertThat(skillReleases.findExactHistory(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(app == PLATFORM_APP_ID ? SECONDARY_APP_ID : PLATFORM_APP_ID, tenant), base + 10, base + 201)).isEmpty();
                assertThat(capabilities.findExactHistory(owner, base + 999, base + 301)).isEmpty();
            }
        }
        assertThat(metadataRegistry.nativeProvider("AGENT_RELEASE")).isPresent();
        assertThat(metadataRegistry.nativeProvider("AGENT_SKILL_RELEASE")).isPresent();
        assertThat(metadataRegistry.nativeProvider("AGENT_CAPABILITY")).isPresent();
    }

    @Autowired private io.saasforge.workflow.port.WorkflowTemplateManagementUseCase workflowTemplates;
    @Autowired private io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer workflowFinalizer;

    @Test
    void compiledWorkflowRejectsCommittedConcurrentDisplayAndDesignerChanges() throws Exception {
        var caller = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, true, "workflow:template:edit", null);
        var hasher = new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher();
        var nodes = List.of(
                new io.saasforge.workflow.core.WorkflowNodeTemplate("start", "Start", io.saasforge.workflow.core.graph.WorkflowNodeType.START, io.saasforge.workflow.core.WorkflowOwnerType.PLATFORM, "", 0, true, java.util.Map.of(), java.util.Map.of(), java.util.Map.of(), java.util.Map.of()),
                new io.saasforge.workflow.core.WorkflowNodeTemplate("end", "End", io.saasforge.workflow.core.graph.WorkflowNodeType.END, io.saasforge.workflow.core.WorkflowOwnerType.PLATFORM, "", 10, true, java.util.Map.of(), java.util.Map.of(), java.util.Map.of(), java.util.Map.of()));
        var graph = new io.saasforge.workflow.core.graph.WorkflowGraphDefinition(List.of(new io.saasforge.workflow.core.graph.WorkflowGraphEdge("edge", "start", "done", "end", java.util.Map.of())), java.util.Map.of(), java.util.Map.of());
        for (String field : List.of("flow_name", "description", "designer_payload")) {
            var draft = workflowTemplates.createDraft(new io.saasforge.workflow.core.template.CreateWorkflowTemplateDraftCommand(caller,io.saasforge.metadata.MetadataScope.TENANT,  "concurrent-" + field, "Original", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, nodes, graph));
            var prepared = workflowTemplates.preparePublish(caller, draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT);
            try (var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
                pool.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                    String value = field.equals("designer_payload") ? "'{\"position\":42}'::jsonb" : "'Changed concurrently'";
                    jdbcTemplate.update("update workflow_template set " + field + " = " + value
                            + ", updated_by_type = 'SYS_USER', updated_by_id = ?, updated_execution_reference = null"
                            + ", updated_at = ?, version_no = version_no + 1"
                            + " where app_id = ? and id = ? and version_no = ?",
                            caller.actor().actorId(), java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC),
                            caller.appContext().appId(), draft.id(), draft.audit().versionNo());
                })).get(10, java.util.concurrent.TimeUnit.SECONDS);
            }
            var updated = workflowTemplates.get(caller, draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT);
            assertThat(hasher.authoringDigest(updated)).isEqualTo(prepared.authoringDigest());
            assertThat(hasher.revisionDigest(updated)).isNotEqualTo(prepared.revisionDigest());
            assertThatThrownBy(() -> workflowFinalizer.publish(caller, prepared)).isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_VERSION_CONFLICT"));
            assertThat(workflowTemplates.get(caller, draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT).status()).isEqualTo(io.saasforge.workflow.core.WorkflowTemplateStatus.DRAFT);
            assertThat(workflowTemplates.publish(caller, draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT,
                    hasher.authoringDigest(updated), hasher.revisionDigest(updated)).status()).isEqualTo(io.saasforge.workflow.core.WorkflowTemplateStatus.PUBLISHED);
        }
    }

    private static io.saasforge.security.SecurityContext historyCaller(long app, long tenant, boolean superAdmin, String permission, io.saasforge.security.DataScopeType dataScope) {
        return new io.saasforge.security.SecurityContext(new io.saasforge.security.TenantContext(tenant, "admin", "ADMIN", "Admin", 1),
                new io.saasforge.security.AppContext(app, "app", "App", 1), Set.of(tenant),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, ACTOR_ID, "Admin", "INTERNAL"),
                superAdmin ? Set.of("SUPER_ADMIN") : Set.of(), Set.of(permission),
                dataScope == null ? List.of() : List.of(new io.saasforge.security.SecurityDataScope(permission.substring(0, permission.lastIndexOf(':')), dataScope, null)),
                null, Set.of(), Set.of(), "history", AuthenticationMethod.BEARER, 1L);
    }

    @Test
    void sameCodeInTwoAppsNeverCrossReadsOrFallsBackToSaaSForge() {
        definitions.insert(definition(101001L, MetadataOwner.app(PLATFORM_APP_ID), "support", "Platform Console Support"));
        definitions.insert(definition(201001L, MetadataOwner.app(SECONDARY_APP_ID), "support", "Secondary App Support"));

        AgentDefinition platform = definitions
                .findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.app(PLATFORM_APP_ID)), "support")
                .orElseThrow();
        AgentDefinition appB = definitions
                .findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.app(SECONDARY_APP_ID)), "support")
                .orElseThrow();

        assertThat(platform.id()).isEqualTo(101001L);
        assertThat(appB.id()).isEqualTo(201001L);
        assertThat(definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.app(SECONDARY_APP_ID)), platform.id())).isEmpty();
        assertThatThrownBy(() -> definitions.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(null), "support"))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("owner");
    }

    @Test
    void tenantVisibilityPrefersExactTenantRowsAndHidesSharedDuplicatesFromPages() {
        definitions.insert(definition(102001L, MetadataOwner.app(PLATFORM_APP_ID), "support", "Shared Support"));
        definitions.insert(definition(102002L, MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID), "support", "Tenant Support"));

        Optional<AgentDefinition> tenantOne = definitions.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID)),
                "support"
        );
        Optional<AgentDefinition> tenantTwo = definitions.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_TWO_ID)),
                "support"
        );

        assertThat(tenantOne).map(AgentDefinition::id).contains(102002L);
        assertThat(tenantTwo).map(AgentDefinition::id).contains(102001L);
        assertThat(definitions.listVisible(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID)), 0L, 10))
                .extracting(AgentDefinition::id)
                .containsExactly(102002L);
    }

    @Test
    void capabilityVersionBatchReadsPreserveRequestedOrderAndFailClosedForDuplicatesOrOutOfScope() {
        capabilities.insert(capability(103001L, MetadataOwner.app(PLATFORM_APP_ID), "file.parse"));
        capabilities.insertVersion(capabilityVersion(
                103011L,
                MetadataOwner.app(PLATFORM_APP_ID),
                103001L,
                "file.parse",
                1
        ));
        capabilities.insertVersion(capabilityVersion(
                103012L,
                MetadataOwner.app(PLATFORM_APP_ID),
                103001L,
                "file.parse",
                2
        ));
        capabilities.insert(capability(203001L, MetadataOwner.app(SECONDARY_APP_ID), "file.parse"));
        capabilities.insertVersion(capabilityVersion(
                203011L,
                MetadataOwner.app(SECONDARY_APP_ID),
                203001L,
                "file.parse",
                1
        ));

        assertThat(capabilities.findVisibleVersionsByIds(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.app(PLATFORM_APP_ID)),
                List.of(103012L, 103011L)
        ))
                .extracting(AgentCapabilityVersion::id)
                .containsExactly(103012L, 103011L);
        assertThat(capabilities.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.app(PLATFORM_APP_ID)),
                AgentCapabilityRef.of("file.parse", 1)
        ))
                .map(AgentCapabilityVersion::id)
                .contains(103011L);
        assertThat(capabilities.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.app(SECONDARY_APP_ID)), 103011L)).isEmpty();
        assertThatThrownBy(() -> capabilities.findVisibleVersionsByIds(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.app(PLATFORM_APP_ID)),
                List.of(103011L, 103011L)
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate");
        assertThatThrownBy(() -> capabilities.findVisibleVersionsByIds(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.app(PLATFORM_APP_ID)),
                List.of(103011L, 203011L)
        ))
                .isInstanceOf(AgentMetadataNotFoundException.class)
                .hasMessageContaining("capability version");
    }

    @Test
    void releaseInsertRequiresCallerTransactionAndStoresContentBindingsAndIdempotencyAtomically() {
        MetadataOwner scope = MetadataOwner.app(PLATFORM_APP_ID);
        definitions.insert(definition(104001L, scope, "release-agent", "Release Agent"));
        capabilities.insert(capability(104002L, scope, "file.parse"));
        capabilities.insertVersion(capabilityVersion(104003L, scope, 104002L, "file.parse", 1));

        AgentReleaseNumberAllocation allocation = definitions
                .advanceReleaseSequence(scope, 104001L, 0L, 0, NOW)
                .orElseThrow();
        assertThat(allocation.releaseNo()).isEqualTo(1);
        assertThat(allocation.definitionVersionNo()).isEqualTo(1L);
        assertThat(definitions.advanceReleaseSequence(scope, 104001L, 0L, 0, NOW)).isEmpty();

        AgentRelease release = release(104011L, scope, 104001L, allocation.releaseNo(), "release-idem", HEX);

        assertThatThrownBy(() -> releases.insert(release))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("active transaction");

        transactionTemplate.executeWithoutResult(status -> publishFixture(releases, release));
        AgentRelease stored = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), release.id()).orElseThrow();

        assertThat(stored.content().modelProfileCode()).isEqualTo("gpt-5.6-agent");
        assertThat(stored.capabilityBindings()).containsExactly(new AgentReleaseCapabilityBinding(
                104003L,
                AgentCapabilityRef.of("file.parse", 1),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        ));

        transactionTemplate.executeWithoutResult(status -> publishFixture(releases, release));
        assertThat(releases.findByDefinitionAndIdempotencyKey(scope, 104001L, "release-idem"))
                .map(AgentRelease::id)
                .contains(104011L);

        AgentRelease conflict = release(104012L, scope, 104001L, 2, "release-idem", "b".repeat(64));
        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> releases.insert(conflict)))
                .isInstanceOf(AgentIdempotencyConflictException.class)
                .hasMessageContaining("release-idem");
    }

    @Test
    void activationRechecksIndirectCompensationAcrossDirectoryBoundaries() {
        var owner = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID);
        var admin = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, true, "agent:capability:read", null);
        capabilities.insert(capability(108001L, owner, "undo"));
        capabilities.insert(capability(108002L, owner, "compensate"));
        capabilities.insert(capability(108003L, owner, "action"));
        capabilities.insertVersion(capabilityVersion(108011L, owner, 108001L, "undo", 1));
        transactionTemplate.executeWithoutResult(status -> capabilities.insertVersion(
                capabilityVersion(108012L, owner, 108002L, "compensate", 1, 108011L)));
        directories.apply(admin, Kind.CAPABILITY, 108001L, Action.DISABLE,
                new Command(MetadataScope.TENANT, 0, "pause", "pause-undo"));
        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> capabilities.insertVersion(
                capabilityVersion(108013L, owner, 108003L, "action", 1, 108012L))))
                .extracting("errorCode").isEqualTo("AGENT_CAPABILITY_COMPENSATION_UNAVAILABLE");
    }

    @Autowired private AgentLifecycleService lifecycle;
    @Autowired private AgentDirectoryRepository directoryRows;
    @Autowired private AgentLifecycleRepository lifecycleRows;
    @MockitoBean private AgentCurrentSecurityContextResolver identities;

    @Test
    void lifecycleRechecksDependenciesAtCommitAndNeverDisclosesOtherTenantOrActorReceipts() {
        var shared = MetadataOwner.app(PLATFORM_APP_ID);
        var tenant = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_TWO_ID);
        var admin = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, true, "agent:capability:read", null);
        var other = historyCaller(PLATFORM_APP_ID, TENANT_TWO_ID, true, "agent:capability:read", null);
        var otherApp = historyCaller(SECONDARY_APP_ID, TENANT_ONE_ID, true, "agent:capability:read", null);
        capabilities.insert(capability(119002L, shared, "verify"));
        capabilities.insert(capability(219002L, MetadataOwner.app(SECONDARY_APP_ID), "verify"));
        var version = capabilityVersion(119003L, shared, 119002L, "verify", 1);
        capabilities.insertVersion(version);
        capabilities.insertVersion(capabilityVersion(219003L, MetadataOwner.app(SECONDARY_APP_ID), 219002L, "verify", 1));
        var scope = MetadataScope.APP;
        var kind = Kind.CAPABILITY;
        var action = AgentLifecycle.Action.RETIRE;
        var row = lifecycle.versions(admin, kind, scope, 119002L, null, 20).items().getFirst();
        assertThat(row.versionId()).isEqualTo(version.id());
        assertThat(row.executionTarget()).isEqualTo(AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
        assertThatThrownBy(() -> lifecycle.versions(otherApp, kind, scope, 119002L, null, 20))
                .extracting("errorCode").isEqualTo("AGENT_LIFECYCLE_NOT_FOUND");
        assertThat(lifecycle.impact(admin, kind, scope, 119002L, version.id(), action, 1, 20).allowed()).isTrue();
        definitions.insert(definition(119001L, tenant, "dependent", "Dependent"));
        var release = release(119004L, tenant, 119001L, 1, "first", HEX,
                List.of(new AgentReleaseCapabilityBinding(version.id(), version.ref(),
                        AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE)), List.of());
        transactionTemplate.executeWithoutResult(status -> {
            publishFixture(releases, release);
            aliases.insert(new AgentAlias(119005L, tenant, 119001L, "live", release.id(), AgentAliasStatus.ACTIVE,
                    ACTOR_ID, NOW, null, null, 1L));
        });
        var command = new AgentLifecycle.Command(scope, version.id(), row.versionNo(), "unsafe version", "withdraw");
        assertThatThrownBy(() -> lifecycle.apply(admin, kind, 119002L, action, command))
                .extracting("errorCode").isEqualTo("AGENT_LIFECYCLE_IN_USE");
        assertThat(capabilities.hasActiveReferences(shared, version.id())).isTrue();
        var hidden = lifecycle.impact(admin, kind, scope, 119002L, version.id(), action, 1, 20);
        assertThat(hidden.hasOtherImpact()).isTrue();
        assertThat(hidden.allowed()).isFalse();
        assertThat(hidden.items()).isEmpty();
        assertThat(hidden.blockingTotal()).isZero();
        var visible = lifecycle.impact(other, kind, scope, 119002L, version.id(), action, 1, 1);
        assertThat(visible.total()).isEqualTo(2);
        assertThat(visible.hasNext()).isTrue();
        assertThat(visible.items().getFirst().direct()).isTrue();
        assertThat(lifecycle.impact(other, kind, scope, 119002L, version.id(), action, 2, 1)
                .items().getFirst().direct()).isFalse();
        var security = AgentLifecycle.Action.SECURITY_RETIRE;
        var downgraded = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, false, "agent:capability:read",
                io.saasforge.security.DataScopeType.ALL);
        doReturn(downgraded, admin).when(identities).resolve(any());
        assertThatThrownBy(() -> lifecycle.apply(admin, kind, 119002L, security, command))
                .extracting("errorCode").isEqualTo("AGENT_PLATFORM_ADMIN_REQUIRED");
        var receipt = lifecycle.apply(admin, kind, 119002L, security, command);
        assertThat(lifecycle.operation(admin, kind, scope, "withdraw")).isEqualTo(receipt);
        var latePolicy = policy(119006L, shared, AgentPolicyTarget.forCapability(version.id()),
                AgentPolicyStatus.ACTIVE, ACTOR_ID, NOW);
        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> policies.insert(latePolicy)))
                .extracting("errorCode").isEqualTo("AGENT_POLICY_TARGET_UNAVAILABLE");
        assertThat(lifecycle.apply(admin, kind, 119002L, security, command)).isEqualTo(receipt);
        doReturn(downgraded, downgraded, admin).when(identities).resolve(any());
        assertThatThrownBy(() -> lifecycle.apply(admin, kind, 119002L, security, command))
                .extracting("errorCode").isEqualTo("AGENT_PLATFORM_ADMIN_REQUIRED");
        assertThatThrownBy(() -> lifecycle.operation(admin, kind, scope, "withdraw"))
                .extracting("errorCode").isEqualTo("AGENT_PLATFORM_ADMIN_REQUIRED");
        assertThatThrownBy(() -> lifecycle.operation(other, kind, scope, "withdraw"))
                .extracting("errorCode").isEqualTo("AGENT_LIFECYCLE_OPERATION_NOT_FOUND");
        assertThatThrownBy(() -> lifecycle.apply(admin, kind, 119002L, action, command))
                .extracting("errorCode").isEqualTo("AGENT_LIFECYCLE_OPERATION_KEY_CONFLICT");
        assertThat(lifecycle.versions(otherApp, kind, scope, 219002L, null, 20).items().getFirst().status().name())
                .isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject("""
                select impact_snapshot::text from agent_lifecycle_action
                where id=? and app_id=? and tenant_id is null and operation_tenant_id=? and actor_id=?
                  and action_type='SECURITY_RETIRE' and reason='unsafe version'
                """, String.class, receipt.operationId(), PLATFORM_APP_ID, TENANT_ONE_ID, ACTOR_ID))
                .contains("119004", "119005").doesNotContain("219003");
        assertThatThrownBy(() -> jdbcTemplate.update("delete from agent_lifecycle_action where id=?", receipt.operationId()))
                .hasMessageContaining("immutable");
        assertThat(jdbcTemplate.queryForObject("select agent_directory_admit(?,?,'DEFINITION',?,false,null,null)",
                Boolean.class, PLATFORM_APP_ID, TENANT_TWO_ID, release.id())).isFalse();
    }

    @Test
    void lifecycleLosingTheVersionComparisonLeavesNoLedgerOrMutation() {
        var owner = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID);
        var target = new Target(owner, Kind.DEFINITION, 119301L);
        definitions.insert(definition(target.id(), owner, "unused", "Unused"));
        var key = new AgentDirectoryRepository.Key(owner, target.kind(), TENANT_ONE_ID, ACTOR_ID, "stale");
        transactionTemplate.executeWithoutResult(status -> {
            var row = directoryRows.find(target, true).orElseThrow().item();
            var receipt = new AgentLifecycle.LifecycleReceipt(119302L, key.idempotencyKey(), AgentLifecycle.Action.DELETE,
                    owner.scope(), target.kind(), target.id(), null, AgentLifecycle.State.DELETED, row.versionNo() + 2, NOW);
            var result = lifecycleRows.transition(new AgentLifecycleRepository.Fact(key,
                    new AgentLifecycleRepository.Record(receipt, HEX), row, "unused", "stale-trace"));
            assertThat(result).isEqualTo(AgentLifecycleRepository.Transition.STALE);
        });
        assertThat(lifecycleRows.operation(key)).isEmpty();
        assertThat(directoryRows.find(target, false)).isPresent();
    }

    @Test
    void lifecyclePersistsAllReferencesBeyondThePreviewAndReplaysTheSameReceipt() {
        var owner = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID);
        var admin = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, true, "agent:definition:read", null);
        definitions.insert(definition(119601L, owner, "archived", "Archived"));
        var active = release(119602L, owner, 119601L, 1, "archived", HEX, List.of(), List.of());
        transactionTemplate.executeWithoutResult(status -> {
            publishFixture(releases, active);
            for (int i = 0; i < 103; i++) {
                aliases.insert(new AgentAlias(120001L + i, owner, 119601L, "archived-" + i, active.id(),
                        AgentAliasStatus.DISABLED, ACTOR_ID, NOW, null, null, 1L));
            }
        });
        var action = AgentLifecycle.Action.RETIRE;
        var page = lifecycle.impact(admin, Kind.DEFINITION, owner.scope(), 119601L, active.id(), action, 1, 20);
        assertThat(page.items()).hasSize(20);
        assertThat(page.total()).isEqualTo(103);
        var penultimate = lifecycle.impact(admin, Kind.DEFINITION, owner.scope(), 119601L, active.id(), action, 5, 20);
        assertThat(penultimate.items()).hasSize(20);
        assertThat(penultimate.items().getFirst().id()).isEqualTo(120081L);
        assertThat(penultimate.items().getLast().id()).isEqualTo(120100L);
        assertThat(penultimate.hasNext()).isTrue();
        var last = lifecycle.impact(admin, Kind.DEFINITION, owner.scope(), 119601L, active.id(), action, 6, 20);
        assertThat(last.items()).extracting(AgentLifecycle.LifecycleDependency::id)
                .containsExactly(120101L, 120102L, 120103L);
        assertThat(last.hasNext()).isFalse();
        var beyond = lifecycle.impact(admin, Kind.DEFINITION, owner.scope(), 119601L, active.id(), action,
                Integer.MAX_VALUE, 100);
        assertThat(beyond.items()).isEmpty();
        assertThat(beyond.total()).isEqualTo(103);
        assertThat(beyond.allowed()).isTrue();
        var command = new AgentLifecycle.Command(owner.scope(), active.id(), page.versionNo(), "superseded", "archive");
        var receipt = lifecycle.apply(admin, Kind.DEFINITION, 119601L, action, command);
        assertThat(lifecycle.apply(admin, Kind.DEFINITION, 119601L, action, command)).isEqualTo(receipt);
        assertThat(jdbcTemplate.queryForObject("""
                select jsonb_array_length(impact_snapshot->'references') = 103
                  and impact_snapshot #>> '{references,0,id}' = '120001'
                  and impact_snapshot #>> '{references,102,id}' = '120103'
                from agent_lifecycle_action where id=? and app_id=? and tenant_id=? and actor_id=?
                """, Boolean.class, receipt.operationId(), PLATFORM_APP_ID, TENANT_ONE_ID, ACTOR_ID)).isTrue();
    }

    @Test
    void lifecycleRetainsFrozenHistoryAndOnlyUnbindsDisabledAliases() {
        var admin = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, true, "agent:definition:read", null);
        var scope = MetadataScope.TENANT;
        var tenant = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID);
        var kind = Kind.DEFINITION;
        definitions.insert(definition(119101L, tenant, "retained", "Retained"));
        var staged = release(119102L, tenant, 119101L, 1, "staged", HEX, List.of(), List.of());
        var active = release(119103L, tenant, 119101L, 2, "active", HEX, List.of(), List.of());
        transactionTemplate.executeWithoutResult(status -> {
            releases.insert(staged);
            publishFixture(releases, active);
            aliases.insert(new AgentAlias(119104L, tenant, 119101L, "pinned", active.id(), AgentAliasStatus.ACTIVE,
                    ACTOR_ID, NOW, null, null, 1L));
        });
        var versions = lifecycle.versions(admin, kind, scope, 119101L, null, 1);
        assertThat(versions.nextId()).isEqualTo(staged.id());
        var abandon = new AgentLifecycle.Command(scope, staged.id(), staged.versionNo(), "wrong input", "abandon");
        assertThat(lifecycle.apply(admin, kind, 119101L, AgentLifecycle.Action.ABANDON, abandon).status().name())
                .isEqualTo("ABANDONED");
        assertThat(jdbcTemplate.queryForObject("""
                select abandoned_by_id from agent_release where id=? and abandoned_by_type='SYS_USER'
                """, Long.class, staged.id())).isEqualTo(ACTOR_ID);
        var retire = new AgentLifecycle.Command(scope, active.id(),
                lifecycle.versions(admin, kind, scope, 119101L, staged.id(), 1).items().getFirst().versionNo(),
                "superseded", "retire");
        assertThatThrownBy(() -> lifecycle.apply(admin, kind, 119101L, AgentLifecycle.Action.RETIRE, retire))
                .extracting("errorCode").isEqualTo("AGENT_LIFECYCLE_IN_USE");
        assertThat(lifecycle.impact(admin, Kind.ALIAS, scope, 119104L, null, AgentLifecycle.Action.UNBIND,
                1, 20).allowed()).isFalse();
        var disabled = directories.apply(admin, Kind.ALIAS, 119104L, Action.DISABLE, new Command(scope, 1, "unlink", "pause"));
        var unbind = new AgentLifecycle.Command(scope, null, disabled.versionNo(), "unlink", "unlink");
        var receipt = lifecycle.apply(admin, Kind.ALIAS, 119104L, AgentLifecycle.Action.UNBIND, unbind);
        assertThat(receipt.status().name()).isEqualTo("UNBOUND");
        assertThat(lifecycle.apply(admin, Kind.ALIAS, 119104L, AgentLifecycle.Action.UNBIND, unbind)).isEqualTo(receipt);
        assertThat(lifecycle.apply(admin, kind, 119101L, AgentLifecycle.Action.RETIRE, retire).status().name())
                .isEqualTo("RETIRED");
        assertThat(lifecycle.impact(admin, kind, scope, 119101L, null, AgentLifecycle.Action.DELETE, 1, 20)
                .allowed()).isFalse();
    }

    @Test
    void lifecycleDeletionIsIsolatedAndRequiresIndependentActionPermissionAndExactRevision() {
        var scope = MetadataScope.TENANT;
        var owner = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID);
        var admin = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, true, "agent:definition:read", null);
        var reader = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, false, "agent:definition:read",
                io.saasforge.security.DataScopeType.ALL);
        definitions.insert(definition(119201L, owner, "empty", "Empty"));
        var kind = Kind.DEFINITION;
        var delete = AgentLifecycle.Action.DELETE;
        var preview = lifecycle.impact(admin, kind, scope, 119201L, null, delete, 1, 20);
        assertThat(preview.allowed()).isTrue();
        var command = new AgentLifecycle.Command(scope, null, preview.versionNo(), "unused", "cleanup");
        assertThatThrownBy(() -> lifecycle.apply(reader, kind, 119201L, delete, command))
                .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThatThrownBy(() -> lifecycle.apply(admin, kind, 119201L, delete,
                new AgentLifecycle.Command(scope, null, preview.versionNo() + 1, "unused", "cleanup")))
                .extracting("errorCode").isEqualTo("AGENT_LIFECYCLE_VERSION_CONFLICT");
        var receipt = lifecycle.apply(admin, kind, 119201L, delete, command);
        assertThat(lifecycle.operation(admin, kind, scope, "cleanup")).isEqualTo(receipt);
        assertThatThrownBy(() -> lifecycle.operation(reader, kind, scope, "cleanup"))
                .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThat(definitions.findExactByCode(owner, "empty")).isEmpty();
    }

    @Test
    void lifecyclePreparedInstallationProtectsAnEmptyDirectoryInItsOwnAppOnly() {
        var admin = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, true, "agent:definition:read", null);
        var second = historyCaller(SECONDARY_APP_ID, TENANT_ONE_ID, true, "agent:definition:read", null);
        definitions.insert(definition(119230L, MetadataOwner.app(PLATFORM_APP_ID), "reserved", "Reserved"));
        definitions.insert(definition(119231L, MetadataOwner.app(SECONDARY_APP_ID), "reserved", "Reserved"));
        jdbcTemplate.update("""
                insert into metadata_native_installation_action(id,resource_type,owner_scope,owner_app_id,resource_code,
                    installation_id,plan_revision,material_digest,native_version_id,action,before_projection,after_projection,
                    after_state_digest,actor_type,actor_id,entry_app_id,operation_tenant_id,occurred_at)
                values (119232,'AGENT_RELEASE','APP',?,'reserved',119233,1,?,119234,'PREPARE','{}','{}',?,
                    'SYS_USER',?,?,?,now())
                """, PLATFORM_APP_ID, HEX, HEX, ACTOR_ID, PLATFORM_APP_ID, TENANT_ONE_ID);
        var command = new AgentLifecycle.Command(MetadataScope.APP, null, 0, "empty", "cleanup-reserved");
        assertThatThrownBy(() -> lifecycle.apply(admin, Kind.DEFINITION, 119230L, AgentLifecycle.Action.DELETE, command))
                .extracting("errorCode").isEqualTo("AGENT_LIFECYCLE_IN_USE");
        assertThat(lifecycle.apply(second, Kind.DEFINITION, 119231L, AgentLifecycle.Action.DELETE, command).status())
                .isEqualTo(AgentLifecycle.State.DELETED);
    }

    @Test
    void lifecycleCannotEraseDiscoveredOrBoundMcpAndRejectsAppScope() {
        var admin = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, true, "agent:mcp:read", null);
        var scope = MetadataScope.TENANT;
        jdbcTemplate.update("""
                insert into agent_mcp_connection(id,app_id,tenant_id,connection_code,connection_name,transport,endpoint_uri,
                    egress_policy,status,created_by_type,created_by_id,created_at,updated_at,version_no)
                values (119301,?,?,'unused','Unused','STREAMABLE_HTTP','https://fixture.invalid/mcp','{}',
                    'ACTIVE','SYS_USER',?,now(),now(),0)
                """, PLATFORM_APP_ID, TENANT_ONE_ID, ACTOR_ID);
        jdbcTemplate.update("""
                insert into agent_mcp_connection(id,app_id,tenant_id,connection_code,connection_name,transport,endpoint_uri,
                    egress_policy,status,created_by_type,created_by_id,created_at,updated_at,version_no)
                select 119303,app_id,tenant_id,'used','Used',transport,endpoint_uri,egress_policy,status,created_by_type,
                    created_by_id,created_at,updated_at,version_no from agent_mcp_connection where id=119301
                """);
        jdbcTemplate.update("""
                insert into agent_mcp_capability_snapshot(id,app_id,tenant_id,connection_id,snapshot_no,discovery_status,
                    tools_payload,resources_payload,prompts_payload,failure_code,discovered_by_type,discovered_by_id,
                    discovered_at,connection_version_no)
                values (119304,?,?,119303,1,'FAILED','[]','[]','[]','UNAVAILABLE','SYS_USER',?,now(),0)
                """, PLATFORM_APP_ID, TENANT_ONE_ID, ACTOR_ID);
        var command = new AgentLifecycle.Command(scope, null, 0, "unused", "delete-mcp");
        var delete = AgentLifecycle.Action.DELETE;
        assertThatThrownBy(() -> lifecycle.impact(admin, Kind.MCP, MetadataScope.APP, 119301L, null, delete, 1, 20))
                .isInstanceOf(IllegalArgumentException.class);
        var retained = lifecycle.impact(admin, Kind.MCP, scope, 119303L, null, delete, 1, 20);
        assertThat(retained.allowed()).isFalse();
        assertThat(retained.items()).extracting(AgentLifecycle.LifecycleDependency::type).containsExactly("MCP_DISCOVERY");
        assertThat(lifecycle.impact(admin, Kind.MCP, scope, 119301L, null, delete, 1, 20).allowed()).isTrue();
        jdbcTemplate.update("""
                insert into agent_mcp_auth_binding(id,app_id,tenant_id,connection_id,header_name,scheme)
                values (119302,?,?,119301,'authorization','BEARER')
                """, PLATFORM_APP_ID, TENANT_ONE_ID);
        assertThatThrownBy(() -> lifecycle.apply(admin, Kind.MCP, 119301L, delete, command))
                .extracting("errorCode").isEqualTo("AGENT_LIFECYCLE_IN_USE");
        jdbcTemplate.update("delete from agent_mcp_auth_binding where id=119302");
        assertThat(lifecycle.apply(admin, Kind.MCP, 119301L, delete, command).status().name()).isEqualTo("DELETED");
    }

    @Test
    void lifecycleDraftLocksOnlyRetainedVersionsVisibleToTheOwningAppAndTenant(
            @Autowired io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentDraftMapper mapper
    ) {
        var owner = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID);
        var shared = MetadataOwner.app(PLATFORM_APP_ID);
        var otherTenant = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_TWO_ID);
        var otherApp = MetadataOwner.app(SECONDARY_APP_ID);
        long id = 119700;
        for (var scope : List.of(shared, owner, otherTenant, otherApp)) {
            capabilities.insert(capability(id, scope, "fixture"));
            capabilities.insertVersion(capabilityVersion(id + 1, scope, id, "fixture", 1));
            id += 10;
        }
        definitions.insert(definition(119741L, owner, "draft", "Draft"));
        var release = release(119742L, owner, 119741L, 1, "candidate", HEX, List.of(), List.of());
        transactionTemplate.executeWithoutResult(status -> {
            releases.insert(release);
            assertThat(mapper.lockParent(owner.appId(), owner.tenantId(), 119741L)).isTrue();
            assertThat(mapper.lockRetainedRelease(owner.appId(), owner.tenantId(), 119741L, release.id())).isTrue();
            assertThat(mapper.lockRetainedCapabilities(owner.appId(), owner.tenantId(),
                    List.of(119731L, 119721L, 119711L, 119701L))).containsExactly(119701L, 119711L);
            assertThat(mapper.lockRetainedCapabilities(shared.appId(), null, List.of(119701L, 119711L)))
                    .containsExactly(119701L);
        });
    }

    @Test
    void lifecycleAdmissionLocksExactReleaseDuringStagedCleanupAndInstallationWithdrawal() {
        var owner = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID);
        definitions.insert(definition(119601L, owner, "admission", "Admission"));
        var staged = release(119602L, owner, 119601L, 1, "preview", HEX, List.of(), List.of());
        var active = release(119603L, owner, 119601L, 2, "published", HEX, List.of(), List.of());
        transactionTemplate.executeWithoutResult(status -> {
            releases.insert(staged);
            publishFixture(releases, active);
        });
        var observer = new TransactionTemplate(transactionManager);
        observer.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        String available = """
                select id from agent_release where app_id=? and tenant_id=? and definition_id=?
                 order by id for update skip locked
                """;
        java.util.function.Supplier<List<Long>> withdrawable = () -> observer.execute(status ->
                jdbcTemplate.queryForList(available, Long.class, owner.appId(), owner.tenantId(), 119601L));
        transactionTemplate.executeWithoutResult(status -> {
            skillReleases.lockRunDependencies(owner, staged.id());
            assertThat(withdrawable.get()).containsExactly(active.id());
            skillReleases.lockRunDependencies(owner, active.id());
            assertThat(withdrawable.get()).isEmpty();
        });
        assertThat(withdrawable.get()).containsExactly(staged.id(), active.id());
    }

    @Test
    void lifecycleLocksTheExactReleaseAndRechecksAliasesAfterTheOtherTransactionCommits() throws Exception {
        var scope = MetadataScope.TENANT;
        var owner = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID);
        var admin = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, true, "agent:definition:read", null);
        definitions.insert(definition(119401L, owner, "concurrent", "Concurrent"));
        var active = release(119402L, owner, 119401L, 1, "release", HEX, List.of(), List.of());
        transactionTemplate.executeWithoutResult(status -> publishFixture(releases, active));
        var action = AgentLifecycle.Action.RETIRE;
        var preview = lifecycle.impact(admin, Kind.DEFINITION, scope, 119401L, active.id(), action, 1, 20);
        assertThat(preview.allowed()).isTrue();
        var command = new AgentLifecycle.Command(scope, active.id(), preview.versionNo(), "retire", "commit");
        var writing = new java.util.concurrent.CountDownLatch(1);
        var complete = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var writer = pool.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                aliases.insert(new AgentAlias(119403L, owner, 119401L, "route", active.id(), AgentAliasStatus.ACTIVE,
                        ACTOR_ID, NOW, null, null, 0));
                writing.countDown();
                try {
                    assertThat(complete.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(error);
                }
            }));
            assertThat(writing.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var request = pool.submit(() -> lifecycle.apply(admin, Kind.DEFINITION, 119401L, action, command));
            try {
                assertThatThrownBy(() -> request.get(200, java.util.concurrent.TimeUnit.MILLISECONDS))
                        .isInstanceOf(java.util.concurrent.TimeoutException.class);
            } finally {
                complete.countDown();
            }
            writer.get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertThatThrownBy(() -> request.get(10, java.util.concurrent.TimeUnit.SECONDS))
                    .cause().extracting("errorCode").isEqualTo("AGENT_LIFECYCLE_IN_USE");
        }
        assertThat(releases.hasActiveReferences(owner, active.id())).isTrue();
        assertThatThrownBy(() -> lifecycle.operation(admin, Kind.DEFINITION, scope, "commit"))
                .extracting("errorCode").isEqualTo("AGENT_LIFECYCLE_OPERATION_NOT_FOUND");
    }

    @Test
    void lifecycleAbandonmentPreservesCapabilityContentAndAnEmptyCapabilityCanBeRemoved() {
        var scope = MetadataScope.TENANT;
        var owner = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID);
        var admin = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, true, "agent:capability:read", null);
        capabilities.insert(capability(119501L, owner, "candidate"));
        capabilities.insert(capability(119502L, owner, "empty"));
        capabilities.insertVersion(capabilityVersion(119503L, owner, 119501L, "candidate", 1, null,
                AgentCapabilityVersionStatus.STAGED));
        var version = new AgentLifecycle.Command(scope, 119503L, 0, "bad candidate", "discard");
        var kind = Kind.CAPABILITY;
        assertThat(lifecycle.apply(admin, kind, 119501L, AgentLifecycle.Action.ABANDON, version).status())
                .isEqualTo(AgentLifecycle.State.ABANDONED);
        var retained = capabilities.findVisibleVersionById(
                io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(owner), 119503L).orElseThrow();
        assertThat(retained.status()).isEqualTo(AgentCapabilityVersionStatus.ABANDONED);
        assertThat(retained.contentHash()).isEqualTo(HEX);
        assertThat(retained.publishedAt()).isNull();
        assertThatThrownBy(() -> jdbcTemplate.update("""
                update agent_capability_version set status='ACTIVE', published_at=now(), version_no=version_no+1
                where app_id=? and tenant_id=? and id=119503
                """, PLATFORM_APP_ID, TENANT_ONE_ID)).hasMessageContaining("lifecycle cannot be rewritten");
        var delete = AgentLifecycle.Action.DELETE;
        var command = new AgentLifecycle.Command(scope, null, 0, "empty", "delete");
        assertThatThrownBy(() -> lifecycle.apply(admin, kind, 119501L, delete, command))
                .extracting("errorCode").isEqualTo("AGENT_LIFECYCLE_IN_USE");
        assertThat(lifecycle.apply(admin, kind, 119502L, delete, command).status()).isEqualTo(AgentLifecycle.State.DELETED);
    }

    @Test
    void directoryPauseFencesNewRoutesAndRunsWithoutRevivingOldSessionsOrReplacingExactBindings() {
        var consumer = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID);
        var scope = io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(consumer);
        var admin = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, true, "agent:definition:read", null);
        var owner = MetadataScope.TENANT;
        definitions.insert(definition(109001L, consumer, "entry", "Published"));
        capabilities.insert(capability(109002L, consumer, "file.parse"));
        var version = capabilityVersion(109003L, consumer, 109002L, "file.parse", 1);
        capabilities.insertVersion(version);
        var agent = release(109004L, consumer, 109001L, 1, "entry", HEX,
                List.of(new AgentReleaseCapabilityBinding(version.id(), version.ref(), AgentCapabilityRiskLevel.READ_ONLY,
                        AgentApprovalMode.NONE)), List.of());
        var alias = new AgentAlias(109005L, consumer, 109001L, "primary", agent.id(), AgentAliasStatus.ACTIVE,
                ACTOR_ID, NOW, null, null, 1L);
        transactionTemplate.executeWithoutResult(status -> {
            publishFixture(releases, agent);
            aliases.insert(alias);
            assertThat(aliases.lockActiveRoute(consumer, alias)).isTrue();
        });
        var entry = directories.list(admin, Kind.ALIAS, owner, null, 20, "Published").items().getFirst();
        assertThat(entry.code()).isEqualTo(alias.code());
        assertThat(entry.releaseId()).isEqualTo(agent.id());
        directories.apply(admin, Kind.ALIAS, alias.id(), Action.DISABLE, new Command(owner, 1, "pause", "pause-alias"));
        transactionTemplate.executeWithoutResult(status -> {
            assertThat(aliases.lockActiveRoute(consumer, alias)).isFalse();
            skillReleases.lockRunDependencies(consumer, agent.id());
        });
        var key = new AgentSessionKey(new AgentRuntimeScope(TENANT_ONE_ID, PLATFORM_APP_ID),
                PrincipalType.SYS_USER, ACTOR_ID, 109007L, agent.id());
        jdbcTemplate.update("""
                insert into agent_scope_session(id, tenant_id, source_app_id, requested_by_type, requested_by_id,
                    thread_id, agent_release_id, fence, created_at, updated_at)
                values(109008, ?, ?, 'SYS_USER', ?, 109007, ?, 1, now(), now())
                """, TENANT_ONE_ID, PLATFORM_APP_ID, ACTOR_ID, agent.id());
        assertThat(sessionSources.directoryUnavailable(key, false)).isFalse();
        assertThat(leases.findContinuationStatus(key).orElseThrow().directoryUnavailable()).isFalse();
        assertThat(io.saasforge.agent.application.runtime.AgentRunHostService.continuationBlockCode(leases, key)).isNull();
        directories.apply(admin, Kind.CAPABILITY, 109002L, Action.DISABLE, new Command(owner, 0, "pause", "pause-tool"));
        assertThat(skillReleases.runDependenciesAvailable(consumer, agent.id())).isFalse();
        assertThat(capabilities.findVisibleVersionByRef(scope, version.ref())).isEmpty();
        assertThat(sessionSources.directoryUnavailable(key, false)).isTrue();
        assertThat(leases.findContinuationStatus(key)).hasValueSatisfying(status -> {
            assertThat(status.directoryUnavailable()).isTrue();
            assertThat(status.invalidated()).isFalse();
        });
        assertThat(directories.impact(admin, Kind.ALIAS, owner, alias.id()).allowed()).isFalse();
        assertThatThrownBy(() -> directories.apply(admin, Kind.ALIAS, alias.id(), Action.ENABLE,
                new Command(owner, 2, "not ready", "resume-alias"))).extracting("errorCode")
                .isEqualTo("AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE");
        directories.apply(admin, Kind.CAPABILITY, 109002L, Action.ENABLE, new Command(owner, 1, "ready", "resume-tool"));
        var replacement = release(109006L, consumer, 109001L, 2, "replacement", HEX,
                agent.capabilityBindings(), List.of());
        transactionTemplate.executeWithoutResult(status -> publishFixture(releases, replacement));
        definitionService.putAlias(admin, new io.saasforge.agent.application.definition.AgentDefinitionCommands.PutAlias(
                owner, alias.definitionId(), alias.code(), replacement.id(), 2L));
        var changed = aliases.findVisibleById(scope, alias.id()).orElseThrow();
        assertThat(changed.status()).isEqualTo(AgentAliasStatus.DISABLED);
        assertThat(changed.updatedBy()).isEqualTo(ACTOR_ID);
        assertThat(changed.releaseId()).isEqualTo(replacement.id());
        directories.apply(admin, Kind.ALIAS, alias.id(), Action.ENABLE, new Command(owner, 3, "ready", "resume-alias"));
        assertThat(skillReleases.runDependenciesAvailable(consumer, agent.id())).isTrue();
        assertThat(capabilities.findVisibleVersionByRef(scope, version.ref())).map(AgentCapabilityVersion::id).contains(version.id());
        assertThat(directories.impact(admin, Kind.CAPABILITY, owner, 109002L).activeAliases()).isEqualTo(1);
        assertThat(leases.findContinuationStatus(key).orElseThrow().directoryUnavailable()).isTrue();
        transactionTemplate.executeWithoutResult(status -> {
            assertThat(sessionSources.directoryUnavailable(key, true)).isTrue();
            assertThat(io.saasforge.agent.application.runtime.AgentRunHostService.continuationBlockCode(leases, key))
                    .isEqualTo("AGENT_SESSION_SOURCE_UNAVAILABLE");
        });
        directories.apply(admin, Kind.DEFINITION, 109001L, Action.DISABLE, new Command(owner, 0, "pause", "pause-agent"));
        assertThat(directories.impact(admin, Kind.DEFINITION, owner, 109001L).allowed()).isTrue();
        assertThat(skillReleases.runDependenciesAvailable(consumer, agent.id())).isFalse();
        assertThat(aliases.findVisibleById(scope, alias.id())).map(AgentAlias::releaseId).contains(replacement.id());
    }

    @Test
    void retiringAnIndirectSkillStopsRunAdmissionAndSourceRevalidationWithoutRewritingAnyBinding() {
        var owner = MetadataOwner.app(PLATFORM_APP_ID);
        var consumer = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID);
        var admin = historyCaller(PLATFORM_APP_ID, TENANT_ONE_ID, true, "agent:skill:security-retire", null);
        skillDefinitions.insert(skillDefinition(107001L, owner, "leaf", "Leaf", 1));
        skillDefinitions.insert(skillDefinition(107002L, consumer, "parent", "Parent", 1));
        definitions.insert(definition(107003L, consumer, "caller", "Caller"));
        var leaf = skillRelease(107004L, owner, 107001L, 1, AgentSkillReleaseStatus.ACTIVE, HEX);
        var parent = AgentSkillRelease.stage(107005L, consumer, 107002L, 1, leaf.content(),
                List.of(new io.saasforge.agent.core.skill.AgentSkillDependency(leaf.id(), new AgentSkillRef("leaf", 1))),
                List.of(), "parent", HEX, PrincipalType.SYS_USER, ACTOR_ID, NOW);
        var agent = release(107006L, consumer, 107003L, 1, "caller", HEX, List.of(),
                List.of(new AgentReleaseSkillBinding(parent.id(), new AgentSkillRef("parent", 1), parent.contentHash())));
        transactionTemplate.executeWithoutResult(status -> {
            skillReleases.insert(leaf);
            skillReleases.insert(parent);
            assertThat(skillReleases.updateStatusIfVersionMatches(
                    parent.activate(PrincipalType.SYS_USER, ACTOR_ID, NOW.plusSeconds(1)), parent.versionNo())).isTrue();
            publishFixture(releases, agent);
        });
        var validator = new AgentMetadataSourceValidator(releases, capabilities, skillReleases);
        var session = new AgentSessionKey(new AgentRuntimeScope(TENANT_ONE_ID, PLATFORM_APP_ID),
                PrincipalType.SYS_USER, ACTOR_ID, 107007L, agent.id());
        var loaded = releases.findVisibleById(
                io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(consumer), agent.id()).orElseThrow();
        var source = new AgentSourceReference("AGENT_RELEASE", agent.id(),
                AgentMetadataSourceValidator.releaseVersion(loaded), NOW.plusSeconds(3600));
        validator.requireAccessible(admin, session, source);
        assertThat(skillReleases.runDependenciesAvailable(consumer, agent.id())).isTrue();
        transactionTemplate.executeWithoutResult(status -> skillReleases.lockRunDependencies(consumer, agent.id()));
        var shared = directories.impact(admin, Kind.SKILL, MetadataScope.APP, leaf.definitionId());
        directories.apply(admin, Kind.SKILL, leaf.definitionId(), Action.DISABLE,
                new Command(MetadataScope.APP, shared.versionNo(), "pause", "pause-leaf"));
        assertThat(skillReleases.runDependenciesAvailable(consumer, agent.id())).isFalse();
        assertThatThrownBy(() -> validator.requireAccessible(admin, session, source))
                .hasMessage("AGENT_SESSION_SOURCE_UNAVAILABLE");
        directories.apply(admin, Kind.SKILL, leaf.definitionId(), Action.ENABLE,
                new Command(MetadataScope.APP, shared.versionNo() + 1, "resume", "resume-leaf"));
        assertThat(skillReleases.runDependenciesAvailable(consumer, agent.id())).isTrue();
        var operation = skillService.securityRetire(admin,
                new io.saasforge.agent.application.skill.AgentSkillCommands.ReleaseAction(
                        io.saasforge.metadata.MetadataScope.APP, leaf.definitionId(), leaf.id(),
                        leaf.versionNo(), "Immediate revocation", "revoke-leaf"));
        var evidence = jdbcTemplate.queryForObject("""
                select impact_snapshot::text from agent_skill_lifecycle_action where id = ? and app_id = ?
                """, String.class, operation.operationId(), PLATFORM_APP_ID);
        assertThat(evidence).contains("parent", "caller", parent.id().toString(), agent.id().toString());
        assertThat(skillReleases.runDependenciesAvailable(consumer, agent.id())).isFalse();
        assertThatThrownBy(() -> validator.requireAccessible(admin, session, source))
                .hasMessage("AGENT_SESSION_SOURCE_UNAVAILABLE");
        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status ->
                skillReleases.lockRunDependencies(consumer, agent.id())))
                .extracting("errorCode").isEqualTo("AGENT_SKILL_DEPENDENCY_NOT_ACTIVE");
        assertThat(jdbcTemplate.queryForObject("select status from agent_skill_release where id=? and app_id=?",
                String.class, parent.id(), PLATFORM_APP_ID)).isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject("select skill_release_id from agent_release_skill where agent_release_id=? and app_id=?",
                Long.class, agent.id(), PLATFORM_APP_ID)).isEqualTo(parent.id());
    }

    @Test
    void releaseSkillBindingsArePersistedAsFrozenSnapshotsAndValidatedByScope() {
        MetadataOwner releaseScope = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID);
        MetadataOwner sharedSkillScope = MetadataOwner.app(PLATFORM_APP_ID);
        definitions.insert(definition(106001L, releaseScope, "release-skill-agent", "Release Skill Agent"));
        skillDefinitions.insert(skillDefinition(
                106002L,
                sharedSkillScope,
                "document-basics",
                "Workflow Basics",
                1
        ));
        AgentSkillRelease sharedSkill = skillRelease(
                106003L,
                sharedSkillScope,
                106002L,
                1,
                AgentSkillReleaseStatus.ACTIVE,
                "b".repeat(64)
        );
        transactionTemplate.executeWithoutResult(status -> skillReleases.insert(sharedSkill));
        skillDefinitions.insert(skillDefinition(
                106004L,
                MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_TWO_ID),
                "tenant-two-skill",
                "Tenant Two Skill",
                1
        ));
        AgentSkillRelease tenantTwoSkill = skillRelease(
                106005L,
                MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_TWO_ID),
                106004L,
                1,
                AgentSkillReleaseStatus.ACTIVE,
                "c".repeat(64)
        );
        transactionTemplate.executeWithoutResult(status -> skillReleases.insert(tenantTwoSkill));
        AgentReleaseNumberAllocation allocation = definitions
                .advanceReleaseSequence(releaseScope, 106001L, 0L, 0, NOW)
                .orElseThrow();
        AgentRelease release = release(
                106011L,
                releaseScope,
                106001L,
                allocation.releaseNo(),
                "release-skill-idem",
                "d".repeat(64),
                List.of(),
                List.of(new AgentReleaseSkillBinding(
                        sharedSkill.id(),
                        new AgentSkillRef("document-basics", 1),
                        sharedSkill.contentHash()
                ))
        );

        transactionTemplate.executeWithoutResult(status -> publishFixture(releases, release));
        AgentRelease stored = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(releaseScope), 106011L).orElseThrow();

        assertThat(skillReleases.hasBlockingReferences(sharedSkillScope, sharedSkill.definitionId(), sharedSkill.id())).isTrue();
        assertThat(skillReleases.activeVersionReferences(sharedSkillScope, sharedSkill.id()))
                .singleElement().satisfies(ref -> {
                    assertThat(ref.resourceType()).isEqualTo("AGENT_RELEASE");
                    assertThat(ref.resourceCode()).isEqualTo("release-skill-agent");
                    assertThat(ref.tenantId()).isEqualTo(TENANT_ONE_ID);
                    assertThat(ref.versionId()).isEqualTo(stored.id());
                });
        assertThat(skillReleases.hasOtherBlockingReferences(sharedSkillScope, sharedSkill.id())).isFalse();
        var runtime = new AgentRuntimeScope(TENANT_ONE_ID, PLATFORM_APP_ID);
        var identity = new AgentRunIdentitySnapshot(PLATFORM_APP_ID, "platform", "Platform", 1L,
                TENANT_ONE_ID, PrincipalType.SYS_USER, ACTOR_ID, AuthenticationMethod.BEARER,
                8001L, "trace-run-skill", HEX, HEX, HEX, HEX);
        var run = AgentRun.queue(930101L, runtime, 930102L, stored.id(), 930103L, 930104L,
                "run-skill", HEX, identity, NOW, NOW.plusSeconds(600));
        transactionTemplate.executeWithoutResult(status -> {
            skillReleases.lockRunDependencies(releaseScope, stored.id());
            runs.insert(run);
        });
        assertThat(skillReleases.hasOtherBlockingReferences(sharedSkillScope, sharedSkill.id())).isTrue();
        assertThat(skillReleases.hasOtherBlockingReferences(MetadataOwner.app(SECONDARY_APP_ID), sharedSkill.id())).isFalse();
        var waiting = run.start(NOW.plusSeconds(1)).waitForApproval(NOW.plusSeconds(2));
        assertThat(runs.updateIfVersionMatches(waiting, run.versionNo())).isTrue();
        assertThat(skillReleases.hasOtherBlockingReferences(sharedSkillScope, sharedSkill.id())).isTrue();
        assertThat(runs.updateIfVersionMatches(waiting.expire(NOW.plusSeconds(601)), waiting.versionNo())).isTrue();
        assertThat(skillReleases.hasOtherBlockingReferences(sharedSkillScope, sharedSkill.id())).isFalse();
        assertThat(skillReleases.activeVersionReferences(MetadataOwner.app(SECONDARY_APP_ID), sharedSkill.id())).isEmpty();
        assertThat(stored.capabilityBindings()).isEmpty();
        assertThat(stored.skillBindings()).containsExactly(new AgentReleaseSkillBinding(
                sharedSkill.id(),
                new AgentSkillRef("document-basics", 1),
                sharedSkill.contentHash()
        ));
        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                update agent_release_skill
                set skill_content_hash = ?
                where agent_release_id = ?
                """,
                "e".repeat(64),
                106011L
        ))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Agent release native dependencies are immutable");
        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                insert into agent_release_skill (
                    id, app_id, tenant_id, agent_release_id, skill_release_id,
                    skill_code, skill_release_no, skill_content_hash, sort_no,
                    created_at, updated_at
                ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now())
                """,
                106012L,
                PLATFORM_APP_ID,
                TENANT_ONE_ID,
                106011L,
                tenantTwoSkill.id(),
                "tenant-two-skill",
                1,
                tenantTwoSkill.contentHash(),
                1
        ))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Agent release dependency requires its exact staged native owner");
    }

    @Test
    void policyRetirementUsesExactScopeAndVersionCompareAndSet() {
        MetadataOwner scope = MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID);
        AgentPolicy active = policy(
                105001L,
                scope,
                AgentPolicyTarget.forTenant(),
                AgentPolicyStatus.ACTIVE,
                ACTOR_ID,
                NOW.plusSeconds(10)
        );

        policies.insert(active);
        assertThat(policies.updateStatusIfVersionMatches(active, 0L)).isFalse();
        assertThat(policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(PLATFORM_APP_ID, TENANT_ONE_ID)),
                AgentPolicyScope.TENANT,
                null,
                "runtime-limit"
        ))
                .map(AgentPolicy::id)
                .contains(105001L);
        assertThat(policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(SECONDARY_APP_ID, TENANT_ONE_ID)),
                AgentPolicyScope.TENANT,
                null,
                "runtime-limit"
        )).isEmpty();
        var retired = active.retire(ACTOR_ID + 1, NOW.plusSeconds(20));
        var sibling = policy(active.id(), MetadataOwner.tenant(SECONDARY_APP_ID, TENANT_ONE_ID),
                active.target(), AgentPolicyStatus.ACTIVE, ACTOR_ID, active.activatedAt());
        assertThat(policies.updateStatusIfVersionMatches(sibling.retire(ACTOR_ID, NOW.plusSeconds(15)), 0)).isFalse();
        assertThat(policies.updateStatusIfVersionMatches(retired, 0)).isTrue();
        assertThat(policies.updateStatusIfVersionMatches(retired, 0)).isFalse();
        assertThat(policies.findExactHistory(scope, active.target(), active.policyCode(), active.id()).orElseThrow()
                .retiredBy()).isEqualTo(ACTOR_ID + 1);
        assertThat(jdbcTemplate.queryForObject("""
                select pg_get_constraintdef(oid) from pg_constraint
                 where conrelid='agent_policy'::regclass and conname='ck_agent_policy_status'
                """, String.class)).contains("ACTIVE", "RETIRED").doesNotContain("STAGED");
    }

    @ParameterizedTest
    @ValueSource(longs = {1L, 990002L})
    void tenantDraftCanBindSameAppSharedCapabilitiesAndSkills(long appId) {
        MetadataOwner tenant = MetadataOwner.tenant(appId, TENANT_ONE_ID);
        MetadataOwner shared = MetadataOwner.app(appId);
        insertDraftFixture(800001L, tenant);
        insertStudioResources(801000L, shared);
        insertStudioResources(802000L, tenant);

        for (long resourceId : List.of(801000L, 802000L)) {
            insertDraftCapability(resourceId, tenant, 800001L, resourceId + 1L);
            insertDraftSkill(resourceId, tenant, 800001L, resourceId + 3L);
        }

        assertThat(jdbcTemplate.queryForList(
                "select capability_version_id from agent_draft_capability where draft_id = 800001 order by sort_no",
                Long.class)).containsExactly(801001L, 802001L);
        assertThat(jdbcTemplate.queryForList(
                "select skill_release_id from agent_draft_skill where draft_id = 800001 order by sort_no",
                Long.class)).containsExactly(801003L, 802003L);
    }

    @ParameterizedTest
    @ValueSource(longs = {1L, 990002L})
    void draftBindingsRejectOtherTenantsSharedDraftEscalationAndForgedChildScopes(long appId) {
        MetadataOwner tenant = MetadataOwner.tenant(appId, TENANT_ONE_ID);
        MetadataOwner otherTenant = MetadataOwner.tenant(appId, TENANT_TWO_ID);
        MetadataOwner shared = MetadataOwner.app(appId);
        insertDraftFixture(800001L, tenant);
        insertDraftFixture(800002L, shared);
        insertStudioResources(801000L, otherTenant);
        insertStudioResources(802000L, tenant);

        assertThatThrownBy(() -> insertDraftCapability(810001L, tenant, 800001L, 801001L))
                .hasStackTraceContaining("agent draft capability scope mismatch");
        assertThatThrownBy(() -> insertDraftSkill(810002L, tenant, 800001L, 801003L))
                .hasStackTraceContaining("agent draft skill scope mismatch");
        assertThatThrownBy(() -> insertDraftCapability(810003L, shared, 800002L, 802001L))
                .hasStackTraceContaining("agent draft capability scope mismatch");
        assertThatThrownBy(() -> insertDraftSkill(810004L, shared, 800002L, 802003L))
                .hasStackTraceContaining("agent draft skill scope mismatch");
        assertThatThrownBy(() -> insertDraftCapability(810005L, shared, 800001L, 802001L))
                .hasStackTraceContaining("agent draft child scope mismatch");
        assertThatThrownBy(() -> insertDraftSkill(810006L, shared, 800001L, 802003L))
                .hasStackTraceContaining("agent draft child scope mismatch");

        MetadataOwner otherApp = MetadataOwner.app(appId == 1L ? SECONDARY_APP_ID : PLATFORM_APP_ID);
        insertStudioResources(803000L, otherApp);
        assertThatThrownBy(() -> insertDraftCapability(810007L, tenant, 800001L, 803001L))
                .hasStackTraceContaining("agent draft capability scope mismatch");
        assertThatThrownBy(() -> insertDraftSkill(810008L, tenant, 800001L, 803003L))
                .hasStackTraceContaining("agent draft skill scope mismatch");
        assertThat(jdbcTemplate.queryForObject("select count(*) from agent_draft_capability", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("select count(*) from agent_draft_skill", Integer.class)).isZero();
    }

    private void insertDraftFixture(long id, MetadataOwner scope) {
        definitions.insert(definition(id, scope, "studio-" + id, "Studio Scope Test"));
        jdbcTemplate.update("""
                insert into agent_draft (
                    id, app_id, tenant_id, definition_id, content_payload, content_digest, safe_summary,
                    created_by, updated_by, created_at, updated_at, version_no
                ) values (?, ?, ?, ?, '{}', repeat('a', 64), '{}'::jsonb, ?, ?, now(), now(), 0)
                """, id, scope.appId(), scope.tenantId(), id, ACTOR_ID, ACTOR_ID);
    }

    private void insertStudioResources(long id, MetadataOwner scope) {
        capabilities.insert(capability(id, scope, "studio-tool-" + id));
        capabilities.insertVersion(capabilityVersion(id + 1L, scope, id, "studio-tool-" + id, 1));
        skillDefinitions.insert(skillDefinition(id + 2L, scope, "studio-skill-" + id, "Studio Skill", 1));
        transactionTemplate.executeWithoutResult(status -> skillReleases.insert(skillRelease(
                id + 3L, scope, id + 2L, 1, AgentSkillReleaseStatus.ACTIVE, HEX)));
    }

    private void insertDraftCapability(long id, MetadataOwner scope, long draftId, long capabilityId) {
        jdbcTemplate.update("""
                insert into agent_draft_capability (id, app_id, tenant_id, draft_id, capability_version_id, sort_no)
                values (?, ?, ?, ?, ?, ?)
                """, id, scope.appId(), scope.tenantId(), draftId, capabilityId, id);
    }

    private void insertDraftSkill(long id, MetadataOwner scope, long draftId, long skillId) {
        jdbcTemplate.update("""
                insert into agent_draft_skill (id, app_id, tenant_id, draft_id, skill_release_id, sort_no)
                values (?, ?, ?, ?, ?, ?)
                """, id, scope.appId(), scope.tenantId(), draftId, skillId, id);
    }

    private static AgentDefinition definition(Long id, MetadataOwner scope, String code, String name) {
        return new AgentDefinition(
                id,
                scope,
                code,
                name,
                null,
                AgentDefinitionStatus.ACTIVE,
                0,
                ACTOR_ID,
                NOW,
                null,
                NOW,
                0L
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
        return capabilityVersion(id, scope, capabilityId, capabilityCode, capabilityVersion, null);
    }

    private static AgentCapabilityVersion capabilityVersion(Long id, MetadataOwner scope, Long capabilityId,
            String capabilityCode, int capabilityVersion, Long compensationId) {
        return capabilityVersion(id, scope, capabilityId, capabilityCode, capabilityVersion, compensationId,
                AgentCapabilityVersionStatus.ACTIVE);
    }

    private static AgentCapabilityVersion capabilityVersion(Long id, MetadataOwner scope, Long capabilityId,
            String capabilityCode, int capabilityVersion, Long compensationId, AgentCapabilityVersionStatus status) {
        return new AgentCapabilityVersion(
                id,
                scope,
                capabilityId,
                AgentCapabilityRef.of(capabilityCode, capabilityVersion),
                AgentCapabilityKind.TOOL,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                status,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                AgentDataClassification.INTERNAL,
                Set.of("file:read"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("admin-web"),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                AgentCapabilityIdempotencyMode.IDEMPOTENT,
                OBJECT_MAPPER.createObjectNode().put("maxAttempts", 1),
                OBJECT_MAPPER.createObjectNode().put("unit", "TOOL_CALL"),
                1_000L,
                1_024L,
                1_024L,
                compensationId,
                HEX,
                ACTOR_ID,
                status == AgentCapabilityVersionStatus.STAGED ? null : NOW,
                null,
                null,
                NOW,
                NOW,
                0L
        );
    }

    private static AgentRelease release(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo,
            String idempotencyKey,
            String requestHash
    ) {
        return release(
                id,
                scope,
                definitionId,
                releaseNo,
                idempotencyKey,
                requestHash,
                List.of(new AgentReleaseCapabilityBinding(
                        104003L,
                        AgentCapabilityRef.of("file.parse", 1),
                        AgentCapabilityRiskLevel.READ_ONLY,
                        AgentApprovalMode.NONE
                )),
                List.of()
        );
    }

    private static AgentRelease release(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo,
            String idempotencyKey,
            String requestHash,
            List<AgentReleaseCapabilityBinding> capabilityBindings,
            List<AgentReleaseSkillBinding> skillBindings
    ) {
        return AgentRelease.stage(id, scope, definitionId, releaseNo, releaseContent(), capabilityBindings,
                skillBindings, idempotencyKey, requestHash, ACTOR_ID, NOW);
    }

    private static void publishFixture(io.saasforge.agent.port.metadata.AgentReleaseRepository releases,
            AgentRelease release) {
        releases.insert(release);
        var current = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(release.scope()), release.id()).orElseThrow();
        if (current.status() == io.saasforge.agent.core.definition.AgentReleaseStatus.STAGED) {
            assertThat(releases.updateStatusIfVersionMatches(current.activate(ACTOR_ID, NOW.plusSeconds(1)),
                    current.versionNo())).isTrue();
        }
    }

    private static AgentSkillDefinition skillDefinition(
            Long id,
            MetadataOwner scope,
            String code,
            String name,
            int lastReleaseNo
    ) {
        return new AgentSkillDefinition(
                id,
                scope,
                code,
                name,
                null,
                AgentSkillDefinitionStatus.ACTIVE,
                lastReleaseNo,
                PrincipalType.SYS_USER,
                ACTOR_ID,
                NOW,
                null,
                null,
                NOW,
                0L
        );
    }

    private static AgentSkillRelease skillRelease(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo,
            AgentSkillReleaseStatus status,
            String contentHash
    ) {
        return AgentSkillRelease.rehydrate(
                id,
                scope,
                definitionId,
                releaseNo,
                status,
                new AgentSkillContent(
                        "Use platform workflow validation checks.",
                        OBJECT_MAPPER.createArrayNode(),
                        OBJECT_MAPPER.createObjectNode()
                ),
                List.of(),
                List.of(),
                "skill-idem-" + id,
                HEX,
                contentHash,
                PrincipalType.SYS_USER,
                ACTOR_ID,
                NOW,
                status == AgentSkillReleaseStatus.STAGED ? null : PrincipalType.SYS_USER,
                status == AgentSkillReleaseStatus.STAGED ? null : ACTOR_ID,
                status == AgentSkillReleaseStatus.STAGED ? null : NOW.plusSeconds(1),
                status == AgentSkillReleaseStatus.RETIRED ? PrincipalType.SYS_USER : null,
                status == AgentSkillReleaseStatus.RETIRED ? ACTOR_ID : null,
                status == AgentSkillReleaseStatus.RETIRED ? NOW.plusSeconds(2) : null,
                status == AgentSkillReleaseStatus.STAGED ? 0L : 1L
        );
    }

    private static AgentReleaseContent releaseContent() {
        return new AgentReleaseContent(
                AgentExecutionMode.AGENT_LOOP,
                "gpt-5.6-agent",
                Set.of(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                "You are a workflow assistant.",
                AgentDataClassification.INTERNAL,
                AgentDataClassification.INTERNAL,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                new AgentRetentionPolicy(
                        Duration.ofDays(7),
                        Duration.ofDays(3),
                        Duration.ofDays(3),
                        Duration.ofDays(1)
                ),
                new AgentTimingPolicy(Duration.ofMinutes(2)),
                Set.of("admin-web"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                6,
                12,
                1,
                Duration.ofMinutes(5).toMillis(),
                64_000L,
                8_000L,
                512_000L,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        );
    }

    private static AgentPolicy policy(
            Long id,
            MetadataOwner scope,
            AgentPolicyTarget target,
            AgentPolicyStatus status,
            Long activatedBy,
            Instant activatedAt
    ) {
        return new AgentPolicy(
                id,
                scope,
                target,
                "runtime-limit",
                1,
                new AgentPolicyContent(
                        true,
                        6,
                        12,
                        1,
                        Duration.ofMinutes(5).toMillis(),
                        64_000L,
                        8_000L,
                        512_000L,
                        AgentCapabilityRiskLevel.READ_ONLY,
                        AgentApprovalMode.NONE
                ),
                "d".repeat(64),
                status,
                ACTOR_ID,
                NOW,
                activatedBy,
                activatedAt,
                null,
                null,
                0L
        );
    }
}
