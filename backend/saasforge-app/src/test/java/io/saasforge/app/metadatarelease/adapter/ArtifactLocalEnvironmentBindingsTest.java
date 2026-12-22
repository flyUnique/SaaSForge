package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.application.ContractSigningIdentityCatalog;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.domain.ContractSigningCapacity;
import io.saasforge.contract.domain.ContractTemplateDefinition;
import io.saasforge.contract.port.ContractTemplatePublicationRepository;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.domain.DocumentTemplateMappingSnapshot;
import io.saasforge.document.domain.DocumentTemplateSnapshot;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamInitializationInstallationService;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationDataScopeDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRolePermissionGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateVersion;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Genuine exporters share one package; owning service reads are isolated at the native source boundary. */
class ArtifactLocalEnvironmentBindingsTest {
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final ReleaseAccess access = access();
    private final NativeMetadataOwner global = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);

    @Test
    void twoPromptsInOnePackageSelectDifferentModelsAndSensitivePermissions() {
        var service = mock(AiPromptInstallationService.class);
        var profiles = mock(AiModelProfileRegistry.class);
        var permissions = mock(IamAccessRepository.class);
        var exporter = new AiPromptPortableArtifactExporter(service, mock(IamAuthenticationService.class), profiles, permissions, json);
        List<PortableArtifact> artifacts = new java.util.ArrayList<>();
        for (int index = 1; index <= 2; index++) {
            String code = "PROMPT_" + index, model = "source-model-" + index, permission = "source:read:" + index;
            var content = new AiPromptInstallationService.Content(new AiPromptInstallationService.UseCaseDefinition(code, AiExecutionMode.SYNC, true, permission, model, true),
                    new AiPromptInstallationService.PromptDefinition("System " + index, "Input", "{}", "{}", new BigDecimal("0.2"), index * 100));
            var prompt = mock(AiPromptTemplate.class); when(prompt.templateVersion()).thenReturn(1);
            when(service.export(any(), any(), eq(code), eq((long) index))).thenReturn(new AiPromptInstallationService.Source(prompt, null, content,
                    AiPromptInstallationService.ConfigurationBoundary.CURRENT_USE_CASE_AT_EXPORT, "a".repeat(64), "b".repeat(64)));
            when(profiles.resolve(access.appId(), model)).thenReturn(new AiModelProfile(model, "provider", "model", index * 4000, 4000));
            var permissionRow = permission(permission, "resource-" + index);
            when(permissions.findPermissionByCode(9L, 7L, permission)).thenReturn(Optional.of(permissionRow));
            artifacts.add(exporter.export(access, request("AI_PROMPT", code, index)));
        }
        assertPackageSlots(artifacts, Set.of("ai.model", "ai.sensitive.permission"));
        for (int index = 0; index < artifacts.size(); index++) {
            var artifact = artifacts.get(index);
            var portable = AiPromptPortableContent.decode(artifact.payloadJson());
            var selected = snapshots(artifact, Map.of("ai.model", new BindingValue.CodeReference(BindingValue.Kind.MODEL_PROFILE, global, "target-model-" + index, "revision"),
                    "ai.sensitive.permission", new BindingValue.PermissionReference(BindingValue.Kind.PERMISSION, global, "target:read:" + index)));
            var nativeContent = portable.toDefinition(ArtifactBindingKeys.values(artifact, selected, portable.bindingSlots().keySet()));
            assertThat(nativeContent.useCase().modelProfileCode()).isEqualTo("target-model-" + index);
            assertThat(nativeContent.useCase().requiredSensitivePermission()).isEqualTo("target:read:" + index);
            var other = artifacts.get(1 - index);
            assertThatThrownBy(() -> ArtifactBindingKeys.values(artifact, snapshots(other, Map.of(
                    "ai.model", selected.values().iterator().next().value())), portable.bindingSlots().keySet())).isInstanceOf(IllegalArgumentException.class);
            var wrongKind = snapshots(artifact, Map.of("ai.model", new BindingValue.PermissionReference(BindingValue.Kind.PERMISSION, global, "target:read"),
                    "ai.sensitive.permission", new BindingValue.PermissionReference(BindingValue.Kind.PERMISSION, global, "target:read")));
            assertThatThrownBy(() -> portable.toDefinition(ArtifactBindingKeys.values(artifact, wrongKind, portable.bindingSlots().keySet())))
                    .hasMessage("AI_PROMPT_PORTABLE_INVALID");
        }
    }

    @Test
    void twoInitializationTemplatesKeepPermissionAndBusinessReferenceSelectionsSeparate() {
        var service = mock(IamInitializationInstallationService.class); var permissions = mock(IamAccessRepository.class);
        var exporter = new IamInitializationPortableArtifactExporter(service, permissions, json);
        List<PortableArtifact> artifacts = new java.util.ArrayList<>();
        for (int index = 1; index <= 2; index++) {
            String code = "INITIALIZATION_" + index, permission = "source:read:" + index;
            var content = new IamInitializationInstallationService.Content(code, code, "Description", "Version", List.of(
                    new IamTenantAppInitializationRoleDefinition("MEMBER", "Member", "INTERNAL", "Role")),
                    List.of(new IamTenantAppInitializationDataScopeDefinition("resource-" + index, DataScopeType.ASSIGNED, "ORG", "source-org-" + index, "Scope")),
                    List.of(new IamTenantAppInitializationRolePermissionGrantDefinition("MEMBER", permission)), List.of());
            var version = mock(IamTenantAppInitializationTemplateVersion.class); when(version.versionNo()).thenReturn(1L);
            when(service.export(any(), any(), eq(code), eq((long) index))).thenReturn(new IamInitializationInstallationService.Source(version, content));
            var permissionRow = permission(permission, "resource-" + index);
            when(permissions.findPermissionByCode(9L, 7L, permission)).thenReturn(Optional.of(permissionRow));
            artifacts.add(exporter.export(access, request("IAM_INITIALIZATION_TEMPLATE", code, index)));
        }
        assertPackageSlots(artifacts, Set.of("iam.permission.0", "iam.scope.binding.0"));
        for (int index = 0; index < artifacts.size(); index++) {
            var artifact = artifacts.get(index); var portable = IamInitializationPortableContent.decode(artifact.payloadJson());
            var local = Map.<String, BindingValue>of("iam.permission.0", new BindingValue.PermissionReference(BindingValue.Kind.PERMISSION, global, "target:read:" + index),
                    "iam.scope.binding.0", new BindingValue.BusinessReference("ORG", "target-org-" + index, IamInitializationPortableContent.scopeSchema(portable.dataScopes().getFirst())));
            var bound = snapshots(artifact, local); var content = portable.toDefinition(ArtifactBindingKeys.values(artifact, bound, portable.bindingSlots().keySet()));
            assertThat(content.rolePermissionGrants().getFirst().permissionCode()).isEqualTo("target:read:" + index);
            assertThat(content.dataScopes().getFirst().bindingId()).isEqualTo("target-org-" + index);
            var raw = new LinkedHashMap<>(bound); var qualified = ArtifactBindingKeys.logicalKey(artifact.ref(), "iam.permission.0");
            raw.put("iam.permission.0", raw.remove(qualified));
            assertThatThrownBy(() -> ArtifactBindingKeys.values(artifact, raw, portable.bindingSlots().keySet())).hasMessage("ARTIFACT_BINDING_SLOT_INVALID");
        }
    }

    @Test
    void twoContractsKeepAllThreeSigningCategoriesAndExactTypedSlotsSeparate() throws Exception {
        var contracts = mock(ContractTemplateInstallationService.class); var documents = mock(DocumentTemplateInstallationService.class);
        var documentExporter = mock(DocumentPortableArtifactExporter.class); var identities = mock(ContractSigningIdentityApplicationService.class);
        var exporter = new ContractPortableArtifactExporter(contracts, documents, documentExporter, identities, json);
        var template = mock(DocumentTemplateSnapshot.class); when(template.templateCode()).thenReturn("DOC"); when(template.templateVersion()).thenReturn("1");
        when(template.templateType()).thenReturn(DocumentTemplateType.PDF_ACROFORM);
        var mapping = mock(DocumentTemplateMappingSnapshot.class); when(mapping.id()).thenReturn(33L); when(mapping.mappingCode()).thenReturn("ACTIVE");
        var documentContent = mock(DocumentTemplateContent.class); when(documentContent.template()).thenReturn(template); when(documentContent.mappings()).thenReturn(List.of(mapping));
        var document = mock(DocumentTemplateInstallationService.Source.class); when(document.content()).thenReturn(documentContent);
        var revision = mock(io.saasforge.document.domain.DocumentTemplateRevision.class); when(revision.id()).thenReturn(32L); when(document.revision()).thenReturn(revision);
        when(documents.describePublicationById(any(), any(), eq(31L), eq(32L))).thenReturn(document);
        var docKey = new ArtifactKey("DOCUMENT_TEMPLATE", "APP", access.appCode(), null, "DOC@1");
        var docArtifact = new PortableArtifact(new ArtifactRef(docKey, "binding-slots.test", "1", "d".repeat(64)), 1, "{}", List.of(), List.of(), List.of(), List.of());
        when(documentExporter.export(any(), any())).thenReturn(docArtifact);
        var catalog = new ContractSigningIdentityCatalog(List.of(entity(101L, "FIRST"), entity(201L, "SECOND")), List.of(),
                List.of(authorization(102L, ContractSigningCapacity.OPERATOR), authorization(202L, ContractSigningCapacity.LEGAL_REPRESENTATIVE)),
                List.of(seal(103L, "FIRST"), seal(203L, "SECOND")));
        when(identities.listCatalog(access.securityContext(), true)).thenReturn(catalog);
        List<PortableArtifact> artifacts = new java.util.ArrayList<>();
        for (int index = 1; index <= 2; index++) {
            String code = "CONTRACT_" + index;
            var definition = new ContractTemplateDefinition(code, code, "GENERIC", "Description", "Version", new ContractTemplateDefinition.DocumentPin(7L, 31L, 32L, 33L),
                    Map.of(), List.of(), List.of(), Map.of(), "Change", new ContractTemplateDefinition.Policy(EsignSignMode.PARALLEL, 7, false),
                    new ContractTemplateDefinition.TargetOptions(List.of(new ContractTemplateDefinition.TargetOption(index * 100L + 1, true)),
                            List.of(new ContractTemplateDefinition.TargetOption(index * 100L + 2, true)), List.of(new ContractTemplateDefinition.TargetOption(index * 100L + 3, true))));
            var publication = mock(ContractTemplatePublicationRepository.Publication.class); when(publication.content()).thenReturn(definition); when(publication.businessVersion()).thenReturn(1);
            when(contracts.describePublication(any(), any(), eq(code), eq((long) index))).thenReturn(publication);
            artifacts.add(exporter.export(access, request("CONTRACT_TEMPLATE", code, index)));
        }
        assertPackageSlots(artifacts, Set.of("signing.entity.0", "signing.signer.0", "signing.seal.0"));
        for (int index = 0; index < artifacts.size(); index++) {
            var artifact = artifacts.get(index); var portable = io.saasforge.common.json.JsonContractSupport.strictMapper().rebuild().findAndAddModules().build()
                    .readValue(artifact.payloadJson(), ContractPortableContent.class);
            var slots = Set.of("signing.entity.0", "signing.signer.0", "signing.seal.0");
            var selected = snapshots(artifact, Map.of("signing.entity.0", signing(BindingValue.Kind.SIGNING_ENTITY, 501 + index),
                    "signing.signer.0", signing(BindingValue.Kind.SIGNING_SIGNER, 601 + index), "signing.seal.0", signing(BindingValue.Kind.SIGNING_SEAL, 701 + index)));
            var content = portable.toDefinition(7L, 41L, 42L, 43L, ArtifactBindingKeys.values(artifact, selected, slots));
            assertThat(content.options().entities().getFirst().referenceId()).isEqualTo(501L + index);
            assertThat(content.options().signers().getFirst().referenceId()).isEqualTo(601L + index);
            assertThat(content.options().seals().getFirst().referenceId()).isEqualTo(701L + index);
            var wrong = snapshots(artifact, Map.of("signing.entity.0", signing(BindingValue.Kind.SIGNING_SIGNER, 501),
                    "signing.signer.0", signing(BindingValue.Kind.SIGNING_SIGNER, 601), "signing.seal.0", signing(BindingValue.Kind.SIGNING_SEAL, 701)));
            assertThatThrownBy(() -> portable.toDefinition(7L, 41L, 42L, 43L, ArtifactBindingKeys.values(artifact, wrong, slots)))
                    .hasMessage("CONTRACT_PORTABLE_CONTENT_INVALID");
        }
    }

    private void assertPackageSlots(List<PortableArtifact> artifacts, Set<String> locals) {
        var roots = artifacts.stream().map(PortableArtifact::ref).toList();
        var bundle = new ReleaseBundle(2, "binding-slots-package", roots, artifacts,
                json.digestValue(Map.of("schemaVersion", 2, "originBundleKey", "binding-slots-package", "roots", roots, "artifacts", artifacts)));
        assertThat(bundle.artifacts()).hasSize(2);
        var keys = artifacts.stream().flatMap(artifact -> artifact.environmentRequirements().stream()).map(requirement -> requirement.logicalKey()).toList();
        assertThat(keys).doesNotHaveDuplicates().hasSize(locals.size() * 2);
        for (var artifact : artifacts) assertThat(artifact.environmentRequirements()).extracting(requirement -> requirement.logicalKey())
                .containsExactlyInAnyOrderElementsOf(locals.stream().map(slot -> ArtifactBindingKeys.logicalKey(artifact.ref(), slot)).toList());
    }
    private Map<String, BindingSnapshot> snapshots(PortableArtifact artifact, Map<String, BindingValue> locals) {
        Map<String, BindingSnapshot> result = new LinkedHashMap<>();
        locals.forEach((slot, value) -> { var key = ArtifactBindingKeys.logicalKey(artifact.ref(), slot); var target = new ResolvedBinding(value, "revision", "a".repeat(64));
            result.put(key, new BindingSnapshot(100L + result.size(), 1, key, target, json.digestValue(target))); });
        return Map.copyOf(result);
    }
    private ExportRequest request(String type, String code, long id) { return new ExportRequest(new ArtifactKey(type, "APP", access.appCode(), null, code), id, "binding-slots.test"); }
    private static BindingValue.SigningReference signing(BindingValue.Kind kind, long id) { return new BindingValue.SigningReference(kind, id); }
    private static IamPermission permission(String code, String resource) {
        var result = mock(IamPermission.class); when(result.permissionCode()).thenReturn(code); when(result.resourceCode()).thenReturn(resource);
        when(result.actionCode()).thenReturn("read"); when(result.permissionType()).thenReturn(IamPermissionType.API); when(result.status()).thenReturn(IamPermissionStatus.ACTIVE);
        when(result.metadataScope()).thenReturn(MetadataScope.GLOBAL); when(result.appId()).thenReturn(null); return result;
    }
    private static ContractSigningIdentityCatalog.SigningEntitySummary entity(long id, String jurisdiction) {
        return new ContractSigningIdentityCatalog.SigningEntitySummary(id, "ENTITY_" + id, "Entity", "***", jurisdiction, "***", "ACTIVE", 0);
    }
    private static ContractSigningIdentityCatalog.SigningAuthorizationSummary authorization(long id, ContractSigningCapacity capacity) {
        return new ContractSigningIdentityCatalog.SigningAuthorizationSummary(id, id - 1, id + 1, capacity, "ACTIVE", null, null, 0);
    }
    private static ContractSigningIdentityCatalog.SealProfileSummary seal(long id, String purpose) {
        return new ContractSigningIdentityCatalog.SealProfileSummary(id, id - 2, "SEAL_" + id, "Seal", purpose, "ACTIVE", 0);
    }
    private static ReleaseAccess access() {
        var context = new SecurityContext(new TenantContext(9L, "tenant", "INTERNAL", "Tenant", 1L), new AppContext(7L, "app", "App", 1L),
                new SecurityActor(PrincipalType.SYS_USER, 11L, "Author", "INTERNAL"), Set.of(), Set.of(), List.of(), "binding-slots").withSessionId(12L);
        return new ReleaseAccess(7L, "app", 9L, new ReleaseActor(PrincipalType.SYS_USER, 11L, null), context);
    }
}
