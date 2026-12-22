package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.port.AiModelDeploymentRevisionPort;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.security.PrincipalType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ModelProfileBindingResolver implements EnvironmentBindingResolver {
    private static final NativeMetadataOwner DEPLOYMENT_OWNER = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);
    private final AiModelProfileRegistry profiles;
    private final AiModelProfileCapabilityResolver capabilities;
    private final AiModelDeploymentRevisionPort deployments;
    private final AiModelProfileCatalogRepository catalog;
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();

    public ModelProfileBindingResolver(AiModelProfileRegistry profiles, AiModelProfileCapabilityResolver capabilities,
            AiModelDeploymentRevisionPort deployments, AiModelProfileCatalogRepository catalog) {
        this.profiles = Objects.requireNonNull(profiles, "profiles must not be null");
        this.capabilities = Objects.requireNonNull(capabilities, "capabilities must not be null");
        this.deployments = Objects.requireNonNull(deployments, "deployments must not be null");
        this.catalog = Objects.requireNonNull(catalog, "catalog must not be null");
    }
    @Override public java.util.Set<String> requiredPermissions() { return java.util.Set.of("ai:use-case:read"); }
    @Override public BindingValue.Kind kind() { return BindingValue.Kind.MODEL_PROFILE; }

    @Override
    public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        var access = scope.access();
        requirePermission(access);
        Contract contract = contract(requirement);
        List<BindingCandidate> available = new ArrayList<>();
        for (var profile : profiles.listAvailable(access.appId()).stream().sorted(java.util.Comparator.comparing(p -> p.code())).toList()) {
            if (!query.search().isEmpty() && !profile.code().contains(query.search()) && !profile.modelName().contains(query.search())) continue;
            try {
                AiResolvedModelProfile resolved = capabilities.resolve(access.appId(), profile.code());
                if (!profile.code().equals(resolved.profile().code()) || !compatible(contract, resolved)) continue;
                String revision = revision(access, resolved);
                String label = profile.code() + " / " + profile.modelName();
                available.add(new BindingCandidate(new BindingValue.CodeReference(kind(), owner(access, profile.code()), profile.code(), revision),
                        label.length() <= 256 ? label : profile.code(), revision));
            } catch (IllegalArgumentException exception) {
                // A registered profile without a usable deployment is not a binding candidate.
            }
        }
        return BindingCandidatePage.slice(available, query);
    }

    @Override
    public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var access = scope.access();
        requirePermission(access);
        if (!(value instanceof BindingValue.CodeReference reference) || reference.kind() != kind())
            throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_MISMATCH");
        if (!owner(access, reference.code()).equals(reference.owner())) throw new IllegalArgumentException("RELEASE_TARGET_MODEL_OWNER_INVALID");
        var resolved = capabilities.resolve(access.appId(), reference.code());
        if (!reference.code().equals(resolved.profile().code())) throw new IllegalArgumentException("RELEASE_TARGET_MODEL_IDENTITY_MISMATCH");
        if (!compatible(contract(requirement), resolved)) throw new IllegalArgumentException("RELEASE_TARGET_MODEL_INCOMPATIBLE");
        String revision = revision(access, resolved);
        if (!reference.version().equals(revision)) throw new IllegalArgumentException("RELEASE_TARGET_MODEL_REVISION_MISMATCH");
        return new ResolvedBinding(value, revision, json.digestValue(Map.of("modelRevision", revision, "appId", access.appId().toString())));
    }

    @Override
    public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding binding) {
        var access = scope.access();
        try {
            var current = resolve(scope, requirement, binding.value());
            return new ValidationReport(current.equals(binding) ? List.of() : List.of(new ValidationIssue(
                    "RELEASE_TARGET_MODEL_CHANGED", requirement.logicalKey(), "value")), current.targetEvidenceDigest());
        } catch (IllegalArgumentException exception) {
            return new ValidationReport(List.of(new ValidationIssue("RELEASE_TARGET_MODEL_UNAVAILABLE", requirement.logicalKey(), "value")),
                    json.digestValue("RELEASE_TARGET_MODEL_UNAVAILABLE"));
        }
    }

    public String currentRevision(ReleaseAccess access, String profileCode) {
        return currentRevision(access, profileCode, access.operationTenantId(), deployments::revision);
    }

    /** Native Agent publication revalidates the SDK's actual deployment target. */
    public String currentAgentRevision(ReleaseAccess access, NativeMetadataOwner owner, String profileCode) {
        Long tenantId = owner.tenantId() == null ? access.operationTenantId() : owner.tenantId();
        return currentRevision(access, profileCode, tenantId, deployments::agentRevision);
    }

    private String currentRevision(ReleaseAccess access, String profileCode, Long tenantId, AiModelDeploymentRevisionPort deployment) {
        requirePermission(access);
        var resolved = capabilities.resolve(access.appId(), profileCode);
        if (!Objects.equals(profileCode, resolved.profile().code()))
            throw new IllegalArgumentException("RELEASE_TARGET_MODEL_IDENTITY_MISMATCH");
        return revision(access, resolved, tenantId, deployment);
    }

    private NativeMetadataOwner owner(ReleaseAccess access, String code) {
        return catalog.find(access.appId(), code).isPresent()
                ? new NativeMetadataOwner(MetadataScope.APP, access.appId(), null) : DEPLOYMENT_OWNER;
    }

    private String revision(ReleaseAccess access, AiResolvedModelProfile resolved) {
        return revision(access, resolved, access.operationTenantId(), deployments);
    }

    private String revision(ReleaseAccess access, AiResolvedModelProfile resolved, Long tenantId, AiModelDeploymentRevisionPort deployment) {
        var profile = resolved.profile();
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("code", profile.code()); fields.put("providerCode", profile.providerCode()); fields.put("modelName", profile.modelName());
        fields.put("maxInputTokens", profile.maxInputTokens()); fields.put("maxOutputTokens", profile.maxOutputTokens());
        fields.put("inputModalities", profile.inputModalities().stream().map(Enum::name).sorted().toList());
        fields.put("imageInputTokenReserve", profile.imageInputTokenReserve()); fields.put("audioInputTokenReserve", profile.audioInputTokenReserve());
        fields.put("capabilities", resolved.supportedCapabilities().stream().map(Enum::name).sorted().toList());
        String deploymentRevision = deployment.revision(access.appId(), tenantId, profile.code());
        if (deploymentRevision == null || !deploymentRevision.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("RELEASE_TARGET_MODEL_DEPLOYMENT_REVISION_INVALID");
        fields.put("deploymentRevision", deploymentRevision);
        var managed = catalog.find(access.appId(), profile.code());
        if (managed.isPresent()) {
            var row = managed.orElseThrow();
            if (!row.enabled() || !Objects.equals(row.appId(), access.appId()))
                throw new IllegalArgumentException("RELEASE_TARGET_MODEL_UNAVAILABLE");
            fields.put("modelAppId", row.appId().toString());
            fields.put("modelVersion", row.versionNo().toString());
        }
        return json.digestValue(fields);
    }

    private Contract contract(EnvironmentRequirement requirement) {
        try {
            JsonNode node = mapper.readTree(requirement.contractJson());
            Set<String> fields = Set.of("schemaVersion", "inputModalities", "requiredCapabilities", "minimumInputTokens", "minimumOutputTokens");
            if (!node.isObject() || node.size() != fields.size()) throw invalidContract();
            node.propertyNames().iterator().forEachRemaining(field -> { if (!fields.contains(field)) throw invalidContract(); });
            if (integer(node, "schemaVersion") != 1) throw invalidContract();
            Set<AiInputModality> modalities = strings(node, "inputModalities").stream().map(AiInputModality::valueOf)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            if (modalities.isEmpty()) throw invalidContract();
            Set<AiProviderCapability> required = strings(node, "requiredCapabilities").stream().map(AiProviderCapability::valueOf)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            return new Contract(modalities, required, integer(node, "minimumInputTokens"), integer(node, "minimumOutputTokens"));
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("RELEASE_TARGET_MODEL_CONTRACT_INVALID", exception);
        }
    }

    private static List<String> strings(JsonNode node, String field) {
        JsonNode array = node.get(field);
        if (array == null || !array.isArray() || array.size() > 16) throw invalidContract();
        List<String> values = new ArrayList<>();
        for (JsonNode item : array) {
            if (!item.isTextual() || item.textValue().isBlank() || values.contains(item.textValue())) throw invalidContract();
            values.add(item.textValue());
        }
        return values;
    }
    private static int integer(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 1) throw invalidContract();
        return value.intValue();
    }
    private static boolean compatible(Contract contract, AiResolvedModelProfile target) {
        return target.profile().inputModalities().containsAll(contract.modalities())
                && target.supportedCapabilities().containsAll(contract.capabilities())
                && target.profile().maxInputTokens() >= contract.minimumInputTokens()
                && target.profile().maxOutputTokens() >= contract.minimumOutputTokens();
    }
    private static void requirePermission(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasPermission("ai:use-case:read"))
            throw new IllegalArgumentException("RELEASE_TARGET_MODEL_DENIED");
    }
    private static IllegalArgumentException invalidContract() { return new IllegalArgumentException("RELEASE_TARGET_MODEL_CONTRACT_INVALID"); }
    private record Contract(Set<AiInputModality> modalities, Set<AiProviderCapability> capabilities,
            int minimumInputTokens, int minimumOutputTokens) { }
}
