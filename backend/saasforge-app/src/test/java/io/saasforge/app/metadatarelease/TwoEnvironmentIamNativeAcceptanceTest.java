package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.iam.core.initialization.CreateTenantAppInitializationTemplateCommand;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationDataScopeDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRolePermissionGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDataScopeGrantDefinition;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.port.BusinessReferenceBindingProvider;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.iam.core.initialization.PublishTenantAppInitializationVersionCommand;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;

/** Publishing initialization definitions must not run initialization or create runtime grants. */
@Testcontainers
class TwoEnvironmentIamNativeAcceptanceTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void ordinaryInitializationDefinitionsPublishAndRestoreInTwoAppsWithoutExecutingTheirRoles() {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET,
                List.of(InitializationReferenceConfiguration.class), Map.of())) {
            String code = "native_initialization";
            for (int app : List.of(0, 1)) {
                long sourceApp = app == 0 ? fixture.source.appId : fixture.source.otherAppId;
                long targetApp = app == 0 ? fixture.target.appId : fixture.target.otherAppId;
                var source = fixture.source.caller(sourceApp, 1L);
                var authors = fixture.source.bean(IamTenantAppInitializationService.class);
                var root = authors.createTemplate(new CreateTenantAppInitializationTemplateCommand(
                        source, sourceApp, code, "Initialization " + app, "Native immutable role configuration"));
                String role = "NATIVE_NOT_EXECUTED_" + app;
                String readerRole = role + "_READER";
                String permission = "metadata-release:bundle:read";
                var sourceOwner = new NativeMetadataOwner(MetadataScope.APP, sourceApp, null);
                var targetOwner = new NativeMetadataOwner(MetadataScope.APP, targetApp, null);
                String sourceReference = "source-assignee-" + sourceApp;
                String targetReference = "target-assignee-" + targetApp;
                fixture.source.bean(InitializationReferenceCatalog.class).register(sourceOwner, sourceReference);
                fixture.target.bean(InitializationReferenceCatalog.class).register(targetOwner, targetReference);
                var published = authors.publishTemplateVersion(new PublishTenantAppInitializationVersionCommand(source,
                        root.templateId(), "Published " + app,
                        List.of(new IamTenantAppInitializationRoleDefinition(role, "Role " + app, "INTERNAL", "Definition only"),
                                new IamTenantAppInitializationRoleDefinition(readerRole, "Reader " + app, "INTERNAL", "Definition only")),
                        List.of(new IamTenantAppInitializationDataScopeDefinition("metadata-release:bundle", DataScopeType.ALL, null, null, "All bundles"),
                                new IamTenantAppInitializationDataScopeDefinition("metadata-release:bundle", DataScopeType.ASSIGNED,
                                        InitializationReferenceCatalog.NAMESPACE, sourceReference, "Registered assignee")),
                        List.of(new IamTenantAppInitializationRolePermissionGrantDefinition(role, permission),
                                new IamTenantAppInitializationRolePermissionGrantDefinition(readerRole, permission)),
                        List.of(new IamTenantAppInitializationRoleDataScopeGrantDefinition(role, "metadata-release:bundle", DataScopeType.ALL, null, null),
                                new IamTenantAppInitializationRoleDataScopeGrantDefinition(readerRole, "metadata-release:bundle", DataScopeType.ASSIGNED,
                                        InitializationReferenceCatalog.NAMESPACE, sourceReference))));
                var sourceRepository = fixture.source.bean(IamTenantAppInitializationRepository.class);
                var original = sourceRepository.findExactTemplate(sourceApp, root.templateId()).orElseThrow();
                var originalPublication = sourceRepository.findPublication(sourceApp, root.templateId(), published.versionId()).orElseThrow();
                var promoted = fixture.promote(List.of(new ExportRequest(new ArtifactKey("IAM_INITIALIZATION_TEMPLATE",
                        "APP", source.appCode(), null, code), published.versionId(), "iam")), "iam-native:" + app, sourceApp, targetApp);
                var bundle = fixture.source.bean(ReleasePromotionService.class).getBundle(fixture.source.access(sourceApp, 1L), promoted.sourceBundleId());
                var requirement = bundle.artifacts().getFirst().environmentRequirements().stream()
                        .filter(value -> value.kind().equals("BUSINESS_REFERENCE")).findFirst().orElseThrow();
                assertThat(fixture.source.bean(InitializationReferenceCatalog.class).resolve(
                        new BindingScope(fixture.source.access(sourceApp, 1L), sourceOwner, EnvironmentBindingService.READ_PERMISSION),
                        requirement, sourceReference)).isPresent();
                Long installation = promoted.targetInstallationId();
                var targetBindings = fixture.target.bean(EnvironmentBindingService.class);
                for (var expected : bundle.artifacts().getFirst().environmentRequirements()) {
                    var candidates = targetBindings.candidates(fixture.target.access(targetApp, 1L), installation, expected.logicalKey(),
                            new EnvironmentBindingResolver.CandidateQuery(0, 100, expected.kind().equals("PERMISSION") ? permission : targetReference));
                    assertThat(candidates.items()).hasSize(1);
                    installation = targetBindings.bind(fixture.target.access(targetApp, 1L), installation, expected.logicalKey(),
                            candidates.items().getFirst().value(), 0).installationId();
                }
                var bindings = fixture.target.bean(EnvironmentBindingService.class).bindings(fixture.target.access(targetApp, 1L), installation);
                assertThat(bindings).hasSize(2);
                assertThat(bindings.stream().map(value -> value.value()).filter(BindingValue.PermissionReference.class::isInstance))
                        .containsExactly(new BindingValue.PermissionReference(BindingValue.Kind.PERMISSION,
                                new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), permission));
                assertThat(bindings.stream().map(value -> value.value()).filter(BindingValue.BusinessReference.class::isInstance))
                        .containsExactly(new BindingValue.BusinessReference(InitializationReferenceCatalog.NAMESPACE,
                                targetReference, InitializationReferenceCatalog.SCHEMA));
                assertThat(fixture.target.prepare(installation, targetApp)).isEqualTo(InstallationState.READY);
                var applied = fixture.target.apply(installation, "iam-native-apply:" + app, targetApp);
                var selected = fixture.target.bean(IamTenantAppInitializationRepository.class)
                        .findActiveVersionByAppId(targetApp).orElseThrow();
                assertThat(selected.versionId()).isEqualTo(applied.items().getFirst().nativeVersion().versionId())
                        .isNotEqualTo(published.versionId());
                assertThat(selected.appId()).isEqualTo(targetApp);
                assertThat(selected.roles()).isEqualTo(published.roles());
                assertThat(selected.rolePermissionGrants()).isEqualTo(published.rolePermissionGrants()).hasSize(2);
                assertThat(selected.dataScopes()).containsExactly(published.dataScopes().getFirst(),
                        new IamTenantAppInitializationDataScopeDefinition("metadata-release:bundle", DataScopeType.ASSIGNED,
                                InitializationReferenceCatalog.NAMESPACE, targetReference, "Registered assignee"));
                assertThat(selected.roleDataScopeGrants()).containsExactly(published.roleDataScopeGrants().getFirst(),
                        new IamTenantAppInitializationRoleDataScopeGrantDefinition(readerRole, "metadata-release:bundle", DataScopeType.ASSIGNED,
                                InitializationReferenceCatalog.NAMESPACE, targetReference));
                assertThat(selected.createdByType()).isEqualTo(PrincipalType.SYS_USER);
                assertThat(selected.createdById()).isEqualTo(fixture.target.caller(targetApp, 1L).actor().actorId());
                assertThat(fixture.target.jdbc.queryForObject("select count(*) from sys_role where role_code=?", Long.class, role)).isZero();
                var restored = fixture.target.restore(applied, "iam-native-restore:" + app, targetApp);
                assertThat(fixture.target.bean(IamTenantAppInitializationRepository.class).findActiveVersionByAppId(targetApp)).isEmpty();
                assertThat(fixture.target.jdbc.queryForObject("select count(*) from sys_role where role_code=?", Long.class, role)).isZero();
                assertThat(fixture.target.jdbc.queryForObject("select count(*) from sys_role where role_code=?", Long.class, readerRole)).isZero();
                assertThat(fixture.target.jdbc.queryForObject("select count(*) from sys_data_scope where binding_type=?", Long.class,
                        InitializationReferenceCatalog.NAMESPACE)).isZero();
                assertThat(sourceRepository.findExactTemplate(sourceApp, root.templateId())).contains(original);
                assertThat(sourceRepository.findExactVersion(sourceApp, root.templateId(), published.versionId())).contains(published);
                assertThat(sourceRepository.findPublication(sourceApp, root.templateId(), published.versionId())).contains(originalPublication);
            }
        }
    }


    @TestConfiguration(proxyBeanMethods = false)
    static class InitializationReferenceConfiguration {
        @Bean InitializationReferenceCatalog initializationReferenceCatalog(MetadataOwnerAuthorizationPort owners) {
            return new InitializationReferenceCatalog(owners);
        }
    }

    /** Controlled business registration; native IAM authoring, binding, selection and histories remain production code. */
    static final class InitializationReferenceCatalog implements BusinessReferenceBindingProvider {
        static final String NAMESPACE = "native.acceptance.assignee";
        static final String SCHEMA = new PortableArtifactJson().digestValue(Map.of("schemaVersion", 1,
                "resourceCode", "metadata-release:bundle", "scopeType", "ASSIGNED", "bindingType", NAMESPACE));
        private final MetadataOwnerAuthorizationPort owners;
        private final Map<NativeMetadataOwner, String> registrations = new ConcurrentHashMap<>();
        InitializationReferenceCatalog(MetadataOwnerAuthorizationPort owners) { this.owners = owners; }
        void register(NativeMetadataOwner owner, String key) {
            if (!owner.scope().equals(MetadataScope.APP) || registrations.putIfAbsent(owner, key) != null)
                throw new IllegalArgumentException("One explicit assignee registration per App required");
        }
        @Override public String namespace() { return NAMESPACE; }
        @Override public CandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, EnvironmentBindingResolver.CandidateQuery query) {
            authorize(scope, requirement);
            String key = registrations.get(scope.owner());
            return new CandidatePage(query.offset() == 0 && key != null ? List.of(target(scope.owner(), key)) : List.of(), null);
        }
        @Override public Optional<TargetReference> resolve(BindingScope scope, EnvironmentRequirement requirement, String key) {
            authorize(scope, requirement);
            return key.equals(registrations.get(scope.owner())) ? Optional.of(target(scope.owner(), key)) : Optional.empty();
        }
        private void authorize(BindingScope scope, EnvironmentRequirement requirement) {
            var allowed = owners.requireAllowed(scope.access().securityContext(), scope.owner(), scope.permission());
            var json = new PortableArtifactJson();
            String expected = json.canonicalJson(Map.of("schemaVersion", 1, "namespace", NAMESPACE, "schemaDigest", SCHEMA));
            if (!scope.owner().scope().equals(MetadataScope.APP) || !allowed.owner().equals(scope.owner())
                    || !requirement.kind().equals("BUSINESS_REFERENCE") || !expected.equals(requirement.contractJson())
                    || !json.digest(expected).equals(requirement.contractDigest()))
                throw new IllegalArgumentException("Exact registered initialization binding required");
        }
        private TargetReference target(NativeMetadataOwner owner, String key) {
            String revision = new PortableArtifactJson().digestValue(Map.of("owner", owner, "registeredKey", key));
            return new TargetReference(key, key, SCHEMA, revision, revision);
        }
    }
}
