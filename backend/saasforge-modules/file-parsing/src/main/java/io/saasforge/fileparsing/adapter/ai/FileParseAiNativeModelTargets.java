package io.saasforge.fileparsing.adapter.ai;

import io.saasforge.ai.core.AiManagedModelProfile;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiNativeModelTargetResolver;
import io.saasforge.ai.port.AiNativeProviderBinding;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.application.ExpressionImplementationDigests;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** Exact APP catalog configuration versions; property defaults and latest aliases never qualify a native call. */
public final class FileParseAiNativeModelTargets implements AiNativeModelTargetResolver {
    private final AiModelProfileCatalogRepository catalog;
    private final AiModelProfileCapabilityResolver capabilities;
    private final Map<String, Provider> providers = new ConcurrentHashMap<>();
    public FileParseAiNativeModelTargets(AiModelProfileCatalogRepository catalog, AiModelProfileCapabilityResolver capabilities) {
        this.catalog = Objects.requireNonNull(catalog); this.capabilities = Objects.requireNonNull(capabilities);
    }
    @Override public Binding resolve(Long sourceAppId, String profileCode, String profileVersion) {
        require(sourceAppId != null && sourceAppId > 0 && profileCode != null && profileVersion != null);
        String code = AiManagedModelProfile.requireCode(profileCode); require(code.equals(profileCode));
        var row = catalog.find(sourceAppId, code).orElseThrow(FileParseAiNativeModelTargets::unavailable);
        require(sourceAppId.equals(row.appId()) && code.equals(row.code()) && row.enabled() && row.versionNo().toString().equals(profileVersion));
        var resolved = capabilities.resolve(sourceAppId, code);
        require(resolved != null && resolved.profile().equals(row.settings().toProfile(code, resolved.provider().providerCode())));
        var nativeBinding = resolved.provider().nativeBinding().orElseThrow(FileParseAiNativeModelTargets::unavailable);
        require(nativeBinding.providerCode().equals(resolved.provider().providerCode()));
        var provider = providers.computeIfAbsent(nativeBinding.providerCode(), ignored -> qualify(resolved.provider(), nativeBinding));
        require(provider.instance() == resolved.provider() && provider.binding().equals(nativeBinding));
        String digest = Sha256Digests.framed("file-parse-ai-native-catalog/v1", sourceAppId.toString(), row.id().toString(), row.versionNo().toString(),
                nativeBinding.schemaVersion(), nativeBinding.providerCode(), nativeBinding.configurationDigest(),
                JsonContractSupport.canonicalJson(JsonContractSupport.strictMapper().valueToTree(provider.artifacts())), JavaRuntime.DIGEST,
                String.join(",", resolved.supportedCapabilities().stream().map(Enum::name).sorted().toList()));
        return new Binding(resolved, digest);
    }
    private static Provider qualify(AiModelProvider provider, AiNativeProviderBinding binding) {
        var artifacts = new TreeMap<String, String>();
        artifacts.put("native-target-adapter", ExpressionImplementationDigests.artifact(FileParseAiNativeModelTargets.class));
        artifacts.put("actual-provider", ExpressionImplementationDigests.artifact(provider.getClass()));
        artifacts.put("saasforge-common", ExpressionImplementationDigests.artifact(Sha256Digests.class));
        artifacts.put("expression-core", ExpressionImplementationDigests.artifact(ExpressionImplementationDigests.class));
        binding.implementationDependencies().forEach((name, type) -> artifacts.put("provider-sdk-" + name, ExpressionImplementationDigests.artifact(type)));
        return new Provider(provider, binding, Map.copyOf(artifacts));
    }
    private record Provider(AiModelProvider instance, AiNativeProviderBinding binding, Map<String, String> artifacts) { }
    private static final class JavaRuntime {
        private static final String DIGEST = ExpressionImplementationDigests.javaRuntime();
    }
    private static void require(boolean valid) { if (!valid) throw unavailable(); }
    private static IllegalArgumentException unavailable() { return new IllegalArgumentException("FLOW_AI_NATIVE_TARGET_UNAVAILABLE"); }
}
