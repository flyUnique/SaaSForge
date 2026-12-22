package io.saasforge.agent.application.definition;

import io.saasforge.agent.core.scope.AgentMetadataLookup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseNumberAllocation;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.definition.AgentReleaseValidator;
import io.saasforge.agent.core.idempotency.AgentIdempotencyConflictException;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.core.skill.AgentSkillDependency;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

class AgentDefinitionServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Long APP_ID = 22L;
    private static final Long TENANT_ID = 11L;
    private static final Long ADMIN_TENANT_ID = 1L;
    private static final Long ACTOR_ID = 501L;
    private static final Instant NOW = Instant.parse("2026-08-27T05:30:00Z");
    private static final String HASH = "a".repeat(64);
    private static final AgentCapabilityRef TODO_REF = AgentCapabilityRef.of("platform.todo.list-own-open", 1);
    private static final AgentSkillRef KNOWLEDGE_SUPPORT_SKILL_REF = new AgentSkillRef("document-basics", 1);
    private static final AgentSkillRef HK_FILING_SKILL_REF = new AgentSkillRef("hk-filing-checklist", 1);

    @Test
    void duplicateCodeConflictsWithinTheExactOwnerBeforeAllocatingAnotherDefinition() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        AgentDefinitionService service = service(definitions, new InMemoryReleases(), new InMemoryAliases(),
                new InMemoryCapabilities(), resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(), new SequentialIds(1001L));
        var caller = sysUser(false, "ORGANIZATION");
        var command = new AgentDefinitionCommands.CreateDefinition(
                io.saasforge.metadata.MetadataScope.TENANT, "support", "Support", null);
        service.create(caller, command);

        assertThatThrownBy(() -> service.create(caller, command))
                .isInstanceOfSatisfying(ApplicationException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo("AGENT_DEFINITION_CODE_CONFLICT"));
        assertThat(definitions.rows).hasSize(1);
    }

    @Test
    void createTenantDefinitionDerivesRowScopeFromTrustedContext() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        AgentDefinitionService service = service(definitions, new InMemoryReleases(), new InMemoryAliases(),
                new InMemoryCapabilities(), resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(), new SequentialIds(1001L));

        AgentDefinitionViews.DefinitionDetail detail = service.create(sysUser(false, "ORGANIZATION"),
                new AgentDefinitionCommands.CreateDefinition(
                        io.saasforge.metadata.MetadataScope.TENANT,
                        "support",
                        "Support Agent",
                        "Tenant support"
                ));

        AgentDefinition stored = definitions.rows.get(1001L);
        assertThat(detail.definition().definitionId()).isEqualTo(1001L);
        assertThat(stored.scope()).isEqualTo(MetadataOwner.tenant(APP_ID, TENANT_ID));
        assertThat(stored.createdBy()).isEqualTo(ACTOR_ID);
        assertThat(stored.createdAt()).isEqualTo(NOW);
    }

    @Test
    void metadataMutationsPreserveStoredAuthorAndPublicationState() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        InMemoryReleases releases = new InMemoryReleases();
        InMemoryAliases aliases = new InMemoryAliases();

        AgentDefinitionService service = service(
                definitions,
                releases,
                aliases,
                new InMemoryCapabilities(),
                resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(),
                new SequentialIds(1001L, 3001L, 5001L));
        SecurityContext context = sysUser(true, "ADMIN").withSessionId(9001L);

        AgentDefinitionViews.DefinitionDetail definition = service.create(context,
                new AgentDefinitionCommands.CreateDefinition(
                        io.saasforge.metadata.MetadataScope.APP,
                        "support",
                        "Support Agent",
                        "Tenant support"
                ));
        AgentDefinitionViews.ReleaseDetail release = service.createRelease(context, releaseCommand(
                io.saasforge.metadata.MetadataScope.APP,
                definition.definition().definitionId(),
                "release-key-1",
                "Answer safely",
                Set.of()
        ));
        service.publish(context, new AgentDefinitionCommands.PublishRelease(
                io.saasforge.metadata.MetadataScope.APP,
                definition.definition().definitionId(),
                release.releaseId(),
                0L
        ));
        service.putAlias(context, new AgentDefinitionCommands.PutAlias(
                io.saasforge.metadata.MetadataScope.APP,
                definition.definition().definitionId(),
                "prod",
                release.releaseId(),
                0L
        ));

        assertThat(definitions.rows).hasSize(1);
        assertThat(definitions.rows.get(1001L).createdBy()).isEqualTo(ACTOR_ID);
        assertThat(releases.rows.get(release.releaseId()).status()).isEqualTo(AgentReleaseStatus.ACTIVE);
        assertThat(releases.rows.get(release.releaseId()).publishedBy()).isEqualTo(ACTOR_ID);
        assertThat(aliases.rows.values()).singleElement().satisfies(alias -> {
            assertThat(alias.releaseId()).isEqualTo(release.releaseId());
            assertThat(alias.createdBy()).isEqualTo(ACTOR_ID);
        });
    }

    @Test
    void appSharedDefinitionMutationRequiresSuperAdminOnAdminTenant() {
        AgentDefinitionService service = service(new InMemoryDefinitions(), new InMemoryReleases(), new InMemoryAliases(),
                new InMemoryCapabilities(), resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(), new SequentialIds(1001L));

        AgentDefinitionCommands.CreateDefinition command = new AgentDefinitionCommands.CreateDefinition(
                io.saasforge.metadata.MetadataScope.APP,
                "shared",
                "Shared Agent",
                null
        );

        assertThatThrownBy(() -> service.create(sysUser(false, "ADMIN"), command))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_PLATFORM_ADMIN_REQUIRED");
        assertThatThrownBy(() -> service.create(sysUser(true, "ORGANIZATION"), command))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_PLATFORM_ADMIN_REQUIRED");
    }

    @Test
    void createFinalOnlyReleaseValidatesProfileCapabilitiesAndIsIdempotentWithoutExecutors() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        InMemoryReleases releases = new InMemoryReleases();
        MetadataOwner scope = MetadataOwner.app(APP_ID);
        definitions.rows.put(2001L, definition(2001L, scope, "support", 0, 0L));
        AgentDefinitionService service = service(definitions, releases, new InMemoryAliases(), new InMemoryCapabilities(),
                resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(), new SequentialIds(3001L, 3999L));

        AgentDefinitionCommands.CreateRelease command = releaseCommand(
                io.saasforge.metadata.MetadataScope.APP,
                2001L,
                "release-key-1",
                "Answer safely",
                Set.of()
        );

        AgentDefinitionViews.ReleaseDetail first = service.createRelease(sysUser(true, "ADMIN"), command);
        var parent = definitions.rows.get(2001L);
        definitions.rows.put(2001L, new AgentDefinition(parent.id(), parent.scope(), parent.code(), parent.name(),
                parent.description(), io.saasforge.agent.core.definition.AgentDefinitionStatus.DISABLED,
                parent.lastReleaseNo(), parent.createdBy(), parent.createdAt(), ACTOR_ID, NOW, parent.versionNo() + 1));
        AgentDefinitionViews.ReleaseDetail replay = service.createRelease(sysUser(true, "ADMIN"), command);
        assertThatThrownBy(() -> service.createRelease(sysUser(true, "ADMIN"), releaseCommand(
                io.saasforge.metadata.MetadataScope.APP, 2001L, "new-request", "Answer safely", Set.of())))
                .extracting("errorCode").isEqualTo("AGENT_DEFINITION_NOT_ACTIVE");

        assertThat(first.releaseId()).isEqualTo(3001L);
        assertThat(replay.releaseId()).isEqualTo(3001L);
        assertThat(first.releaseNo()).isEqualTo(1);
        assertThat(releases.rows).hasSize(1);
        assertThat(releases.rows.get(3001L).capabilityBindings()).isEmpty();
        assertThat(releases.rows.get(3001L).content().requiredProviderCapabilities())
                .containsExactly("MULTI_MESSAGE", "NATIVE_TOOL_CALLING", "STRUCTURED_OUTPUT");
        assertThat(first.content().systemInstructionPresent()).isTrue();
        assertThat(first.content().systemInstructionDigest()).hasSize(64);
        assertThat(first.toString()).doesNotContain("Answer safely");
        assertThat(definitions.rows.get(2001L).lastReleaseNo()).isEqualTo(1);
    }

    @Test
    void duplicateReleaseKeyWithDifferentCoreContentConflictsBeforeSequenceAllocation() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        InMemoryReleases releases = new InMemoryReleases();
        MetadataOwner scope = MetadataOwner.app(APP_ID);
        definitions.rows.put(2001L, definition(2001L, scope, "support", 0, 0L));
        AgentDefinitionService service = service(definitions, releases, new InMemoryAliases(), new InMemoryCapabilities(),
                resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(), new SequentialIds(3001L, 3002L));

        service.createRelease(sysUser(true, "ADMIN"), releaseCommand(
                io.saasforge.metadata.MetadataScope.APP,
                2001L,
                "release-key-1",
                "Answer safely",
                Set.of()
        ));

        assertThatThrownBy(() -> service.createRelease(sysUser(true, "ADMIN"), releaseCommand(
                io.saasforge.metadata.MetadataScope.APP,
                2001L,
                "release-key-1",
                "Different instruction",
                Set.of()
        )))
                .isInstanceOf(AgentIdempotencyConflictException.class);
        assertThat(definitions.rows.get(2001L).lastReleaseNo()).isEqualTo(1);
        assertThat(releases.rows).hasSize(1);
    }

    @Test
    void releaseWithToolBindingRequiresPublishedVisibleCapabilityAndMatchingExecutor() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        InMemoryReleases releases = new InMemoryReleases();
        InMemoryCapabilities capabilities = new InMemoryCapabilities();
        MetadataOwner scope = MetadataOwner.app(APP_ID);
        definitions.rows.put(2001L, definition(2001L, scope, "support", 0, 0L));
        capabilities.rows.put(4001L, capabilityVersion(4001L, scope, TODO_REF, AgentCapabilityExecutionTarget.LOCAL_TRUSTED));
        AgentDefinitionService service = service(definitions, releases, new InMemoryAliases(), capabilities,
                resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(new ExactExecutor(AgentCapabilityExecutionTarget.MCP, TODO_REF)),
                new SequentialIds(3001L));

        assertThatThrownBy(() -> service.createRelease(sysUser(true, "ADMIN"), releaseCommand(
                io.saasforge.metadata.MetadataScope.APP,
                2001L,
                "tool-release-key",
                "Use tools carefully",
                Set.of(TODO_REF)
        )))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_CAPABILITY_EXECUTOR_UNAVAILABLE");
        assertThat(releases.rows).isEmpty();
        assertThat(definitions.rows.get(2001L).lastReleaseNo()).isZero();
    }

    @Test
    void appSharedReleaseBindsOnlyAppSharedCapabilityVersion() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        InMemoryReleases releases = new InMemoryReleases();
        InMemoryCapabilities capabilities = new InMemoryCapabilities();
        MetadataOwner appScope = MetadataOwner.app(APP_ID);
        definitions.rows.put(2001L, definition(2001L, appScope, "support", 0, 0L));
        capabilities.rows.put(4001L, capabilityVersion(
                4001L,
                appScope,
                TODO_REF,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED
        ));
        capabilities.rows.put(4002L, capabilityVersion(
                4002L,
                MetadataOwner.tenant(APP_ID, ADMIN_TENANT_ID),
                TODO_REF,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED
        ));
        AgentDefinitionService service = service(definitions, releases, new InMemoryAliases(), capabilities,
                resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(new ExactExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED, TODO_REF)),
                new SequentialIds(3001L));

        AgentDefinitionViews.ReleaseDetail release = service.createRelease(sysUser(true, "ADMIN"), releaseCommand(
                io.saasforge.metadata.MetadataScope.APP,
                2001L,
                "app-tool-release-key",
                "Use app shared tools carefully",
                Set.of(TODO_REF)
        ));

        assertThat(release.capabilityBindings())
                .extracting(AgentDefinitionViews.CapabilityBindingView::capabilityVersionId)
                .containsExactly(4001L);
        assertThat(releases.rows.get(3001L).scope()).isEqualTo(appScope);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"1000,false", "1001,false", "64,true", "65,true"})
    void createReleaseEnforcesTheSameUniqueCountAndDepthLimits(int count, boolean chain) {
        var definitions = new InMemoryDefinitions();
        var releases = new InMemoryReleases();
        var skills = new InMemorySkillReleases();
        var scope = MetadataOwner.tenant(APP_ID, TENANT_ID);
        definitions.rows.put(2001L, definition(2001L, scope, "bounded", 0, 0L));
        for (long id = count; id >= 1; id--) {
            List<AgentSkillDependency> dependencies;
            if (chain) {
                dependencies = id == count ? List.of() : List.of(
                        new AgentSkillDependency(id + 1, new AgentSkillRef("bounded" + (id + 1), 1)));
            } else {
                dependencies = id != 1 ? List.of() : java.util.stream.LongStream.rangeClosed(2, count)
                        .mapToObj(child -> new AgentSkillDependency(child, new AgentSkillRef("bounded" + child, 1)))
                        .toList();
            }
            var ref = new AgentSkillRef("bounded" + id, 1);
            skills.put(ref.skillCode(), skillRelease(id, scope, id + 10000, ref,
                    AgentSkillReleaseStatus.ACTIVE, HASH, dependencies));
        }
        var service = service(definitions, releases, new InMemoryAliases(), new InMemoryCapabilities(), skills,
                resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(), new SequentialIds(3001L));
        var command = releaseCommand(io.saasforge.metadata.MetadataScope.TENANT, 2001L,
                "bounded", "Use bounded skills", Set.of(), Set.of(new AgentSkillRef("bounded1", 1)));
        if (count > (chain ? 64 : 1000)) {
            assertThatThrownBy(() -> service.createRelease(sysUser(false, "ORGANIZATION"), command))
                    .isInstanceOfSatisfying(ApplicationException.class,
                            exception -> assertThat(exception.errorCode()).isEqualTo("AGENT_SKILL_DEPENDENCY_LIMIT"));
            assertThat(releases.rows).isEmpty();
            assertThat(definitions.rows.get(2001L).lastReleaseNo()).isZero();
        } else {
            assertThat(service.createRelease(sysUser(false, "ORGANIZATION"), command).releaseId())
                    .isEqualTo(3001L);
        }
    }

    @Test
    void createReleaseFreezesVisibleActiveSkillBindingsWithoutGrantingToolAuthority() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        InMemoryReleases releases = new InMemoryReleases();
        InMemorySkillReleases skillReleases = new InMemorySkillReleases();
        MetadataOwner tenantScope = MetadataOwner.tenant(APP_ID, TENANT_ID);
        MetadataOwner appScope = MetadataOwner.app(APP_ID);
        definitions.rows.put(2001L, definition(2001L, tenantScope, "support", 0, 0L));
        skillReleases.put("document-basics", skillRelease(
                7001L,
                appScope,
                6001L,
                KNOWLEDGE_SUPPORT_SKILL_REF,
                AgentSkillReleaseStatus.ACTIVE,
                "b".repeat(64)
        ));
        AgentDefinitionService service = service(definitions, releases, new InMemoryAliases(), new InMemoryCapabilities(),
                skillReleases, resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(), new SequentialIds(3001L));

        AgentDefinitionViews.ReleaseDetail detail = service.createRelease(sysUser(false, "ORGANIZATION"), releaseCommand(
                io.saasforge.metadata.MetadataScope.TENANT,
                2001L,
                "skill-release-key",
                "Apply declared skills, but do not grant extra tools.",
                Set.of(),
                Set.of(KNOWLEDGE_SUPPORT_SKILL_REF)
        ));

        assertThat(detail.capabilityBindings()).isEmpty();
        assertThat(detail.skillBindings())
                .containsExactly(new AgentDefinitionViews.SkillBindingView(
                        7001L,
                        "document-basics",
                        1,
                        "b".repeat(64)
                ));
        assertThat(releases.rows.get(3001L).skillBindings())
                .containsExactly(new AgentReleaseSkillBinding(
                        7001L,
                        KNOWLEDGE_SUPPORT_SKILL_REF,
                        "b".repeat(64)
                ));
        assertThat(definitions.rows.get(2001L).lastReleaseNo()).isEqualTo(1);
    }

    @Test
    void createReleaseRejectsInactiveOrInvisibleSkillBindingsBeforeSequenceAllocation() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        InMemoryReleases releases = new InMemoryReleases();
        InMemorySkillReleases skillReleases = new InMemorySkillReleases();
        MetadataOwner tenantScope = MetadataOwner.tenant(APP_ID, TENANT_ID);
        definitions.rows.put(2001L, definition(2001L, tenantScope, "support", 0, 0L));
        AgentSkillRef retiredRef = new AgentSkillRef("retired-skill", 1);
        skillReleases.put("retired-skill", skillRelease(
                7002L,
                tenantScope,
                6002L,
                retiredRef,
                AgentSkillReleaseStatus.RETIRED,
                "c".repeat(64)
        ));
        AgentSkillRef tenantTwoRef = new AgentSkillRef("tenant-two-skill", 1);
        skillReleases.put("tenant-two-skill", skillRelease(
                7003L,
                MetadataOwner.tenant(APP_ID, 9090L),
                6003L,
                tenantTwoRef,
                AgentSkillReleaseStatus.ACTIVE,
                "d".repeat(64)
        ));
        AgentDefinitionService service = service(definitions, releases, new InMemoryAliases(), new InMemoryCapabilities(),
                skillReleases, resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(), new SequentialIds(3001L, 3002L));

        assertThatThrownBy(() -> service.createRelease(sysUser(false, "ORGANIZATION"), releaseCommand(
                io.saasforge.metadata.MetadataScope.TENANT,
                2001L,
                "retired-skill-release-key",
                "Use retired skill",
                Set.of(),
                Set.of(retiredRef)
        )))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_SKILL_NOT_ACTIVE");
        assertThatThrownBy(() -> service.createRelease(sysUser(false, "ORGANIZATION"), releaseCommand(
                io.saasforge.metadata.MetadataScope.TENANT,
                2001L,
                "invisible-skill-release-key",
                "Use invisible skill",
                Set.of(),
                Set.of(tenantTwoRef)
        )))
                .isInstanceOf(AgentMetadataNotFoundException.class);
        assertThat(definitions.rows.get(2001L).lastReleaseNo()).isZero();
        assertThat(releases.rows).isEmpty();
    }

    @Test
    void createReleaseRejectsRecursiveSkillDependencyCyclesBeforeSequenceAllocation() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        InMemoryReleases releases = new InMemoryReleases();
        InMemorySkillReleases skillReleases = new InMemorySkillReleases();
        MetadataOwner tenantScope = MetadataOwner.tenant(APP_ID, TENANT_ID);
        definitions.rows.put(2001L, definition(2001L, tenantScope, "support", 0, 0L));
        skillReleases.put("document-basics", skillRelease(
                7001L,
                tenantScope,
                6001L,
                KNOWLEDGE_SUPPORT_SKILL_REF,
                AgentSkillReleaseStatus.ACTIVE,
                "b".repeat(64),
                List.of(new AgentSkillDependency(7002L, HK_FILING_SKILL_REF))
        ));
        skillReleases.put("hk-filing-checklist", skillRelease(
                7002L,
                tenantScope,
                6002L,
                HK_FILING_SKILL_REF,
                AgentSkillReleaseStatus.ACTIVE,
                "c".repeat(64),
                List.of(new AgentSkillDependency(7001L, KNOWLEDGE_SUPPORT_SKILL_REF))
        ));
        AgentDefinitionService service = service(definitions, releases, new InMemoryAliases(), new InMemoryCapabilities(),
                skillReleases, resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(), new SequentialIds(3001L));

        assertThatThrownBy(() -> service.createRelease(sysUser(false, "ORGANIZATION"), releaseCommand(
                io.saasforge.metadata.MetadataScope.TENANT,
                2001L,
                "cyclic-skill-release-key",
                "Apply declared skills.",
                Set.of(),
                Set.of(KNOWLEDGE_SUPPORT_SKILL_REF)
        )))
                .isInstanceOf(ApplicationException.class)
                .isInstanceOfSatisfying(ApplicationException.class, exception -> {
                    assertThat(exception.errorCode()).isEqualTo("AGENT_SKILL_DEPENDENCY_CYCLE");
                    assertThat(exception.errorType()).isEqualTo(io.saasforge.error.ErrorType.BAD_REQUEST);
                });
        assertThat(definitions.rows.get(2001L).lastReleaseNo()).isZero();
        assertThat(releases.rows).isEmpty();
    }

    @Test
    void createReleaseRejectsInactiveRecursiveSkillDependenciesBeforeSequenceAllocation() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        InMemoryReleases releases = new InMemoryReleases();
        InMemorySkillReleases skillReleases = new InMemorySkillReleases();
        MetadataOwner tenantScope = MetadataOwner.tenant(APP_ID, TENANT_ID);
        definitions.rows.put(2001L, definition(2001L, tenantScope, "support", 0, 0L));
        skillReleases.put("document-basics", skillRelease(
                7001L,
                tenantScope,
                6001L,
                KNOWLEDGE_SUPPORT_SKILL_REF,
                AgentSkillReleaseStatus.ACTIVE,
                "b".repeat(64),
                List.of(new AgentSkillDependency(7002L, HK_FILING_SKILL_REF))
        ));
        skillReleases.put("hk-filing-checklist", skillRelease(
                7002L,
                tenantScope,
                6002L,
                HK_FILING_SKILL_REF,
                AgentSkillReleaseStatus.RETIRED,
                "c".repeat(64)
        ));
        AgentDefinitionService service = service(definitions, releases, new InMemoryAliases(), new InMemoryCapabilities(),
                skillReleases, resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(), new SequentialIds(3001L));

        assertThatThrownBy(() -> service.createRelease(sysUser(false, "ORGANIZATION"), releaseCommand(
                io.saasforge.metadata.MetadataScope.TENANT,
                2001L,
                "inactive-nested-skill-release-key",
                "Apply declared skills.",
                Set.of(),
                Set.of(KNOWLEDGE_SUPPORT_SKILL_REF)
        )))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_SKILL_NOT_ACTIVE");
        assertThat(definitions.rows.get(2001L).lastReleaseNo()).isZero();
        assertThat(releases.rows).isEmpty();
    }

    @Test
    void listsDefinitionsWithoutAiRuntimeResolver() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        AgentDefinitionService service = queryOnlyService(definitions);

        service.create(sysUser(false, "ORGANIZATION"), new AgentDefinitionCommands.CreateDefinition(
                io.saasforge.metadata.MetadataScope.TENANT,
                "support",
                "Support Agent",
                "Tenant support"
        ));

        AgentDefinitionViews.DefinitionPage page = service.list(sysUser(false, "ORGANIZATION"), 20, 0L);

        assertThat(page.items()).extracting(AgentDefinitionViews.DefinitionSummary::code).containsExactly("support");
    }

    @Test
    void refusesReleaseWritesWhenAiRuntimeIsUnavailable() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        AgentDefinitionService service = queryOnlyService(definitions);
        service.create(sysUser(true, "ADMIN"), new AgentDefinitionCommands.CreateDefinition(
                io.saasforge.metadata.MetadataScope.APP,
                "support",
                "Support Agent",
                "Tenant support"
        ));

        assertThatThrownBy(() -> service.createRelease(sysUser(true, "ADMIN"), releaseCommand(
                io.saasforge.metadata.MetadataScope.APP,
                1001L,
                "release-key",
                "Answer safely",
                Set.of()
        )))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AI_FEATURE_UNAVAILABLE");
        assertThat(definitions.rows.get(1001L).lastReleaseNo()).isZero();
    }

    @Test
    void createReleaseRejectsProfilesMissingNativeProviderCapabilities() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        MetadataOwner scope = MetadataOwner.app(APP_ID);
        definitions.rows.put(2001L, definition(2001L, scope, "support", 0, 0L));
        AgentDefinitionService service = service(definitions, new InMemoryReleases(), new InMemoryAliases(),
                new InMemoryCapabilities(), resolver(AiProviderCapability.MULTI_MESSAGE),
                List.of(), new SequentialIds(3001L));

        assertThatThrownBy(() -> service.createRelease(sysUser(true, "ADMIN"), releaseCommand(
                io.saasforge.metadata.MetadataScope.APP,
                2001L,
                "release-key",
                "Answer safely",
                Set.of()
        )))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_MODEL_PROFILE_UNSUPPORTED");
    }

    @Test
    void publishingRechecksFrozenCapabilityIdentityAfterStaging() {
        var definitions = new InMemoryDefinitions();
        var releases = new InMemoryReleases();
        var capabilities = new InMemoryCapabilities();
        var scope = MetadataOwner.app(APP_ID);
        definitions.rows.put(2001L, definition(2001L, scope, "support", 0, 0L));
        capabilities.rows.put(4001L, capabilityVersion(4001L, scope, TODO_REF, AgentCapabilityExecutionTarget.LOCAL_TRUSTED));
        var service = service(definitions, releases, new InMemoryAliases(), capabilities,
                resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(new ExactExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED, TODO_REF)), new SequentialIds(3001L));
        service.createRelease(sysUser(true, "ADMIN"), releaseCommand(io.saasforge.metadata.MetadataScope.APP,
                2001L, "publish-recheck", "Use tools safely", Set.of(TODO_REF)));
        capabilities.rows.remove(4001L);
        // A same-code replacement must not repair an immutable release's missing version binding.
        capabilities.rows.put(4002L, capabilityVersion(4002L, scope, TODO_REF, AgentCapabilityExecutionTarget.LOCAL_TRUSTED));
        assertThatThrownBy(() -> service.publish(sysUser(true, "ADMIN"), new AgentDefinitionCommands.PublishRelease(
                io.saasforge.metadata.MetadataScope.APP, 2001L, 3001L, 0L)))
                .isInstanceOf(AgentMetadataNotFoundException.class);
        assertThat(releases.rows.get(3001L).status()).isEqualTo(AgentReleaseStatus.STAGED);
    }

    @Test
    void publishingRechecksExecutorAvailabilityAfterStaging() {
        var definitions = new InMemoryDefinitions();
        var releases = new InMemoryReleases();
        var capabilities = new InMemoryCapabilities();
        var scope = MetadataOwner.app(APP_ID);
        definitions.rows.put(2001L, definition(2001L, scope, "support", 0, 0L));
        capabilities.rows.put(4001L, capabilityVersion(4001L, scope, TODO_REF, AgentCapabilityExecutionTarget.LOCAL_TRUSTED));
        var resolver = resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT);
        var staging = service(definitions, releases, new InMemoryAliases(), capabilities, resolver,
                List.of(new ExactExecutor(AgentCapabilityExecutionTarget.LOCAL_TRUSTED, TODO_REF)), new SequentialIds(3001L));
        staging.createRelease(sysUser(true, "ADMIN"), releaseCommand(io.saasforge.metadata.MetadataScope.APP,
                2001L, "publish-recheck", "Use tools safely", Set.of(TODO_REF)));
        var publishing = service(definitions, releases, new InMemoryAliases(), capabilities, resolver,
                List.of(), new SequentialIds(5001L));
        assertThatThrownBy(() -> publishing.publish(sysUser(true, "ADMIN"), new AgentDefinitionCommands.PublishRelease(
                io.saasforge.metadata.MetadataScope.APP, 2001L, 3001L, 0L)))
                .isInstanceOf(ApplicationException.class).extracting("errorCode")
                .isEqualTo("AGENT_CAPABILITY_EXECUTOR_UNAVAILABLE");
        assertThat(releases.rows.get(3001L).status()).isEqualTo(AgentReleaseStatus.STAGED);
    }

    @Test
    void publishingRechecksRetiredSkillAfterStaging() {
        var definitions = new InMemoryDefinitions();
        var releases = new InMemoryReleases();
        var skills = new InMemorySkillReleases();
        var scope = MetadataOwner.app(APP_ID);
        definitions.rows.put(2001L, definition(2001L, scope, "support", 0, 0L));
        skills.put(KNOWLEDGE_SUPPORT_SKILL_REF.skillCode(), skillRelease(7001L, scope, 6001L,
                KNOWLEDGE_SUPPORT_SKILL_REF, AgentSkillReleaseStatus.ACTIVE, HASH));
        var service = service(definitions, releases, new InMemoryAliases(), new InMemoryCapabilities(), skills,
                resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT), List.of(),
                new SequentialIds(3001L));
        service.createRelease(sysUser(true, "ADMIN"), releaseCommand(io.saasforge.metadata.MetadataScope.APP,
                2001L, "publish-skill-recheck", "Use skills safely", Set.of(), Set.of(KNOWLEDGE_SUPPORT_SKILL_REF)));
        skills.put(KNOWLEDGE_SUPPORT_SKILL_REF.skillCode(), skillRelease(7001L, scope, 6001L,
                KNOWLEDGE_SUPPORT_SKILL_REF, AgentSkillReleaseStatus.RETIRED, HASH));
        assertThatThrownBy(() -> service.publish(sysUser(true, "ADMIN"), new AgentDefinitionCommands.PublishRelease(
                io.saasforge.metadata.MetadataScope.APP, 2001L, 3001L, 0L)))
                .isInstanceOf(ApplicationException.class).extracting("errorCode").isEqualTo("AGENT_SKILL_NOT_ACTIVE");
        assertThat(releases.rows.get(3001L).status()).isEqualTo(AgentReleaseStatus.STAGED);
    }

    @Test
    void publishAndAliasRequireActiveExactReleaseAndUseCasVersion() {
        InMemoryDefinitions definitions = new InMemoryDefinitions();
        InMemoryReleases releases = new InMemoryReleases();
        InMemoryAliases aliases = new InMemoryAliases();
        MetadataOwner scope = MetadataOwner.app(APP_ID);
        definitions.rows.put(2001L, definition(2001L, scope, "support", 1, 1L));
        AgentRelease staged = release(3001L, scope, 2001L, 1, AgentReleaseStatus.STAGED, 0L);
        releases.rows.put(3001L, staged);
        AgentDefinitionService service = service(definitions, releases, aliases, new InMemoryCapabilities(),
                resolver(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                List.of(), new SequentialIds(5001L));

        AgentDefinitionViews.ReleaseDetail published = service.publish(sysUser(true, "ADMIN"),
                new AgentDefinitionCommands.PublishRelease(
                        io.saasforge.metadata.MetadataScope.APP,
                        2001L,
                        3001L,
                        0L
                ));
        AgentDefinitionViews.AliasView alias = service.putAlias(sysUser(true, "ADMIN"),
                new AgentDefinitionCommands.PutAlias(
                        io.saasforge.metadata.MetadataScope.APP,
                        2001L,
                        "prod",
                        3001L,
                        0L
                ));

        assertThat(published.status()).isEqualTo(AgentReleaseStatus.ACTIVE);
        assertThat(published.versionNo()).isEqualTo(1L);
        assertThat(alias.aliasId()).isEqualTo(5001L);
        assertThat(alias.releaseId()).isEqualTo(3001L);
        assertThat(alias.versionNo()).isEqualTo(1L);

        assertThatThrownBy(() -> service.putAlias(sysUser(true, "ADMIN"),
                new AgentDefinitionCommands.PutAlias(
                        io.saasforge.metadata.MetadataScope.APP,
                        2001L,
                        "prod",
                        3001L,
                        0L
                )))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_METADATA_VERSION_CONFLICT");
    }

    private static AgentDefinitionService queryOnlyService(InMemoryDefinitions definitions) {
        return new AgentDefinitionService(
                definitions,
                new InMemoryReleases(),
                new InMemoryAliases(),
                new InMemoryCapabilities(),
                new InMemorySkillReleases(),
                null,
                null,
                List.of(),
                new InlineTransactions(),
                new SequentialIds(1001L),
                Clock.fixed(NOW, ZoneOffset.UTC), org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class));
    }

    private static AgentDefinitionService service(
            InMemoryDefinitions definitions,
            InMemoryReleases releases,
            InMemoryAliases aliases,
            InMemoryCapabilities capabilities,
            AgentModelProfileCompatibilityPort resolver,
            List<CapabilityExecutor> executors,
            Supplier<Long> ids
    ) {
        return new AgentDefinitionService(
                definitions,
                releases,
                aliases,
                capabilities,
                new InMemorySkillReleases(),
                new AgentReleaseValidator(platformHardPolicy(), new AiInvocationRetentionPolicy(Duration.ofHours(1))),
                resolver,
                executors,
                new InlineTransactions(),
                ids,
                Clock.fixed(NOW, ZoneOffset.UTC), org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class));
    }

    private static AgentDefinitionService service(
            InMemoryDefinitions definitions,
            InMemoryReleases releases,
            InMemoryAliases aliases,
            InMemoryCapabilities capabilities,
            InMemorySkillReleases skillReleases,
            AgentModelProfileCompatibilityPort resolver,
            List<CapabilityExecutor> executors,
            Supplier<Long> ids
    ) {
        return new AgentDefinitionService(definitions, releases, aliases, capabilities, skillReleases,
                new AgentReleaseValidator(platformHardPolicy(), new AiInvocationRetentionPolicy(Duration.ofHours(1))),
                resolver, executors, new InlineTransactions(), ids, Clock.fixed(NOW, ZoneOffset.UTC),
                org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class));
    }

    private static PlatformHardPolicy platformHardPolicy() {
        return new PlatformHardPolicy(
                true,
                8,
                16,
                3,
                Duration.ofMinutes(10).toMillis(),
                128_000L,
                16_000L,
                1_048_576L,
                new AgentRetentionPolicy(Duration.ofDays(30), Duration.ofDays(30), Duration.ofDays(30), Duration.ofDays(30)),
                new AgentTimingPolicy(Duration.ofMinutes(15)),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        );
    }

    private static AgentDefinitionCommands.CreateRelease releaseCommand(
            io.saasforge.metadata.MetadataScope scope,
            Long definitionId,
            String idempotencyKey,
            String systemInstruction,
            Set<AgentCapabilityRef> capabilityRefs
    ) {
        return releaseCommand(scope, definitionId, idempotencyKey, systemInstruction, capabilityRefs, Set.of());
    }

    private static AgentDefinitionCommands.CreateRelease releaseCommand(
            io.saasforge.metadata.MetadataScope scope,
            Long definitionId,
            String idempotencyKey,
            String systemInstruction,
            Set<AgentCapabilityRef> capabilityRefs,
            Set<AgentSkillRef> skillRefs
    ) {
        return new AgentDefinitionCommands.CreateRelease(
                scope,
                definitionId,
                systemInstruction,
                "planner-safe",
                AgentDataClassification.CONFIDENTIAL,
                AgentDataClassification.INTERNAL,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                new AgentRetentionPolicy(Duration.ofDays(7), Duration.ofDays(7), Duration.ofDays(7), Duration.ofDays(7)),
                new AgentTimingPolicy(Duration.ofMinutes(5)),
                capabilityRefs,
                skillRefs,
                Set.of("agent-runtime"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                4,
                8,
                1,
                Duration.ofMinutes(5).toMillis(),
                16_000L,
                2_000L,
                65_536L,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                idempotencyKey
        );
    }

    private static AgentDefinition definition(
            Long id,
            MetadataOwner scope,
            String code,
            int lastReleaseNo,
            long versionNo
    ) {
        return new AgentDefinition(
                id,
                scope,
                code,
                "Support Agent",
                null,
                io.saasforge.agent.core.definition.AgentDefinitionStatus.ACTIVE,
                lastReleaseNo,
                ACTOR_ID,
                NOW,
                null,
                null,
                versionNo
        );
    }

    private static AgentSkillRelease skillRelease(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            AgentSkillRef ref,
            AgentSkillReleaseStatus status,
            String contentHash
    ) {
        return skillRelease(id, scope, definitionId, ref, status, contentHash, List.of());
    }

    private static AgentSkillRelease skillRelease(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            AgentSkillRef ref,
            AgentSkillReleaseStatus status,
            String contentHash,
            List<AgentSkillDependency> skillDependencies
    ) {
        return AgentSkillRelease.rehydrate(
                id,
                scope,
                definitionId,
                ref.releaseNo(),
                status,
                new AgentSkillContent(
                        "Use platform workflow validation checks.",
                        OBJECT_MAPPER.createArrayNode(),
                        OBJECT_MAPPER.createObjectNode()
                ),
                skillDependencies,
                List.of(),
                "skill-idem-" + id,
                HASH,
                contentHash,
                PrincipalType.SYS_USER,
                ACTOR_ID,
                NOW.minus(Duration.ofMinutes(2)),
                status == AgentSkillReleaseStatus.STAGED ? null : PrincipalType.SYS_USER,
                status == AgentSkillReleaseStatus.STAGED ? null : ACTOR_ID,
                status == AgentSkillReleaseStatus.STAGED ? null : NOW.minus(Duration.ofMinutes(1)),
                status == AgentSkillReleaseStatus.RETIRED ? PrincipalType.SYS_USER : null,
                status == AgentSkillReleaseStatus.RETIRED ? ACTOR_ID : null,
                status == AgentSkillReleaseStatus.RETIRED ? NOW : null,
                status == AgentSkillReleaseStatus.STAGED ? 0L : 1L
        );
    }

    private static AgentRelease release(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo,
            AgentReleaseStatus status,
            long versionNo
    ) {
        AgentReleaseContent content = new AgentReleaseContent(
                io.saasforge.agent.core.definition.AgentExecutionMode.AGENT_LOOP,
                "planner-safe",
                Set.of(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.STRUCTURED_OUTPUT),
                "Answer safely",
                AgentDataClassification.CONFIDENTIAL,
                AgentDataClassification.INTERNAL,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                new AgentRetentionPolicy(Duration.ofDays(7), Duration.ofDays(7), Duration.ofDays(7), Duration.ofDays(7)),
                new AgentTimingPolicy(Duration.ofMinutes(5)),
                Set.of("agent-runtime"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                4,
                8,
                1,
                Duration.ofMinutes(5).toMillis(),
                16_000L,
                2_000L,
                65_536L,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        );
        return AgentRelease.rehydrate(
                id,
                scope,
                definitionId,
                releaseNo,
                status,
                content,
                List.of(),
                "idem-" + id,
                HASH,
                HASH,
                ACTOR_ID,
                NOW.minus(Duration.ofMinutes(1)),
                status == AgentReleaseStatus.STAGED ? null : ACTOR_ID,
                status == AgentReleaseStatus.STAGED ? null : NOW,
                null,
                null,
                versionNo
        );
    }

    private static AgentCapabilityVersion capabilityVersion(
            Long id,
            MetadataOwner scope,
            AgentCapabilityRef ref,
            AgentCapabilityExecutionTarget executionTarget
    ) {
        return new AgentCapabilityVersion(
                id,
                scope,
                4000L,
                ref,
                AgentCapabilityKind.TOOL,
                executionTarget,
                AgentCapabilityVersionStatus.ACTIVE,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                AgentDataClassification.INTERNAL,
                Set.of("todo:read"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("agent-runtime"),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED,
                OBJECT_MAPPER.createObjectNode(),
                OBJECT_MAPPER.createObjectNode(),
                30_000L,
                4096L,
                4096L,
                null,
                HASH,
                ACTOR_ID,
                NOW,
                null,
                null,
                NOW,
                NOW,
                0L
        );
    }

    private static SecurityContext sysUser(boolean superAdmin, String tenantType) {
        Long tenantId = "ADMIN".equals(tenantType) ? ADMIN_TENANT_ID : TENANT_ID;
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, tenantType, "Tenant " + tenantId, 0L),
                new AppContext(APP_ID, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, ACTOR_ID, "Ada", "INTERNAL"),
                superAdmin ? Set.of(SecurityRoles.SUPER_ADMIN) : Set.of("AGENT_MANAGER"),
                Set.of("agent:definition:manage"),
                List.of(new SecurityDataScope("agent:definition", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-agent-test",
                AuthenticationMethod.BEARER
        ).withSessionId(9001L);
    }

    private static AgentModelProfileCompatibilityPort resolver(AiProviderCapability... capabilities) {
        return (context,code,required) -> {
            var supported=new java.util.HashSet<>(Set.of(capabilities));
            supported.add(AiProviderCapability.NATIVE_TOOL_CALLING);
            if(!supported.containsAll(required)) throw new ApplicationException(
                    io.saasforge.error.ErrorType.BUSINESS,"AGENT_MODEL_PROFILE_UNSUPPORTED","AGENT_MODEL_PROFILE_UNSUPPORTED");
        };
    }

    private static final class SequentialIds implements Supplier<Long> {

        private final Queue<Long> values;

        private SequentialIds(Long... values) {
            this.values = new ArrayDeque<>(List.of(values));
        }

        @Override
        public Long get() {
            Long value = values.poll();
            if (value == null) {
                throw new IllegalStateException("no more ids");
            }
            return value;
        }
    }

    private static final class InlineTransactions implements TransactionOperations {

        @Override
        public <T> T execute(TransactionCallback<T> action) throws TransactionException {
            return action.doInTransaction(new SimpleTransactionStatus());
        }
    }

    private static final class ExactExecutor implements CapabilityExecutor {

        private final AgentCapabilityExecutionTarget target;
        private final AgentCapabilityRef ref;

        private ExactExecutor(AgentCapabilityExecutionTarget target, AgentCapabilityRef ref) {
            this.target = target;
            this.ref = ref;
        }

        @Override
        public AgentCapabilityExecutionTarget executionTarget() {
            return target;
        }

        @Override
        public boolean supports(AgentCapabilityVersion capabilityVersion) {
            return capabilityVersion.executionTarget() == target && ref.equals(capabilityVersion.ref());
        }

        @Override
        public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
            throw new UnsupportedOperationException("not used by management tests");
        }
    }

    private static final class InMemoryDefinitions implements AgentDefinitionRepository {

        private final Map<Long, AgentDefinition> rows = new LinkedHashMap<>();

        @Override
        public void insert(AgentDefinition definition) {
            rows.put(definition.id(), definition);
        }

        @Override
        public Optional<AgentDefinition> findVisibleById(AgentMetadataLookup scope, Long id) {
            return Optional.ofNullable(rows.get(id))
                    .filter(row -> visible(scope, row.scope()));
        }

        @Override
        public Optional<AgentDefinition> findOwnedById(Long appId, Long id) {
            return Optional.ofNullable(rows.get(id)).filter(row -> row.scope().appId().equals(appId));
        }

        @Override
        public Optional<AgentDefinition> findExactById(MetadataOwner owner, Long id) {
            throw new UnsupportedOperationException("Exact native source history is not used by this runtime fixture");
        }

        public Optional<AgentDefinition> findExactByCode(MetadataOwner owner, String code) {
            return findVisibleByCode(AgentMetadataLookup.forOwner(owner), code).filter(row -> row.scope().equals(owner));
        }

        public Optional<AgentDefinition> findVisibleByCode(AgentMetadataLookup scope, String code) {
            return rows.values().stream()
                    .filter(row -> row.code().equals(code))
                    .filter(row -> visible(scope, row.scope()))
                    .sorted(definitionScopePreferred(scope))
                    .findFirst();
        }

        @Override
        public List<AgentDefinition> listVisible(AgentMetadataLookup accessScope, long afterIdExclusive, int limit) {
            return rows.values().stream()
                    .filter(row -> row.id() > afterIdExclusive)
                    .filter(row -> visible(accessScope, row.scope()))
                    .sorted(Comparator.comparing(AgentDefinition::id))
                    .limit(limit)
                    .toList();
        }

        @Override
        public Optional<AgentReleaseNumberAllocation> advanceReleaseSequence(
                MetadataOwner rowScope,
                Long definitionId,
                long expectedVersionNo,
                int expectedLastReleaseNo,
                Instant now
        ) {
            AgentDefinition current = rows.get(definitionId);
            if (current == null
                    || !current.scope().equals(rowScope)
                    || current.versionNo() != expectedVersionNo
                    || current.lastReleaseNo() != expectedLastReleaseNo) {
                return Optional.empty();
            }
            AgentDefinition next = new AgentDefinition(
                    current.id(),
                    current.scope(),
                    current.code(),
                    current.name(),
                    current.description(),
                    current.status(),
                    current.lastReleaseNo() + 1,
                    current.createdBy(),
                    current.createdAt(),
                    current.createdBy(),
                    now,
                    current.versionNo() + 1
            );
            rows.put(definitionId, next);
            return Optional.of(new AgentReleaseNumberAllocation(next.lastReleaseNo(), next.versionNo()));
        }

        @Override
        public boolean updateIfVersionMatches(AgentDefinition next, long expectedVersionNo) {
            AgentDefinition current = rows.get(next.id());
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            rows.put(next.id(), next);
            return true;
        }
    }

    private static final class InMemoryReleases implements AgentReleaseRepository {
        @Override public boolean hasActiveReferences(io.saasforge.metadata.MetadataOwner owner, Long versionId) {
                throw new UnsupportedOperationException("Native reference lookup is not used by this fixture");
            }
            public io.saasforge.metadata.installation.NativePublicationHistory findPublicationHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("Native publication history not used by this fixture"); }
        @Override public void lockExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("Native history lock not used by this fixture"); }

        @Override public java.util.List<io.saasforge.agent.core.definition.AgentRelease> pageExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId, int offset, int limit) { throw new UnsupportedOperationException("History not used by this fixture"); }
        @Override public long countExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("History not used by this fixture"); }
        @Override public java.util.Optional<io.saasforge.agent.core.definition.AgentRelease> findExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId, Long id) { throw new UnsupportedOperationException("History not used by this fixture"); }

        private final Map<Long, AgentRelease> rows = new LinkedHashMap<>();

        @Override
        public void insert(AgentRelease release) {
            findByDefinitionAndIdempotencyKey(release.scope(), release.definitionId(), release.idempotencyKey())
                    .ifPresent(existing -> {
                        if (!existing.requestHash().equals(release.requestHash())) {
                            throw new AgentIdempotencyConflictException(
                                    release.idempotencyKey(),
                                    "different request"
                            );
                        }
                        throw new DuplicateSameRequest();
                    });
            rows.put(release.id(), release);
        }

        @Override
        public Optional<AgentRelease> findVisibleById(AgentMetadataLookup scope, Long id) {
            return Optional.ofNullable(rows.get(id))
                    .filter(row -> visible(scope, row.scope()));
        }

        @Override
        public Optional<AgentRelease> findVisibleByDefinitionAndReleaseNo(
                AgentMetadataLookup scope,
                Long definitionId,
                int releaseNo
        ) {
            return rows.values().stream()
                    .filter(row -> Objects.equals(row.definitionId(), definitionId) && row.releaseNo() == releaseNo)
                    .filter(row -> visible(scope, row.scope()))
                    .findFirst();
        }

        @Override
        public Optional<AgentRelease> findByDefinitionAndIdempotencyKey(
                MetadataOwner scope,
                Long definitionId,
                String idempotencyKey
        ) {
            return rows.values().stream()
                    .filter(row -> Objects.equals(row.definitionId(), definitionId))
                    .filter(row -> row.idempotencyKey().equals(idempotencyKey))
                    .filter(row -> row.scope().equals(scope))
                    .findFirst();
        }

        @Override
        public List<AgentRelease> listVisibleByDefinition(
                AgentMetadataLookup accessScope,
                Long definitionId,
                Integer beforeReleaseNoExclusive,
                int limit
        ) {
            return rows.values().stream()
                    .filter(row -> Objects.equals(row.definitionId(), definitionId))
                    .filter(row -> beforeReleaseNoExclusive == null || row.releaseNo() < beforeReleaseNoExclusive)
                    .filter(row -> visible(accessScope, row.scope()))
                    .sorted(Comparator.comparing(AgentRelease::releaseNo).reversed())
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean updateStatusIfVersionMatches(AgentRelease next, long expectedVersionNo) {
            AgentRelease current = rows.get(next.id());
            if (current == null || current.versionNo() != expectedVersionNo || !current.scope().equals(next.scope())) {
                return false;
            }
            rows.put(next.id(), next);
            return true;
        }

        @Override
        public java.util.Optional<io.saasforge.agent.core.definition.AgentRelease> findByIdForUpdate(io.saasforge.metadata.MetadataOwner scope, Long id) {
                return findVisibleById(AgentMetadataLookup.forOwner(scope), id).filter(row -> row.scope().equals(scope));
            }

        @Override
        public java.util.List<io.saasforge.agent.port.metadata.AgentStagedReleaseCandidate> listStagedBefore(
                    java.time.Instant createdBefore,
                    java.time.Instant afterCreatedAt,
                    long afterReleaseIdExclusive,
                    int limit
            ) {
                return java.util.List.of();
            }
    }

    private static final class InMemoryAliases implements AgentAliasRepository {
        @Override public boolean lockActiveRoute(MetadataOwner consumer, AgentAlias alias) {
            return alias.status() == AgentAliasStatus.ACTIVE && alias.scope().appId().equals(consumer.appId());
        }


        private final Map<Long, AgentAlias> rows = new LinkedHashMap<>();

        @Override
        public void insert(AgentAlias alias) {
            rows.put(alias.id(), alias);
        }

        @Override
        public Optional<AgentAlias> findVisibleById(AgentMetadataLookup scope, Long id) {
            return Optional.ofNullable(rows.get(id))
                    .filter(row -> visible(scope, row.scope()));
        }

        @Override
        public Optional<AgentAlias> findVisibleByCode(AgentMetadataLookup scope, Long definitionId, String code) {
            return rows.values().stream()
                    .filter(row -> Objects.equals(row.definitionId(), definitionId) && row.code().equals(code))
                    .filter(row -> visible(scope, row.scope()))
                    .sorted(aliasScopePreferred(scope))
                    .findFirst();
        }

        @Override
        public List<AgentAlias> listVisibleByDefinition(
                AgentMetadataLookup accessScope,
                Long definitionId,
                long afterIdExclusive,
                int limit
        ) {
            return rows.values().stream()
                    .filter(row -> Objects.equals(row.definitionId(), definitionId))
                    .filter(row -> row.id() > afterIdExclusive)
                    .filter(row -> visible(accessScope, row.scope()))
                    .sorted(Comparator.comparing(AgentAlias::id))
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean compareAndSetRelease(
                MetadataOwner rowScope,
                Long aliasId,
                long expectedVersionNo,
                Long releaseId,
                Long updatedBy,
                Instant now
        ) {
            AgentAlias current = rows.get(aliasId);
            if (current == null || !current.scope().equals(rowScope) || current.versionNo() != expectedVersionNo) {
                return false;
            }
            rows.put(aliasId, new AgentAlias(
                    current.id(),
                    current.scope(),
                    current.definitionId(),
                    current.code(),
                    releaseId,
                    current.status(),
                    current.createdBy(),
                    current.createdAt(),
                    updatedBy,
                    now,
                    current.versionNo() + 1
            ));
            return true;
        }
    }

    private static final class InMemoryCapabilities implements AgentCapabilityRepository {
        @Override public java.util.List<io.saasforge.agent.port.metadata.AgentActiveVersionReference> activeVersionReferences(io.saasforge.metadata.MetadataOwner owner, Long versionId) {
            throw new AssertionError("This fixture does not provide native restoration reference admission");
        }
        @Override public boolean hasActiveReferences(io.saasforge.metadata.MetadataOwner owner, Long versionId) {
                throw new UnsupportedOperationException("Native reference lookup is not used by this fixture");
            }
            public io.saasforge.metadata.installation.NativePublicationHistory findPublicationHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("Native publication history not used by this fixture"); }
        @Override public void lockExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("Native history lock not used by this fixture"); }

        @Override public java.util.List<io.saasforge.agent.core.capability.AgentCapabilityVersion> pageExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId, int offset, int limit) { throw new UnsupportedOperationException("History not used by this fixture"); }
        @Override public long countExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("History not used by this fixture"); }
        @Override public java.util.Optional<io.saasforge.agent.core.capability.AgentCapabilityVersion> findExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId, Long id) { throw new UnsupportedOperationException("History not used by this fixture"); }

        private final Map<Long, AgentCapabilityVersion> rows = new LinkedHashMap<>();

        @Override
        public void insert(AgentCapability capability) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<AgentCapability> findExactById(MetadataOwner owner, Long id) {
            throw new UnsupportedOperationException("Exact native source history is not used by this runtime fixture");
        }

        public Optional<AgentCapability> findExactByCode(MetadataOwner owner, String code) {
            return findVisibleByCode(AgentMetadataLookup.forOwner(owner), code).filter(row -> row.scope().equals(owner));
        }

        public Optional<AgentCapability> findVisibleByCode(AgentMetadataLookup scope, String code) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean updateIfVersionMatches(AgentCapability capability, long expectedVersionNo) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void insertVersion(AgentCapabilityVersion version) {
            rows.put(version.id(), version);
        }

        @Override
        public Optional<AgentCapabilityVersion> findVisibleVersionById(AgentMetadataLookup scope, Long id) {
            return Optional.ofNullable(rows.get(id))
                    .filter(row -> visible(scope, row.scope()));
        }

        @Override
        public Optional<AgentCapabilityVersion> findVisibleVersionByRef(AgentMetadataLookup scope, AgentCapabilityRef ref) {
            return rows.values().stream()
                    .filter(row -> row.ref().equals(ref))
                    .filter(row -> visible(scope, row.scope()))
                    .sorted(capabilityScopePreferred(scope))
                    .findFirst();
        }

        @Override
        public List<AgentCapabilityVersion> findVisibleVersionsByIds(
                AgentMetadataLookup accessScope,
                List<Long> capabilityVersionIds
        ) {
            List<AgentCapabilityVersion> resolved = new ArrayList<>();
            for (Long id : capabilityVersionIds) {
                resolved.add(findVisibleVersionById(accessScope, id).orElseThrow());
            }
            return resolved;
        }

        @Override
        public List<AgentCapabilityVersion> listVisiblePublishedVersions(
                AgentMetadataLookup accessScope,
                long afterIdExclusive,
                int limit
        ) {
            return rows.values().stream()
                    .filter(row -> row.id() > afterIdExclusive)
                    .filter(row -> row.status() == AgentCapabilityVersionStatus.ACTIVE)
                    .filter(row -> visible(accessScope, row.scope()))
                    .sorted(Comparator.comparing(AgentCapabilityVersion::id))
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean updateVersionStatusIfVersionMatches(AgentCapabilityVersion next, long expectedVersionNo) {
            return false;
        }
    }

    private static final class InMemorySkillReleases implements AgentSkillReleaseRepository {
        @Override public void lockPublicationDependencies(MetadataOwner owner, List<Long> capabilityIds, List<Long> skillIds) {
            assertThat(owner.appId()).isPositive();
            assertThat(skillIds.isEmpty() && capabilityIds.isEmpty()).isFalse();
        }
        @Override public boolean runDependenciesAvailable(MetadataOwner owner, Long agentReleaseId) {
            throw new AssertionError("Run revalidation not used");
        }
        @Override public void lockRunDependencies(MetadataOwner owner, Long agentReleaseId) {
            assertThat(agentReleaseId).isPositive();
        }
        @Override public boolean hasOtherBlockingReferences(MetadataOwner owner, Long versionId) {
            throw new AssertionError("Skill retirement not used");
        }
        @Override public java.util.List<io.saasforge.agent.port.metadata.AgentActiveVersionReference> activeVersionReferences(io.saasforge.metadata.MetadataOwner owner, Long versionId) {
            throw new AssertionError("This fixture does not provide native restoration reference admission");
        }
        @Override public boolean hasBlockingReferences(MetadataOwner owner, Long definitionId, Long versionId) {
                throw new UnsupportedOperationException("Native reference lookup is not used by this fixture");
            }
            public io.saasforge.metadata.installation.NativePublicationHistory findPublicationHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("Native publication history not used by this fixture"); }
        @Override public void lockExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("Native history lock not used by this fixture"); }

        @Override public java.util.List<io.saasforge.agent.core.skill.AgentSkillRelease> pageExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId, int offset, int limit) { throw new UnsupportedOperationException("History not used by this fixture"); }
        @Override public long countExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("History not used by this fixture"); }
        @Override public java.util.Optional<io.saasforge.agent.core.skill.AgentSkillRelease> findExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId, Long id) { throw new UnsupportedOperationException("History not used by this fixture"); }

        private final Map<Long, AgentSkillRelease> rows = new LinkedHashMap<>();
        private final Map<Long, String> definitionCodes = new LinkedHashMap<>();

        private void put(String definitionCode, AgentSkillRelease release) {
            rows.put(release.id(), release);
            definitionCodes.put(release.definitionId(), definitionCode);
        }

        @Override
        public void insert(AgentSkillRelease release) {
            put(definitionCodes.getOrDefault(release.definitionId(), "skill-" + release.definitionId()), release);
        }

        @Override
        public Optional<AgentSkillRelease> findVisibleById(AgentMetadataLookup scope, Long releaseId) {
            return Optional.ofNullable(rows.get(releaseId))
                    .filter(row -> visible(scope, row.scope()));
        }

        @Override
        public Optional<AgentSkillRelease> findVisibleByDefinitionAndReleaseNo(
                AgentMetadataLookup scope,
                Long definitionId,
                int releaseNo
        ) {
            return rows.values().stream()
                    .filter(row -> Objects.equals(row.definitionId(), definitionId) && row.releaseNo() == releaseNo)
                    .filter(row -> visible(scope, row.scope()))
                    .sorted(skillReleaseScopePreferred(scope))
                    .findFirst();
        }

        @Override
        public Optional<AgentSkillRelease> findVisibleByDefinitionCodeAndReleaseNo(
                AgentMetadataLookup scope,
                String skillCode,
                int releaseNo
        ) {
            return rows.values().stream()
                    .filter(row -> Objects.equals(definitionCodes.get(row.definitionId()), skillCode))
                    .filter(row -> row.releaseNo() == releaseNo)
                    .filter(row -> visible(scope, row.scope()))
                    .sorted(skillReleaseScopePreferred(scope))
                    .findFirst();
        }

        @Override
        public Optional<AgentSkillRelease> findByDefinitionAndIdempotencyKey(
                MetadataOwner scope,
                Long definitionId,
                String idempotencyKey
        ) {
            return rows.values().stream()
                    .filter(row -> Objects.equals(row.definitionId(), definitionId))
                    .filter(row -> row.idempotencyKey().equals(idempotencyKey))
                    .filter(row -> row.scope().equals(scope))
                    .findFirst();
        }

        @Override
        public List<AgentSkillRelease> listVisibleByDefinition(
                AgentMetadataLookup scope,
                Long definitionId,
                Integer beforeReleaseNoExclusive,
                int limit
        ) {
            return rows.values().stream()
                    .filter(row -> Objects.equals(row.definitionId(), definitionId))
                    .filter(row -> beforeReleaseNoExclusive == null || row.releaseNo() < beforeReleaseNoExclusive)
                    .filter(row -> visible(scope, row.scope()))
                    .sorted(Comparator.comparing(AgentSkillRelease::releaseNo).reversed())
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean updateStatusIfVersionMatches(AgentSkillRelease next, long expectedVersionNo) {
            AgentSkillRelease current = rows.get(next.id());
            if (current == null || current.versionNo() != expectedVersionNo || !current.scope().equals(next.scope())) {
                return false;
            }
            rows.put(next.id(), next);
            return true;
        }
    }

    private static boolean visible(AgentMetadataLookup accessScope, MetadataOwner rowScope) {
        return Objects.equals(accessScope.appId(), rowScope.appId())
                && (Objects.equals(accessScope.tenantId(), rowScope.tenantId())
                || accessScope.tenantId() != null && rowScope.tenantId() == null);
    }

    private static Comparator<AgentDefinition> definitionScopePreferred(AgentMetadataLookup accessScope) {
        return Comparator
                .comparingInt((AgentDefinition value) -> scopePreference(accessScope, value.scope()))
                .thenComparing(AgentDefinition::id);
    }

    private static Comparator<AgentAlias> aliasScopePreferred(AgentMetadataLookup accessScope) {
        return Comparator
                .comparingInt((AgentAlias value) -> scopePreference(accessScope, value.scope()))
                .thenComparing(AgentAlias::id);
    }

    private static Comparator<AgentSkillRelease> skillReleaseScopePreferred(AgentMetadataLookup accessScope) {
        return Comparator
                .comparingInt((AgentSkillRelease value) -> scopePreference(accessScope, value.scope()))
                .thenComparing(AgentSkillRelease::id);
    }

    private static Comparator<AgentCapabilityVersion> capabilityScopePreferred(AgentMetadataLookup accessScope) {
        return Comparator
                .comparingInt((AgentCapabilityVersion value) -> scopePreference(accessScope, value.scope()))
                .thenComparing(AgentCapabilityVersion::id);
    }

    private static int scopePreference(AgentMetadataLookup accessScope, MetadataOwner rowScope) {
        return Objects.equals(accessScope.tenantId(), rowScope.tenantId()) ? 0 : 1;
    }

    private static final class DuplicateSameRequest extends RuntimeException {
    }
}
