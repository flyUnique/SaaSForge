package io.saasforge.fileparsing.application.flow;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.preprocess.FileParseInputRecipeProfiles;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseDefinitionRoutingContext;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.transform.FileParseCleaningRules;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRoutingProvider;
import io.saasforge.fileparsing.port.FileParseRoutingProvider.Release;
import io.saasforge.fileparsing.port.FileParseRoutingProvider.ReleaseRef;
import io.saasforge.fileparsing.port.FileParseRoutingProvider.Route;
import tools.jackson.databind.ObjectMapper;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/** Selects and checks business routing releases at the owning saasforge boundaries. */
public final class FileParseRoutingConfiguration {
    public static final String JOB_PAYLOAD_KEY = "documentRoutingRelease";
    private final Map<ProviderKey, FileParseRoutingProvider> providers;
    private final Supplier<FileParseProfileRepository> profiles;
    private final Supplier<FileParseProcessorRegistry> processors;
    private final FileParseExecutionPolicyRegistry policies;
    private final FileParseProjectionTransformRegistry transforms;
    private final ObjectMapper mapper;

    public FileParseRoutingConfiguration(Collection<FileParseRoutingProvider> providers,
            Supplier<FileParseProfileRepository> profiles, Supplier<FileParseProcessorRegistry> processors,
            FileParseExecutionPolicyRegistry policies, FileParseProjectionTransformRegistry transforms, ObjectMapper mapper) {
        Map<ProviderKey, FileParseRoutingProvider> indexed = new LinkedHashMap<>();
        for (FileParseRoutingProvider provider : providers) {
            ProviderKey identity = new ProviderKey(provider.code(), provider.version());
            if (indexed.putIfAbsent(identity, provider) != null) {
                throw new IllegalArgumentException("duplicate routing provider " + identity);
            }
        }
        this.providers = Map.copyOf(indexed);
        this.profiles = Objects.requireNonNull(profiles);
        this.processors = Objects.requireNonNull(processors);
        this.policies = Objects.requireNonNull(policies);
        this.transforms = Objects.requireNonNull(transforms);
        this.mapper = Objects.requireNonNull(mapper);
    }

    public void validateEntry(List<StageDefinition> stages) {
        providerStage(stages).ifPresent(stage -> {
            provider(stage.safeParameters());
            if (stages.stream().noneMatch(s -> !s.skipped() && s.stageCode() == FileParseStageCode.CLEAN)) {
                throw new IllegalArgumentException("business-routed entry requires an active CLEAN stage");
            }
        });
    }

    /** Used by the business publication service before activating a new release. */
    public void validateRelease(FileParseProfileVersion entry, Release release) {
        if (!entry.appId().equals(release.reference().appId()) || entry.status() != FileParseProfileVersion.Status.PUBLISHED
                || providerStage(entry.stageConfig()).isEmpty()) {
            throw new IllegalArgumentException("routing release requires a published business-routed entry in the same App");
        }
        validateEntry(entry.stageConfig());
        var repository = profiles.get();
        Map<ProfileKey, FileParseProfileVersion> checked = new LinkedHashMap<>();
        for (Route route : release.routes()) {
            FileParseCleaningRules.validate(route.cleaning());
            checked.computeIfAbsent(new ProfileKey(route.profileCode(), route.profileVersionNo()), key -> {
                var target = requireTarget(repository, entry.appId(), key.code(), key.version());
                verifyBusinessTarget(entry, target);
                return target;
            });
        }
    }

    public Optional<Map<String, String>> pinForSubmission(FileParseProfileVersion entry, Long tenantId) {
        return providerStage(entry.stageConfig()).map(stage -> {
            var key = identity(stage.safeParameters());
            ReleaseRef reference = requireReleaseInApp(provider(key).currentRelease(entry.appId(), tenantId), entry.appId());
            return Map.of("providerCode", key.code(), "providerVersion", key.version(),
                    "appId", reference.appId().toString(), "version", reference.version(), "digest", reference.digest());
        });
    }

    BoundRelease readBoundRelease(FileParseExecutionScope scope, FileParseProfileVersion entry, Object persistedBinding) {
        var stage = providerStage(entry.stageConfig())
                .orElseThrow(() -> new IllegalArgumentException("entry Profile does not use business routing"));
        return readBoundRelease(scope, stage.safeParameters(), persistedBinding);
    }

    BoundRelease readBoundRelease(FileParseExecutionScope scope, Map<String, Object> parameters, Object persistedBinding) {
        ProviderKey key = identity(parameters);
        var saved = mapper.valueToTree(persistedBinding);
        if (!saved.isObject() || saved.size() != 5 || !key.code().equals(saved.path("providerCode").asText())
                || !key.version().equals(saved.path("providerVersion").asText())
                || !scope.sourceAppId().toString().equals(saved.path("appId").asText())) {
            throw new FileParseStageExecutionException("FILE_PARSE_ROUTING_RELEASE_BINDING_INVALID", false);
        }
        ReleaseRef reference = new ReleaseRef(scope.sourceAppId(), saved.path("version").asText(), saved.path("digest").asText());
        FileParseRoutingProvider provider = provider(key);
        Release release = provider.readRelease(scope.sourceAppId(), scope.tenantId(), reference.version());
        if (release == null || !reference.equals(release.reference())) {
            throw new FileParseStageExecutionException("FILE_PARSE_ROUTING_RELEASE_UNAVAILABLE", false);
        }
        return new BoundRelease(provider, release);
    }

    void verifyBusinessTarget(FileParseProfileVersion entry, FileParseProfileVersion target) {
        var extract = requireExtraction(target, policies);
        processors.get().require(extract.processorCode(), extract.processorVersion(), FileParseExecutionTarget.IN_PROCESS);
        FileParseInputRecipeProfiles.requireSource(entry.inputPolicy(), entry.stageConfig(), target.stageConfig(), mapper);
        var clean = transforms.effectiveStage(entry, target, FileParseStageCode.CLEAN);
        if (clean == null || !"document.rule-clean".equals(clean.processorCode())
                || !"1".equals(clean.processorVersion()) || !clean.safeParameters().isEmpty()) {
            throw new IllegalArgumentException("routing target requires effective document.rule-clean@1 with empty parameters");
        }
    }

    static FileParseProfileVersion requireTarget(FileParseProfileRepository profiles, Long appId, String code, int version) {
        var target = profiles.findVersion(appId, code, version)
                .orElseThrow(() -> new IllegalArgumentException("target profile version is unavailable"));
        if (!appId.equals(target.appId()) || target.status() != FileParseProfileVersion.Status.PUBLISHED
                || profiles.findProfile(appId, code).filter(row -> row.status() == FileParseProfile.Status.ACTIVE).isEmpty()) {
            throw new IllegalArgumentException("target profile is unavailable in current App");
        }
        return target;
    }

    static StageDefinition requireExtraction(FileParseProfileVersion target, FileParseExecutionPolicyRegistry policies) {
        var extraction = target.stageConfig().stream().filter(stage -> stage.stageCode() == FileParseStageCode.EXTRACT
                && !stage.skipped()).findFirst().orElseThrow(() -> new IllegalArgumentException("target profile requires extraction configuration"));
        if ("document.routed-extract".equals(extraction.processorCode())) {
            throw new IllegalArgumentException("target profile cannot recursively route extraction");
        }
        var targets = policies.require(extraction.routePolicyCode()).targetsForDefinition(
                new FileParseDefinitionRoutingContext(target.appId(), FileParseStageCode.EXTRACT,
                        target.inputPolicy(), extraction.safeParameters()));
        if (targets == null || targets.isEmpty() || targets.stream().anyMatch(type -> type != FileParseExecutionTarget.IN_PROCESS)) {
            throw new IllegalArgumentException("document units require a registered in-process extraction target");
        }
        return extraction;
    }

    private static Optional<StageDefinition> providerStage(List<StageDefinition> stages) {
        return stages.stream().filter(stage -> !stage.skipped() && stage.stageCode() == FileParseStageCode.ROUTE
                && "document.route".equals(stage.processorCode()) && "1".equals(stage.processorVersion())
                && usesProvider(stage.safeParameters())).findFirst();
    }

    static boolean usesProvider(Map<String, Object> parameters) {
        return parameters.containsKey("providerCode") || parameters.containsKey("providerVersion");
    }

    private static ProviderKey identity(Map<String, Object> parameters) {
        if (!parameters.keySet().equals(java.util.Set.of("providerCode", "providerVersion"))
                || !(parameters.get("providerCode") instanceof String code)
                || !(parameters.get("providerVersion") instanceof String version)) {
            throw new IllegalArgumentException("business routing requires explicit providerCode and providerVersion");
        }
        return new ProviderKey(code, version);
    }

    private FileParseRoutingProvider provider(Map<String, Object> parameters) {
        return provider(identity(parameters));
    }

    private FileParseRoutingProvider provider(ProviderKey key) {
        return Optional.ofNullable(providers.get(key))
                .orElseThrow(() -> new IllegalArgumentException("routing provider is not registered: " + key));
    }

    private static ReleaseRef requireReleaseInApp(ReleaseRef reference, Long appId) {
        if (reference == null || !appId.equals(reference.appId())) {
            throw new IllegalArgumentException("active routing release is unavailable in current App");
        }
        return reference;
    }

    record BoundRelease(FileParseRoutingProvider provider, Release release) {}

    private record ProfileKey(String code, int version) {}

    private record ProviderKey(String code, String version) {
        private ProviderKey {
            if (code == null || !code.matches("[a-z][a-z0-9_.-]{0,79}")
                    || version == null || !version.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,79}")) {
                throw new IllegalArgumentException("invalid routing provider identity");
            }
        }
    }
}
