package io.saasforge.app.agent.studio;

import io.saasforge.agent.application.catalog.AgentCapabilityCatalogQueryService;
import io.saasforge.agent.application.catalog.AgentModelProfileCatalogQueryService;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.application.skill.AgentSkillService;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.scope.AgentMetadataLookup;
import io.saasforge.agent.core.skill.AgentSkillCatalogEntry;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.iam.application.IamAuthorizationService;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class AgentStudioResourceCatalogServiceTest {

    private static final MetadataOwner SCOPE = MetadataOwner.tenant(22L, 11L);

    private static final Set<String> READ_PERMISSIONS = Set.of("agent:definition:read", "agent:capability:read", "agent:skill:read");
    private static final AgentStudioResourceCatalogService.Query QUERY =
            new AgentStudioResourceCatalogService.Query(null, null, null, List.of(40L));

    private final AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
    private final ObjectProvider<AgentModelProfileCatalogQueryService> models = mock(ObjectProvider.class);
    private final ObjectProvider<AgentCapabilityCatalogQueryService> capabilities = mock(ObjectProvider.class);
    private final ObjectProvider<AgentSkillService> skills = mock(ObjectProvider.class);
    private final IamAccessRepository permissions = mock(IamAccessRepository.class);
    private final AgentStudioResourceCatalogService service = new AgentStudioResourceCatalogService(
            definitions, models, capabilities, skills, new IamAuthorizationService(permissions)
    );

    @BeforeEach
    void setUp() {
        when(definitions.findVisibleById(AgentMetadataLookup.forOwner(SCOPE), 101L)).thenReturn(Optional.of(
                AgentDefinition.create(101L, SCOPE, "support", "Support", null, 7L, Instant.parse("2026-09-17T09:00:00Z"))
        ));
        registerReadAction("agent:capability:read");
        registerReadAction("agent:skill:read");
    }

    private void registerReadAction(String permissionCode) {
        IamPermission permission = mock(IamPermission.class);
        when(permission.permissionType()).thenReturn(IamPermissionType.API);
        when(permission.status()).thenReturn(IamPermissionStatus.ACTIVE);
        when(permissions.findPermissionForMetadataOwner(MetadataScope.TENANT, 22L, 11L, permissionCode))
                .thenReturn(Optional.of(permission));
    }

    @Test
    void omitsResourceFamiliesWhenTheCallerLacksTheirReadPermission() {
        assertEmpty(service.list(context(22L, Set.of("agent:definition:read"), DataScopeType.ALL, DataScopeType.ALL),
                101L, QUERY));
        verifyNoInteractions(models, capabilities, skills);
    }

    @Test
    void narrowerScopesDoNotExposeCatalogPagesOrExactBindingsEvenWithReadPermissions() {
        var reader = context(22L, READ_PERMISSIONS, DataScopeType.SELF, DataScopeType.ASSIGNED);
        assertEmpty(service.list(reader, 101L, QUERY));
        assertEmpty(service.list(reader, 101L, new AgentStudioResourceCatalogService.Query(30L, null, null, List.of())));
        assertEmpty(service.list(reader, 101L, new AgentStudioResourceCatalogService.Query(null, 39L, "support", List.of(40L))));
        verifyNoInteractions(models, capabilities, skills);
    }

    @Test
    void capabilityReadDoesNotExposeSkillsButKeepsModelsAndTools() {
        var reader = context(22L, READ_PERMISSIONS, DataScopeType.ALL, DataScopeType.SELF);
        var modelService = mock(AgentModelProfileCatalogQueryService.class);
        var capabilityService = mock(AgentCapabilityCatalogQueryService.class);
        var model = new AgentDefinitionViews.ModelProfileView("model", 1000, 100);
        var tool = mock(AgentDefinitionViews.CapabilityView.class);
        when(models.orderedStream()).thenAnswer(invocation -> Stream.of(modelService));
        when(capabilities.orderedStream()).thenAnswer(invocation -> Stream.of(capabilityService));
        when(modelService.listAvailable(reader)).thenReturn(List.of(model));
        when(capabilityService.listAvailable(reader, MetadataScope.TENANT, 100, null))
                .thenReturn(new AgentDefinitionViews.CapabilityPage(List.of(tool), 31L));

        var resources = service.list(reader, 101L, QUERY);
        assertThat(resources.models()).containsExactly(model);
        assertThat(resources.capabilities()).containsExactly(tool);
        assertThat(resources.nextCapabilityVersionId()).isEqualTo(31L);
        assertThat(resources.skills()).isEmpty();
        assertThat(resources.boundSkills()).isEmpty();
        assertThat(resources.nextSkillDefinitionId()).isNull();
        verifyNoInteractions(skills);
    }

    @Test
    void rechecksActiveSkillActionBeforeReturningCurrentAndBoundHistoricalSkills() {
        var reader = context(22L, READ_PERMISSIONS, DataScopeType.SELF, DataScopeType.ALL);
        var skillService = mock(AgentSkillService.class);
        var current = new AgentSkillCatalogEntry(10L, 41L, "help", "Help", 2, "new", MetadataScope.TENANT, true);
        var bound = new AgentSkillCatalogEntry(10L, 40L, "help", "Help", 1, "old", MetadataScope.TENANT, false);
        when(skills.orderedStream()).thenAnswer(invocation -> Stream.of(skillService));
        when(skillService.availableSkills(reader, null, null))
                .thenReturn(new AgentSkillService.CatalogPage(List.of(current), 10L));
        when(skillService.boundSkills(reader, List.of(40L))).thenReturn(List.of(bound));

        var resources = service.list(reader, 101L, QUERY);
        assertThat(resources.models()).isEmpty();
        assertThat(resources.capabilities()).isEmpty();
        assertThat(resources.nextCapabilityVersionId()).isNull();
        assertThat(resources.skills()).containsExactly(current);
        assertThat(resources.boundSkills()).containsExactly(bound);
        assertThat(resources.nextSkillDefinitionId()).isEqualTo(10L);

        when(permissions.findPermissionForMetadataOwner(MetadataScope.TENANT, 22L, 11L, "agent:skill:read"))
                .thenReturn(Optional.empty());
        assertEmpty(service.list(reader, 101L, QUERY));
        verify(skills).orderedStream();
        verifyNoInteractions(models, capabilities);
    }

    @Test
    void missingActionsInAnotherAppCannotUseTheFirstAppsReadGrants() {
        var otherScope = MetadataOwner.tenant(23L, 11L);
        when(definitions.findVisibleById(AgentMetadataLookup.forOwner(otherScope), 102L)).thenReturn(Optional.of(
                AgentDefinition.create(102L, otherScope, "support", "Support", null, 7L, Instant.parse("2026-09-17T09:00:00Z"))
        ));

        assertEmpty(service.list(context(23L, READ_PERMISSIONS, DataScopeType.ALL, DataScopeType.ALL), 102L, QUERY));
        verify(permissions).findPermissionForMetadataOwner(MetadataScope.TENANT, 23L, 11L, "agent:capability:read");
        verify(permissions).findPermissionForMetadataOwner(MetadataScope.TENANT, 23L, 11L, "agent:skill:read");
        verifyNoInteractions(models, capabilities, skills);
    }

    private static void assertEmpty(AgentStudioResourceCatalogService.Resources resources) {
        assertThat(resources.models()).isEmpty();
        assertThat(resources.capabilities()).isEmpty();
        assertThat(resources.skills()).isEmpty();
        assertThat(resources.boundSkills()).isEmpty();
        assertThat(resources.nextCapabilityVersionId()).isNull();
        assertThat(resources.nextSkillDefinitionId()).isNull();
    }

    private static SecurityContext context(Long appId, Set<String> grants, DataScopeType capability, DataScopeType skill) {
        return new SecurityContext(
                new TenantContext(11L, "tenant-11", "ORGANIZATION", "Tenant 11", 0L),
                new AppContext(appId, "app-" + appId, "Platform Console", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 7L, "Ada", "INTERNAL"),
                Set.of("AGENT_READER"),
                grants,
                List.of(new SecurityDataScope("agent:definition", DataScopeType.ALL, null),
                        new SecurityDataScope("agent:capability", capability, null),
                        new SecurityDataScope("agent:skill", skill, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-studio",
                AuthenticationMethod.BEARER
        ).withSessionId(9001L);
    }
}
