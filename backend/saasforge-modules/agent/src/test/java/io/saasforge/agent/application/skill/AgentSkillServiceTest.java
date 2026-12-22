package io.saasforge.agent.application.skill;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.port.metadata.AgentActiveVersionReference;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.agent.core.skill.AgentSkillCatalogEntry;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.skill.AgentSkillDefinitionStatus;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.core.skill.AgentSkillReleaseNumberAllocation;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentSkillServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-27T16:00:00Z");
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @Test
    void skillCatalogReads501SummariesInSixPagesAndChecksPinnedReleasesInOneBatch() {
        var definitions = new InMemorySkillDefinitionRepository();
        for (long id = 1; id <= 501; id++) {
            definitions.catalogRows.add(new AgentSkillCatalogEntry(id, id + 1000, "code-" + id, "name", 1,
                    "hash", io.saasforge.metadata.MetadataScope.APP, true));
        }
        var service = service(definitions, new InMemorySkillReleaseRepository(definitions), new InMemoryCapabilityRepository());
        var ids = new ArrayList<Long>();
        Long cursor = null;
        do {
            var page = service.availableSkills(tenantContext(11L), cursor, null);
            page.items().forEach(row -> ids.add(row.definitionId()));
            cursor = page.nextDefinitionId();
        } while (cursor != null);
        assertThat(ids).hasSize(501).doesNotHaveDuplicates().endsWith(501L);
        assertThat(definitions.catalogReads).isEqualTo(6);
        assertThat(service.boundSkills(tenantContext(11L), List.of(1001L, 1501L)))
                .extracting(AgentSkillCatalogEntry::releaseId).containsExactly(1001L, 1501L);
        assertThat(definitions.catalogReads).isEqualTo(7);
    }

    @Test
    void appCatalogExcludesTenantAndOtherAppDefinitionsAndPaginatesSharedRows() {
        InMemorySkillDefinitionRepository definitions = new InMemorySkillDefinitionRepository();
        definitions.definitions.add(definition(1001L, MetadataOwner.tenant(22L, 11L), "override", 0, 0L));
        definitions.definitions.add(definition(1002L, MetadataOwner.app(22L), "override", 0, 0L));
        definitions.definitions.add(definition(1003L, MetadataOwner.app(23L), "other-app", 0, 0L));
        definitions.definitions.add(definition(1004L, MetadataOwner.app(22L), "second", 0, 0L));
        AgentSkillService service = service(definitions, new InMemorySkillReleaseRepository(definitions),
                new InMemoryCapabilityRepository(), 2001L);

        AgentSkillViews.DefinitionPage first = service.list(tenantContext(11L), io.saasforge.metadata.MetadataScope.APP, 1, null);
        assertThat(first.items()).extracting(AgentSkillViews.DefinitionSummary::definitionId).containsExactly(1002L);
        assertThat(first.nextDefinitionId()).isEqualTo(1002L);
        AgentSkillViews.DefinitionPage second = service.list(tenantContext(11L), io.saasforge.metadata.MetadataScope.APP,
                1, first.nextDefinitionId());
        assertThat(second.items()).extracting(AgentSkillViews.DefinitionSummary::definitionId).containsExactly(1004L);
        assertThat(second.nextDefinitionId()).isNull();
    }

    @Test
    void createListAndGetDeriveTenantScopeAndTypedActorFromSecurityContext() {
        InMemorySkillDefinitionRepository definitions = new InMemorySkillDefinitionRepository();
        InMemorySkillReleaseRepository releases = new InMemorySkillReleaseRepository(definitions);
        AgentSkillService service = service(definitions, releases, new InMemoryCapabilityRepository(), 1001L);

        AgentSkillViews.DefinitionDetail created = service.create(
                tenantContext(11L),
                new AgentSkillCommands.CreateDefinition(
                        io.saasforge.metadata.MetadataScope.TENANT,
                        "tenant-style-guide",
                        "Tenant Style Guide",
                        "Tenant specific writing guide"
                )
        );

        assertThat(created.summary().definitionId()).isEqualTo(1001L);
        assertThat(created.summary().scope()).isEqualTo("TENANT");
        assertThat(created.summary().skillCode()).isEqualTo("tenant-style-guide");
        assertThat(definitions.definitions).singleElement().satisfies(saved -> {
            assertThat(saved.scope()).isEqualTo(MetadataOwner.tenant(22L, 11L));
            assertThat(saved.createdByType()).isEqualTo(PrincipalType.SYS_USER);
            assertThat(saved.createdById()).isEqualTo(501L);
            assertThat(saved.updatedByType()).isNull();
        });

        AgentSkillViews.DefinitionPage page = service.list(tenantContext(11L), 20, null);
        assertThat(page.items()).extracting(AgentSkillViews.DefinitionSummary::skillCode)
                .containsExactly("tenant-style-guide");
        assertThat(service.get(tenantContext(11L), 1001L).summary().skillName())
                .isEqualTo("Tenant Style Guide");
    }

    @Test
    void appScopedDefinitionRequiresPlatformAdministrator() {
        InMemorySkillDefinitionRepository definitions = new InMemorySkillDefinitionRepository();
        InMemorySkillReleaseRepository releases = new InMemorySkillReleaseRepository(definitions);
        AgentSkillService service = service(definitions, releases, new InMemoryCapabilityRepository(), 1001L);

        assertThatThrownBy(() -> service.create(
                tenantContext(11L),
                new AgentSkillCommands.CreateDefinition(
                        io.saasforge.metadata.MetadataScope.APP,
                        "document-basics",
                        "Workflow Basics",
                        "Shared"
                )
        ))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_PLATFORM_ADMIN_REQUIRED");

        AgentSkillViews.DefinitionDetail created = service.create(
                platformContext(),
                new AgentSkillCommands.CreateDefinition(
                        io.saasforge.metadata.MetadataScope.APP,
                        "document-basics",
                        "Workflow Basics",
                        "Shared"
                )
        );

        assertThat(created.summary().scope()).isEqualTo("APP");
        assertThat(definitions.definitions).singleElement()
                .extracting(AgentSkillDefinition::scope)
                .isEqualTo(MetadataOwner.app(22L));
    }

    @Test
    void createReleaseResolvesExactDependenciesAndIsIdempotentWithoutExecutorCheck() {
        InMemorySkillDefinitionRepository definitions = new InMemorySkillDefinitionRepository();
        InMemorySkillReleaseRepository releases = new InMemorySkillReleaseRepository(definitions);
        InMemoryCapabilityRepository capabilities = new InMemoryCapabilityRepository();
        definitions.definitions.add(definition(1001L, MetadataOwner.tenant(22L, 11L), "tenant-style-guide", 1, 0L));
        definitions.definitions.add(definition(1002L, MetadataOwner.app(22L), "document-basics", 2, 0L));
        releases.releases.add(activeRelease(2002L, MetadataOwner.app(22L), 1002L, 2));
        capabilities.versions.add(capabilityVersion(3001L, MetadataOwner.app(22L), "todo.read", 1));
        AgentSkillService service = service(definitions, releases, capabilities, 4001L);

        AgentSkillCommands.CreateRelease command = new AgentSkillCommands.CreateRelease(
                io.saasforge.metadata.MetadataScope.TENANT,
                1001L,
                "Use tenant tone and cite the HK checklist.",
                array(object().put("uri", "doc://tenant/style")),
                object().put("task", "document-support"),
                Set.of(new AgentSkillRef("document-basics", 2)),
                Set.of(new AgentCapabilityRef("todo.read", 1)),
                "release-idem-1"
        );

        AgentSkillViews.ReleaseDetail first = service.createRelease(tenantContext(11L), command);
        capabilities.versions.clear(); // Original exact bindings survive changes in the current directory.
        AgentSkillViews.ReleaseDetail second = service.createRelease(tenantContext(11L), command);

        assertThat(first.releaseId()).isEqualTo(4001L);
        assertThat(second.releaseId()).isEqualTo(4001L);
        assertThat(first.releaseNo()).isEqualTo(2);
        assertThat(first.skillDependencies()).singleElement()
                .extracting(AgentSkillViews.SkillDependencyView::skillReleaseId)
                .isEqualTo(2002L);
        assertThat(first.capabilityDependencies()).singleElement()
                .extracting(AgentSkillViews.CapabilityDependencyView::capabilityVersionId)
                .isEqualTo(3001L);
        assertThat(releases.releases).hasSize(2);
        assertThat(definitions.definitions.stream()
                .filter(definition -> definition.id().equals(1001L))
                .findFirst())
                .get()
                .extracting(AgentSkillDefinition::lastReleaseNo)
                .isEqualTo(2);
    }

    @Test
    void createReleaseRejectsChangedRequestForSameIdempotencyKeyAndInactiveDependencies() {
        InMemorySkillDefinitionRepository definitions = new InMemorySkillDefinitionRepository();
        InMemorySkillReleaseRepository releases = new InMemorySkillReleaseRepository(definitions);
        InMemoryCapabilityRepository capabilities = new InMemoryCapabilityRepository();
        definitions.definitions.add(definition(1001L, MetadataOwner.tenant(22L, 11L), "tenant-style-guide", 0, 0L));
        definitions.definitions.add(definition(1002L, MetadataOwner.tenant(22L, 11L), "draft-skill", 1, 0L));
        releases.releases.add(stagedRelease(2002L, MetadataOwner.tenant(22L, 11L), 1002L, 1));
        capabilities.versions.add(capabilityVersion(
                3001L,
                MetadataOwner.tenant(22L, 11L),
                "todo.read",
                1,
                AgentCapabilityVersionStatus.RETIRED
        ));
        AgentSkillService service = service(definitions, releases, capabilities, 4001L, 4002L);

        AgentSkillCommands.CreateRelease initial = releaseCommand(
                1001L,
                "release-idem-1",
                "First body",
                Set.of(),
                Set.of()
        );
        service.createRelease(tenantContext(11L), initial);

        assertThatThrownBy(() -> service.createRelease(
                tenantContext(11L),
                releaseCommand(1001L, "release-idem-1", "Changed body", Set.of(), Set.of())
        ))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_IDEMPOTENCY_CONFLICT");

        assertThatThrownBy(() -> service.createRelease(
                tenantContext(11L),
                releaseCommand(
                        1001L,
                        "release-idem-2",
                        "Depends on inactive",
                        Set.of(new AgentSkillRef("draft-skill", 1)),
                        Set.of(new AgentCapabilityRef("todo.read", 1))
                )
        ))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_SKILL_DEPENDENCY_NOT_ACTIVE");
    }

    @Test
    void publishRejectsUnavailableExecutorAndRetiredCapabilityWithoutChangingTheStagedVersion() {
        var definitions = new InMemorySkillDefinitionRepository();
        var releases = new InMemorySkillReleaseRepository(definitions);
        var capabilities = new InMemoryCapabilityRepository();
        definitions.definitions.add(definition(1001L, MetadataOwner.tenant(22L, 11L), "guide", 0, 0L));
        capabilities.versions.add(capabilityVersion(3001L, MetadataOwner.app(22L), "todo.read", 1));
        var service = service(definitions, releases, capabilities, 4001L);
        var staged = service.createRelease(tenantContext(11L), releaseCommand(1001L, "release-key", "Guide",
                Set.of(), Set.of(new AgentCapabilityRef("todo.read", 1))));
        var publish = new AgentSkillCommands.PublishRelease(MetadataScope.TENANT,
                staged.definitionId(), staged.releaseId(), staged.versionNo());
        assertThatThrownBy(() -> service.publish(tenantContext(11L), publish))
                .extracting("errorCode").isEqualTo("AGENT_CAPABILITY_EXECUTOR_UNAVAILABLE");
        capabilities.versions.set(0, capabilityVersion(3001L, MetadataOwner.app(22L),
                "todo.read", 1, AgentCapabilityVersionStatus.RETIRED));
        assertThatThrownBy(() -> service.publish(tenantContext(11L), publish))
                .extracting("errorCode").isEqualTo("AGENT_CAPABILITY_NOT_ACTIVE");
        assertThat(releases.lastExpectedVersionNo).isNull();
        assertThat(releases.releases.getFirst().status()).isEqualTo(AgentSkillReleaseStatus.STAGED);
    }

    @Test
    void publishingAndSecurityRetirementAreSeparateAuthorizations() {
        var definitions = new InMemorySkillDefinitionRepository();
        var releases = new InMemorySkillReleaseRepository(definitions);
        var owner = MetadataOwner.tenant(22L, 11L);
        definitions.definitions.add(definition(1001L, owner, "guide", 1, 0L));
        releases.releases.add(activeRelease(2001L, owner, 1001L, 1));
        var service = service(definitions, releases, new InMemoryCapabilityRepository());
        var command = new AgentSkillCommands.ReleaseAction(MetadataScope.TENANT, 1001L, 2001L, 1L, "risk", "op");
        var nonAdmin = tenantContext(11L, "BUSINESS");
        assertThatThrownBy(() -> service.retire(nonAdmin, command))
                .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThatThrownBy(() -> service.operation(nonAdmin, MetadataScope.TENANT, "op"))
                .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThatThrownBy(() -> service.securityRetire(tenantContext(11L), command))
                .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThatThrownBy(() -> service.deleteEmpty(tenantContext(11L),
                new AgentSkillCommands.DeleteEmpty(MetadataScope.TENANT, 1001L, 0L, "not needed", "delete")))
                .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThat(releases.lastExpectedVersionNo).isNull();
        assertThatThrownBy(() -> new AgentSkillCommands.ReleaseAction(
                MetadataScope.TENANT, 1001L, 2001L, 1L, " ", "request")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentSkillCommands.DeleteEmpty(
                MetadataScope.TENANT, 1001L, 1L, "x".repeat(1001), "request")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void inFlightRunAndStaleCasPreventRetirementWithoutAnActiveAgent() {
        var definitions = new InMemorySkillDefinitionRepository();
        var releases = new InMemorySkillReleaseRepository(definitions);
        var owner = MetadataOwner.tenant(22L, 11L);
        definitions.definitions.add(definition(1001L, owner, "guide", 1, 0L));
        releases.releases.add(activeRelease(2001L, owner, 1001L, 1));
        var service = service(definitions, releases, new InMemoryCapabilityRepository());
        releases.executionReference = true;
        assertThatThrownBy(() -> service.retire(tenantContext(11L),
                new AgentSkillCommands.ReleaseAction(MetadataScope.TENANT, 1001L, 2001L, 1L, "retire", "op-1")))
                .extracting("errorCode").isEqualTo("AGENT_SKILL_RELEASE_IN_USE");
        assertThatThrownBy(() -> service.retire(tenantContext(11L),
                new AgentSkillCommands.ReleaseAction(MetadataScope.TENANT, 1001L, 2001L, 0L, "retire", "op-1")))
                .extracting("errorCode").isEqualTo("AGENT_SKILL_RELEASE_VERSION_CONFLICT");
        assertThat(releases.lastExpectedVersionNo).isNull();
    }

    @Test
    void retireRechecksReferencesUnderLockEvenWhenExpectedVersionIsCurrent() {
        var definitions = new InMemorySkillDefinitionRepository();
        var releases = new InMemorySkillReleaseRepository(definitions);
        var owner = MetadataOwner.tenant(22L, 11L);
        definitions.definitions.add(definition(1001L, owner, "guide", 1, 0L));
        releases.releases.add(activeRelease(2001L, owner, 1001L, 1));
        var service = service(definitions, releases, new InMemoryCapabilityRepository());
        var command = new AgentSkillCommands.ReleaseAction(MetadataScope.TENANT, 1001L, 2001L, 1L, "retire", "op-1");

        releases.onLock = () -> releases.references.add(
                new AgentActiveVersionReference("AGENT_RELEASE", 22L, 11L, "private-consumer", 3001L));
        assertThatThrownBy(() -> service.retire(tenantContext(11L), command))
                .isInstanceOf(ApplicationException.class)
                .hasMessageNotContaining("private-consumer")
                .extracting("errorCode").isEqualTo("AGENT_SKILL_RELEASE_IN_USE");
        assertThat(releases.lastExpectedVersionNo).isNull();
        assertThat(releases.releases.getFirst().status()).isEqualTo(AgentSkillReleaseStatus.ACTIVE);
    }

    @Test
    void publishAndRetireUseOptimisticVersionAndServerActor() {
        InMemorySkillDefinitionRepository definitions = new InMemorySkillDefinitionRepository();
        InMemorySkillReleaseRepository releases = new InMemorySkillReleaseRepository(definitions);
        definitions.definitions.add(definition(1001L, MetadataOwner.tenant(22L, 11L), "tenant-style-guide", 1, 0L));
        releases.releases.add(stagedRelease(2001L, MetadataOwner.tenant(22L, 11L), 1001L, 1));
        AgentSkillService service = service(definitions, releases, new InMemoryCapabilityRepository(), 9001L);

        AgentSkillViews.ReleaseDetail active = service.publish(
                tenantContext(11L),
                new AgentSkillCommands.PublishRelease(
                        io.saasforge.metadata.MetadataScope.TENANT,
                        1001L,
                        2001L,
                        0L
                )
        );

        assertThat(active.status()).isEqualTo(AgentSkillReleaseStatus.ACTIVE);
        assertThat(active.publishedById()).isEqualTo(501L);
        assertThat(releases.lastExpectedVersionNo).isEqualTo(0L);

        var retired = service.retire(
                tenantContext(11L),
                new AgentSkillCommands.ReleaseAction(
                        io.saasforge.metadata.MetadataScope.TENANT,
                        1001L,
                        2001L,
                        1L, "retire", "op-1"
                )
        );

        assertThat(retired.status()).isEqualTo("RETIRED");
        assertThat(retired.versionNo()).isEqualTo(2L);
        assertThat(releases.releases.getFirst().retiredById()).isEqualTo(501L);
        assertThatThrownBy(() -> service.publish(
                tenantContext(11L),
                new AgentSkillCommands.PublishRelease(
                        io.saasforge.metadata.MetadataScope.TENANT,
                        1001L,
                        2001L,
                        1L
                )
        ))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_SKILL_RELEASE_NOT_STAGED");
    }

    @Test
    void tenantCannotReadOtherTenantSkillWithSameCode() {
        InMemorySkillDefinitionRepository definitions = new InMemorySkillDefinitionRepository();
        InMemorySkillReleaseRepository releases = new InMemorySkillReleaseRepository(definitions);
        definitions.definitions.add(definition(1001L, MetadataOwner.tenant(22L, 11L), "guide", 0, 0L));
        definitions.definitions.add(definition(1002L, MetadataOwner.tenant(22L, 12L), "guide", 0, 0L));
        AgentSkillService service = service(definitions, releases, new InMemoryCapabilityRepository(), 9001L);

        assertThatThrownBy(() -> service.get(tenantContext(11L), 1002L))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_SKILL_DEFINITION_NOT_FOUND");
        assertThat(service.get(tenantContext(11L), 1001L).summary().definitionId()).isEqualTo(1001L);
    }

    private static AgentSkillService service(
            InMemorySkillDefinitionRepository definitions,
            InMemorySkillReleaseRepository releases,
            InMemoryCapabilityRepository capabilities,
            Long... ids
    ) {
        Queue<Long> queue = new ArrayDeque<>(List.of(ids));
        var impacts = org.mockito.Mockito.mock(AgentSkillImpactService.class);
        org.mockito.Mockito.when(impacts.ordinarySnapshot(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> new AgentSkillImpactService.Snapshot(
                        releases.executionReference || !releases.references.isEmpty(), "{}"));
        return new AgentSkillService(
                definitions,
                releases,
                capabilities,
                transactions(),
                () -> Optional.ofNullable(queue.poll()).orElse(9999L),
                Clock.fixed(NOW, ZoneOffset.UTC),
                org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class),
                List.of(), new io.saasforge.agent.application.security.AgentManagementAccess(
                        identity -> identity.tenantId() == 1L ? platformContext() : tenantContext(identity.tenantId()),
                        (context, request) -> {
                    assertThat(request.requiredScope()).isEqualTo(DataScopeType.ALL);
                    assertThat(request.resourceTenantId()).isEqualTo(context.tenantId());
                    assertThat(request.resourceCode()).isEqualTo("agent:skill");
                    return context.hasPermission(request.permissionCode())
                            ? io.saasforge.security.PermissionDecision.allowed()
                            : io.saasforge.security.PermissionDecision.denied("FORBIDDEN", "action disabled");
                }), org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository.class),
                impacts);
    }

    private static TransactionOperations transactions() {
        return new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
    }

    private static AgentSkillDefinition definition(
            Long id,
            MetadataOwner scope,
            String code,
            int lastReleaseNo,
            long versionNo
    ) {
        return new AgentSkillDefinition(
                id,
                scope,
                code,
                "Skill " + code,
                null,
                AgentSkillDefinitionStatus.ACTIVE,
                lastReleaseNo,
                PrincipalType.SYS_USER,
                501L,
                NOW.minusSeconds(60),
                null,
                null,
                NOW.minusSeconds(60),
                versionNo
        );
    }

    private static AgentSkillRelease activeRelease(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo
    ) {
        return stagedRelease(id, scope, definitionId, releaseNo)
                .activate(PrincipalType.SYS_USER, 502L, NOW.minusSeconds(30));
    }

    private static AgentSkillRelease stagedRelease(
            Long id,
            MetadataOwner scope,
            Long definitionId,
            int releaseNo
    ) {
        return AgentSkillRelease.stage(
                id,
                scope,
                definitionId,
                releaseNo,
                new io.saasforge.agent.core.skill.AgentSkillContent("Skill body", array(), object()),
                List.of(),
                List.of(),
                "idem-" + id,
                "a".repeat(64),
                PrincipalType.SYS_USER,
                501L,
                NOW.minusSeconds(60)
        );
    }

    private static AgentSkillCommands.CreateRelease releaseCommand(
            Long definitionId,
            String idempotencyKey,
            String body,
            Set<AgentSkillRef> skillRefs,
            Set<AgentCapabilityRef> capabilityRefs
    ) {
        return new AgentSkillCommands.CreateRelease(
                io.saasforge.metadata.MetadataScope.TENANT,
                definitionId,
                body,
                array(),
                object(),
                skillRefs,
                capabilityRefs,
                idempotencyKey
        );
    }

    private static AgentCapabilityVersion capabilityVersion(
            Long id,
            MetadataOwner scope,
            String code,
            int version
    ) {
        return capabilityVersion(id, scope, code, version, AgentCapabilityVersionStatus.ACTIVE);
    }

    private static AgentCapabilityVersion capabilityVersion(
            Long id,
            MetadataOwner scope,
            String code,
            int version,
            AgentCapabilityVersionStatus status
    ) {
        return new AgentCapabilityVersion(
                id,
                scope,
                8001L,
                new AgentCapabilityRef(code, version),
                AgentCapabilityKind.TOOL,
                AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                status,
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
                object(),
                object(),
                1_000L,
                1_000L,
                1_000L,
                null,
                "c".repeat(64),
                501L,
                NOW,
                status == AgentCapabilityVersionStatus.RETIRED ? 502L : null,
                status == AgentCapabilityVersionStatus.RETIRED ? NOW.plusSeconds(10) : null,
                NOW,
                NOW,
                0L
        );
    }

    private static SecurityContext tenantContext(Long tenantId) {
        return tenantContext(tenantId, "ADMIN");
    }

    private static SecurityContext tenantContext(Long tenantId, String tenantType) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, tenantType, "Tenant " + tenantId, 1L),
                new AppContext(22L, "platform", "Platform Console", 1L),
                Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"),
                Set.of("TENANT_ADMIN"),
                Set.of("agent:skill:manage", "agent:skill:read", "agent:skill:publish"),
                List.of(new SecurityDataScope("agent:skill", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-skill",
                AuthenticationMethod.BEARER,
                9901L
        );
    }

    private static SecurityContext platformContext() {
        return new SecurityContext(
                new TenantContext(1L, "admin", "ADMIN", "Admin", 1L),
                new AppContext(22L, "platform", "Platform Console", 1L),
                Set.of(1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of("agent:skill:manage"),
                List.of(new SecurityDataScope("agent:skill", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-skill-platform",
                AuthenticationMethod.BEARER,
                9902L
        );
    }

    private static ObjectNode object() {
        return OBJECT_MAPPER.createObjectNode();
    }

    private static ArrayNode array() {
        return OBJECT_MAPPER.createArrayNode();
    }

    private static ArrayNode array(ObjectNode first) {
        return OBJECT_MAPPER.createArrayNode().add(first);
    }

    private static final class InMemorySkillDefinitionRepository implements AgentSkillDefinitionRepository {

        private final List<AgentSkillDefinition> definitions = new ArrayList<>();

        @Override
        public void insert(AgentSkillDefinition definition) {
            definitions.add(Objects.requireNonNull(definition, "definition must not be null"));
        }

        @Override
        public Optional<AgentSkillDefinition> findVisibleById(AgentMetadataLookup scope, Long definitionId) {
            return definitions.stream()
                    .filter(definition -> visibleFrom(scope, definition.scope()))
                    .filter(definition -> definition.id().equals(definitionId))
                    .findFirst();
        }

        @Override
        public Optional<AgentSkillDefinition> findExactByCode(MetadataOwner owner, String code) {
            return findVisibleByCode(AgentMetadataLookup.forOwner(owner), code).filter(row -> row.scope().equals(owner));
        }

        public Optional<AgentSkillDefinition> findVisibleByCode(AgentMetadataLookup scope, String code) {
            return definitions.stream()
                    .filter(definition -> visibleFrom(scope, definition.scope()))
                    .filter(definition -> definition.code().equals(code))
                    .sorted(Comparator.comparing((AgentSkillDefinition definition) -> (definition.scope().scope() == io.saasforge.metadata.MetadataScope.TENANT) ? 0 : 1)
                            .thenComparing(AgentSkillDefinition::id))
                    .findFirst();
        }

        private final List<AgentSkillCatalogEntry> catalogRows = new ArrayList<>();
        private int catalogReads;

        @Override
        public List<AgentSkillCatalogEntry> catalog(AgentMetadataLookup scope,
                long afterIdExclusive, int limit, String keyword, List<Long> releaseIds) {
            catalogReads++;
            return catalogRows.stream()
                    .filter(entry -> entry.definitionId() > afterIdExclusive)
                    .filter(entry -> releaseIds.isEmpty() || releaseIds.contains(entry.releaseId()))
                    .limit(limit).toList();
        }

        @Override
        public List<AgentSkillDefinition> listVisible(AgentMetadataLookup scope, long afterIdExclusive, int limit) {
            return definitions.stream()
                    .filter(definition -> visibleFrom(scope, definition.scope()))
                    .filter(definition -> definition.id() > afterIdExclusive)
                    .sorted(Comparator.comparing(AgentSkillDefinition::id))
                    .limit(limit)
                    .toList();
        }

        @Override
        public Optional<AgentSkillReleaseNumberAllocation> advanceReleaseSequence(
                MetadataOwner scope,
                Long definitionId,
                long expectedVersionNo,
                int expectedLastReleaseNo,
                Instant now
        ) {
            for (int index = 0; index < definitions.size(); index++) {
                AgentSkillDefinition current = definitions.get(index);
                if (current.scope().equals(scope)
                        && current.id().equals(definitionId)
                        && current.versionNo() == expectedVersionNo
                        && current.lastReleaseNo() == expectedLastReleaseNo) {
                    AgentSkillDefinition next = new AgentSkillDefinition(
                            current.id(),
                            current.scope(),
                            current.code(),
                            current.name(),
                            current.description(),
                            current.status(),
                            current.lastReleaseNo() + 1,
                            current.createdByType(),
                            current.createdById(),
                            current.createdAt(),
                            current.updatedByType(),
                            current.updatedById(),
                            now,
                            current.versionNo() + 1L
                    );
                    definitions.set(index, next);
                    return Optional.of(new AgentSkillReleaseNumberAllocation(next.lastReleaseNo(), next.versionNo()));
                }
            }
            return Optional.empty();
        }

        @Override
        public boolean updateIfVersionMatches(AgentSkillDefinition definition, long expectedVersionNo) {
            return false;
        }
    }

    private static final class InMemorySkillReleaseRepository implements AgentSkillReleaseRepository {
        private boolean executionReference;
        @Override public boolean hasOtherBlockingReferences(MetadataOwner owner, Long versionId) {
            return executionReference;
        }
        @Override public void lockPublicationDependencies(MetadataOwner owner, List<Long> capabilityIds, List<Long> skillIds) {
            assertThat(owner.appId()).isPositive();
            assertThat(skillIds.isEmpty() && capabilityIds.isEmpty()).isFalse();
        }
        @Override public boolean runDependenciesAvailable(MetadataOwner owner, Long agentReleaseId) {
            throw new AssertionError("Run revalidation not used");
        }
        @Override public void lockRunDependencies(MetadataOwner owner, Long agentReleaseId) {
            throw new AssertionError("Run admission not used");
        }
        private final List<AgentActiveVersionReference> references = new ArrayList<>();
        private Runnable onLock = () -> {};

        @Override public List<AgentActiveVersionReference> activeVersionReferences(MetadataOwner owner, Long versionId) {
            return List.copyOf(references);
        }
        @Override public boolean hasBlockingReferences(MetadataOwner owner, Long definitionId, Long versionId) {
            return !references.isEmpty();
        }
        @Override public void lockExactHistory(MetadataOwner owner, Long parentId) {
            onLock.run();
        }
        @Override public io.saasforge.metadata.installation.NativePublicationHistory findPublicationHistory(MetadataOwner owner, Long parentId) {
            throw new UnsupportedOperationException("Native publication history not used by this fixture");
        }

        @Override public java.util.List<io.saasforge.agent.core.skill.AgentSkillRelease> pageExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId, int offset, int limit) { throw new UnsupportedOperationException("History not used by this fixture"); }
        @Override public long countExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId) { throw new UnsupportedOperationException("History not used by this fixture"); }
        @Override public java.util.Optional<io.saasforge.agent.core.skill.AgentSkillRelease> findExactHistory(io.saasforge.metadata.MetadataOwner owner, Long parentId, Long id) { throw new UnsupportedOperationException("History not used by this fixture"); }


        private final InMemorySkillDefinitionRepository definitions;
        private final List<AgentSkillRelease> releases = new ArrayList<>();
        private Long lastExpectedVersionNo;

        private InMemorySkillReleaseRepository(InMemorySkillDefinitionRepository definitions) {
            this.definitions = definitions;
        }

        @Override
        public void insert(AgentSkillRelease release) {
            releases.add(Objects.requireNonNull(release, "release must not be null"));
        }

        @Override
        public Optional<AgentSkillRelease> findVisibleById(AgentMetadataLookup scope, Long releaseId) {
            return releases.stream()
                    .filter(release -> visibleFrom(scope, release.scope()))
                    .filter(release -> release.id().equals(releaseId))
                    .findFirst();
        }

        @Override
        public Optional<AgentSkillRelease> findVisibleByDefinitionAndReleaseNo(
                AgentMetadataLookup scope,
                Long definitionId,
                int releaseNo
        ) {
            return releases.stream()
                    .filter(release -> visibleFrom(scope, release.scope()))
                    .filter(release -> release.definitionId().equals(definitionId))
                    .filter(release -> release.releaseNo() == releaseNo)
                    .findFirst();
        }

        @Override
        public Optional<AgentSkillRelease> findVisibleByDefinitionCodeAndReleaseNo(
                AgentMetadataLookup scope,
                String skillCode,
                int releaseNo
        ) {
            return definitions.findVisibleByCode(scope, skillCode)
                    .flatMap(definition -> findVisibleByDefinitionAndReleaseNo(scope, definition.id(), releaseNo));
        }

        @Override
        public Optional<AgentSkillRelease> findByDefinitionAndIdempotencyKey(
                MetadataOwner scope,
                Long definitionId,
                String idempotencyKey
        ) {
            return releases.stream()
                    .filter(release -> release.scope().equals(scope))
                    .filter(release -> release.definitionId().equals(definitionId))
                    .filter(release -> release.idempotencyKey().equals(idempotencyKey))
                    .findFirst();
        }

        @Override
        public List<AgentSkillRelease> listVisibleByDefinition(
                AgentMetadataLookup scope,
                Long definitionId,
                Integer beforeReleaseNoExclusive,
                int limit
        ) {
            return releases.stream()
                    .filter(release -> visibleFrom(scope, release.scope()))
                    .filter(release -> release.definitionId().equals(definitionId))
                    .filter(release -> beforeReleaseNoExclusive == null || release.releaseNo() < beforeReleaseNoExclusive)
                    .sorted(Comparator.comparing(AgentSkillRelease::releaseNo).reversed()
                            .thenComparing(AgentSkillRelease::id, Comparator.reverseOrder()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean updateStatusIfVersionMatches(AgentSkillRelease next, long expectedVersionNo) {
            lastExpectedVersionNo = expectedVersionNo;
            for (int index = 0; index < releases.size(); index++) {
                AgentSkillRelease current = releases.get(index);
                if (current.scope().equals(next.scope())
                        && current.id().equals(next.id())
                        && current.versionNo() == expectedVersionNo) {
                    releases.set(index, next);
                    return true;
                }
            }
            return false;
        }
    }

    private static final class InMemoryCapabilityRepository implements AgentCapabilityRepository {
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


        private final List<AgentCapabilityVersion> versions = new ArrayList<>();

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
            versions.add(version);
        }

        @Override
        public Optional<AgentCapabilityVersion> findVisibleVersionById(AgentMetadataLookup scope, Long id) {
            return versions.stream()
                    .filter(version -> visibleFrom(scope, version.scope()))
                    .filter(version -> version.id().equals(id))
                    .findFirst();
        }

        @Override
        public Optional<AgentCapabilityVersion> findVisibleVersionByRef(AgentMetadataLookup scope, AgentCapabilityRef ref) {
            return versions.stream()
                    .filter(version -> visibleFrom(scope, version.scope()))
                    .filter(version -> version.ref().equals(ref))
                    .sorted(Comparator.comparing((AgentCapabilityVersion version) -> (version.scope().scope() == io.saasforge.metadata.MetadataScope.TENANT) ? 0 : 1)
                            .thenComparing(AgentCapabilityVersion::id))
                    .findFirst();
        }

        @Override
        public List<AgentCapabilityVersion> findVisibleVersionsByIds(
                AgentMetadataLookup accessScope,
                List<Long> capabilityVersionIds
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<AgentCapabilityVersion> listVisiblePublishedVersions(
                AgentMetadataLookup accessScope,
                long afterIdExclusive,
                int limit
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean updateVersionStatusIfVersionMatches(
                AgentCapabilityVersion next,
                long expectedVersionNo
        ) {
            throw new UnsupportedOperationException();
        }
    }

    private static boolean visibleFrom(AgentMetadataLookup accessScope, MetadataOwner rowScope) {
        if (!accessScope.appId().equals(rowScope.appId())) {
            return false;
        }
        if ((accessScope.tenantId() == null)) {
            return (rowScope.scope() == io.saasforge.metadata.MetadataScope.APP);
        }
        return (rowScope.scope() == io.saasforge.metadata.MetadataScope.APP) || Objects.equals(accessScope.tenantId(), rowScope.tenantId());
    }
}
