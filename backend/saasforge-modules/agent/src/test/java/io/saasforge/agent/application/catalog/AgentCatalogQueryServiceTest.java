package io.saasforge.agent.application.catalog;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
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

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

class AgentCatalogQueryServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Long APP_ID = 22L;
    private static final Long TENANT_ID = 11L;
    private static final Instant NOW = Instant.parse("2026-08-27T06:00:00Z");
    private static final String HASH = "b".repeat(64);

    @Test
    void capabilityCatalogRejectsGlobalRatherThanResolvingTenantVisibility() {
        AgentCapabilityRepository capabilities = org.mockito.Mockito.mock(AgentCapabilityRepository.class);
        var service = new AgentCapabilityCatalogQueryService(capabilities, List.of());

        assertThatThrownBy(() -> service.listAvailable(
                tenantContext(), io.saasforge.metadata.MetadataScope.GLOBAL, 20, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("APP or TENANT");
        org.mockito.Mockito.verifyNoInteractions(capabilities);
    }

    @Test
    void tenantCapabilityCatalogIncludesOnlyPublishedVisibleVersionsWithExactExecutorSupport() {
        InMemoryCapabilities capabilities = new InMemoryCapabilities();
        AgentCapabilityRef appRef = AgentCapabilityRef.of("platform.todo.list-own-open", 1);
        AgentCapabilityRef tenantRef = AgentCapabilityRef.of("tenant.case.summarize", 1);
        AgentCapabilityRef unsupportedRef = AgentCapabilityRef.of("tenant.unsupported", 1);
        capabilities.rows.put(
                101L,
                capabilityVersion(
                        101L,
                        MetadataOwner.app(APP_ID),
                        appRef,
                        AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                        AgentCapabilityVersionStatus.ACTIVE));
        capabilities.rows.put(
                102L,
                capabilityVersion(
                        102L,
                        MetadataOwner.tenant(APP_ID, TENANT_ID),
                        tenantRef,
                        AgentCapabilityExecutionTarget.MCP,
                        AgentCapabilityVersionStatus.ACTIVE));
        capabilities.rows.put(
                103L,
                capabilityVersion(
                        103L,
                        MetadataOwner.tenant(APP_ID, TENANT_ID),
                        unsupportedRef,
                        AgentCapabilityExecutionTarget.SANDBOX,
                        AgentCapabilityVersionStatus.ACTIVE));
        capabilities.rows.put(
                104L,
                capabilityVersion(
                        104L,
                        MetadataOwner.tenant(APP_ID, TENANT_ID),
                        AgentCapabilityRef.of("tenant.retired", 1),
                        AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                        AgentCapabilityVersionStatus.RETIRED));
        AgentCapabilityCatalogQueryService service =
                new AgentCapabilityCatalogQueryService(
                        capabilities,
                        List.of(
                                new ExactExecutor(
                                        AgentCapabilityExecutionTarget.LOCAL_TRUSTED, appRef),
                                new ExactExecutor(AgentCapabilityExecutionTarget.MCP, tenantRef)));

        AgentDefinitionViews.CapabilityPage page =
                service.listAvailable(
                        tenantContext(), io.saasforge.metadata.MetadataScope.TENANT, 100, 0L);

        assertThat(page.items())
                .extracting(AgentDefinitionViews.CapabilityView::capabilityCode)
                .containsExactly("platform.todo.list-own-open", "tenant.case.summarize");
        assertThat(page.items())
                .extracting(AgentDefinitionViews.CapabilityView::scope)
                .containsExactly("APP", "TENANT");
        assertThat(page.nextCapabilityVersionId()).isNull();
        assertThat(page.toString()).doesNotContain(ExactExecutor.class.getName());
    }

    @Test
    void capabilityCatalogNextCursorPointsToLastReturnedItem() {
        InMemoryCapabilities capabilities = new InMemoryCapabilities();
        AgentCapabilityRef firstRef = AgentCapabilityRef.of("platform.todo.list-own-open", 1);
        AgentCapabilityRef secondRef = AgentCapabilityRef.of("tenant.case.summarize", 1);
        capabilities.rows.put(
                101L,
                capabilityVersion(
                        101L,
                        MetadataOwner.app(APP_ID),
                        firstRef,
                        AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                        AgentCapabilityVersionStatus.ACTIVE));
        capabilities.rows.put(
                102L,
                capabilityVersion(
                        102L,
                        MetadataOwner.tenant(APP_ID, TENANT_ID),
                        secondRef,
                        AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                        AgentCapabilityVersionStatus.ACTIVE));
        AgentCapabilityCatalogQueryService service =
                new AgentCapabilityCatalogQueryService(
                        capabilities,
                        List.of(
                                new ExactExecutor(
                                        AgentCapabilityExecutionTarget.LOCAL_TRUSTED, firstRef),
                                new ExactExecutor(
                                        AgentCapabilityExecutionTarget.LOCAL_TRUSTED, secondRef)));

        AgentDefinitionViews.CapabilityPage firstPage =
                service.listAvailable(
                        tenantContext(), io.saasforge.metadata.MetadataScope.TENANT, 1, 0L);
        AgentDefinitionViews.CapabilityPage secondPage =
                service.listAvailable(
                        tenantContext(),
                        io.saasforge.metadata.MetadataScope.TENANT,
                        1,
                        firstPage.nextCapabilityVersionId());

        assertThat(firstPage.items())
                .extracting(AgentDefinitionViews.CapabilityView::capabilityCode)
                .containsExactly("platform.todo.list-own-open");
        assertThat(firstPage.nextCapabilityVersionId()).isEqualTo(101L);
        assertThat(secondPage.items())
                .extracting(AgentDefinitionViews.CapabilityView::capabilityCode)
                .containsExactly("tenant.case.summarize");
        assertThat(secondPage.nextCapabilityVersionId()).isNull();
    }

    @Test
    void appSharedCapabilityCatalogRequiresPlatformAdministrator() {
        AgentCapabilityCatalogQueryService service =
                new AgentCapabilityCatalogQueryService(new InMemoryCapabilities(), List.of());

        assertThatThrownBy(
                        () ->
                                service.listAvailable(
                                        tenantContext(),
                                        io.saasforge.metadata.MetadataScope.APP,
                                        100,
                                        0L))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_PLATFORM_ADMIN_REQUIRED");
    }

    @Test
    void modelCatalogIsEmptyWithoutNativeCompatibility() {
        var service =
                new AgentModelProfileCatalogQueryService(
                        new StaticProfileRegistry(
                                List.of(
                                        new AiModelProfile(
                                                "unsupported", "secret", "model", 100, 10))),
                        () -> null);
        assertThat(service.listAvailable(tenantContext())).isEmpty();
    }

    @Test
    void modelCatalogFiltersUnsupportedNativeRoutesButDoesNotHideUnexpectedFailure() {
        var registry =
                new StaticProfileRegistry(
                        List.of(
                                new AiModelProfile("supported", "secret", "model", 100, 10),
                                new AiModelProfile("unsupported", "secret", "model", 100, 10)));
        var service =
                new AgentModelProfileCatalogQueryService(
                        registry,
                        () ->
                                (context, code, required) -> {
                                    assertThat(context.appContext().appId()).isEqualTo(APP_ID);
                                    assertThat(required)
                                            .contains(
                                                    io.saasforge.ai.port.AiProviderCapability
                                                            .NATIVE_TOOL_CALLING);
                                    if (code.equals("unsupported"))
                                        throw new ApplicationException(
                                                io.saasforge.error.ErrorType.BUSINESS,
                                                "AGENT_MODEL_PROFILE_UNSUPPORTED",
                                                "unsupported");
                                });
        assertThat(service.listAvailable(tenantContext()))
                .extracting(AgentDefinitionViews.ModelProfileView::code)
                .containsExactly("supported");
        var broken =
                new AgentModelProfileCatalogQueryService(
                        registry,
                        () ->
                                (context, code, required) -> {
                                    throw new IllegalStateException("unexpected");
                                });
        assertThatThrownBy(() -> broken.listAvailable(tenantContext()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void modelProfileCatalogReturnsOnlySafeCodesAndTokenCeilings() {
        AgentModelProfileCatalogQueryService service =
                new AgentModelProfileCatalogQueryService(
                        new StaticProfileRegistry(
                                List.of(
                                        new AiModelProfile(
                                                "planner-safe",
                                                "provider-secret",
                                                "gpt-hidden",
                                                128_000,
                                                16_000),
                                        new AiModelProfile(
                                                "planner-mini",
                                                "provider-secret",
                                                "gpt-mini-hidden",
                                                32_000,
                                                4_000))),
                        () -> (context, code, required) -> {});

        List<AgentDefinitionViews.ModelProfileView> profiles =
                service.listAvailable(tenantContext());

        assertThat(profiles)
                .extracting(AgentDefinitionViews.ModelProfileView::code)
                .containsExactly("planner-mini", "planner-safe");
        assertThat(profiles.getFirst().maxInputTokens()).isEqualTo(32_000);
        assertThat(profiles.getFirst().maxOutputTokens()).isEqualTo(4_000);
        assertThat(profiles.toString())
                .doesNotContain("provider-secret")
                .doesNotContain("gpt-hidden")
                .doesNotContain("gpt-mini-hidden");
    }

    private static SecurityContext tenantContext() {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-11", "ORGANIZATION", "Tenant 11", 0L),
                new AppContext(APP_ID, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of("AGENT_OPERATOR"),
                Set.of("agent:capability:read"),
                List.of(new SecurityDataScope("agent:capability", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-catalog-test",
                AuthenticationMethod.BEARER);
    }

    @SuppressWarnings("unused")
    private static SecurityContext platformAdminContext() {
        return new SecurityContext(
                new TenantContext(1L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(APP_ID, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of("agent:capability:read"),
                List.of(new SecurityDataScope("agent:capability", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-catalog-test",
                AuthenticationMethod.BEARER);
    }

    private static AgentCapabilityVersion capabilityVersion(
            Long id,
            MetadataOwner scope,
            AgentCapabilityRef ref,
            AgentCapabilityExecutionTarget executionTarget,
            AgentCapabilityVersionStatus status) {
        return new AgentCapabilityVersion(
                id,
                scope,
                id + 1000L,
                ref,
                AgentCapabilityKind.TOOL,
                executionTarget,
                status,
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                OBJECT_MAPPER.createObjectNode().put("type", "object"),
                AgentDataClassification.INTERNAL,
                Set.of("agent:tool:use"),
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
                501L,
                NOW,
                status == AgentCapabilityVersionStatus.RETIRED ? 501L : null,
                status == AgentCapabilityVersionStatus.RETIRED ? NOW.plusSeconds(60) : null,
                NOW,
                NOW,
                0L);
    }

    private static AiModelProfileCapabilityResolver resolver() {
        return (appId, modelProfileCode) ->
                new AiResolvedModelProfile(
                        new AiModelProfile(
                                modelProfileCode, "provider-secret", "hidden-model", 1, 1),
                        new AiModelProvider() {
                            @Override
                            public String providerCode() {
                                return "provider-secret";
                            }

                            @Override
                            public Set<AiProviderCapability> capabilities() {
                                return Set.of(
                                        AiProviderCapability.MULTI_MESSAGE,
                                        AiProviderCapability.STRUCTURED_OUTPUT);
                            }

                            @Override
                            public io.saasforge.ai.port.AiModelResponse generate(
                                    io.saasforge.ai.port.AiModelRequest request) {
                                throw new UnsupportedOperationException(
                                        "not used by catalog tests");
                            }
                        },
                        Set.of(
                                AiProviderCapability.MULTI_MESSAGE,
                                AiProviderCapability.STRUCTURED_OUTPUT));
    }

    private record StaticProfileRegistry(List<AiModelProfile> profiles)
            implements AiModelProfileRegistry {

        private StaticProfileRegistry {
            profiles = List.copyOf(profiles);
        }

        @Override
        public AiModelProfile resolve(Long appId, String code) {
            return profiles.stream()
                    .filter(profile -> profile.code().equals(code))
                    .findFirst()
                    .orElseThrow();
        }

        @Override
        public List<AiModelProfile> listAvailable(Long appId) {
            return profiles;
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
            return capabilityVersion.executionTarget() == target
                    && ref.equals(capabilityVersion.ref());
        }

        @Override
        public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
            throw new UnsupportedOperationException("not used by catalog tests");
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
            return Optional.ofNullable(rows.get(id)).filter(row -> visible(scope, row.scope()));
        }

        @Override
        public Optional<AgentCapabilityVersion> findVisibleVersionByRef(
                AgentMetadataLookup scope, AgentCapabilityRef ref) {
            return rows.values().stream()
                    .filter(row -> row.ref().equals(ref))
                    .filter(row -> visible(scope, row.scope()))
                    .findFirst();
        }

        @Override
        public List<AgentCapabilityVersion> findVisibleVersionsByIds(
                AgentMetadataLookup accessScope, List<Long> capabilityVersionIds) {
            return capabilityVersionIds.stream()
                    .map(id -> findVisibleVersionById(accessScope, id).orElseThrow())
                    .toList();
        }

        @Override
        public List<AgentCapabilityVersion> listVisiblePublishedVersions(
                AgentMetadataLookup accessScope, long afterIdExclusive, int limit) {
            return rows.values().stream()
                    .filter(row -> row.id() > afterIdExclusive)
                    .filter(row -> visible(accessScope, row.scope()))
                    .filter(row -> row.status() == AgentCapabilityVersionStatus.ACTIVE)
                    .sorted(Comparator.comparing(AgentCapabilityVersion::id))
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean updateVersionStatusIfVersionMatches(
                AgentCapabilityVersion next, long expectedVersionNo) {
            return false;
        }
    }

    private static boolean visible(AgentMetadataLookup accessScope, MetadataOwner rowScope) {
        return Objects.equals(accessScope.appId(), rowScope.appId())
                && (Objects.equals(accessScope.tenantId(), rowScope.tenantId())
                        || accessScope.tenantId() != null && rowScope.tenantId() == null);
    }
}
