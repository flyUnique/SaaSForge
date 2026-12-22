package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParseProductionPreprocessBindings;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicies;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceRegistration;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowImplementationManifest;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeTargetSource;
import io.saasforge.fileparsing.port.toolflow.FileParseOcrTargetEquivalence;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.OcrProfileSelection;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrNativeProviderBinding;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Exact server-owned OCR route. Qualification reads metadata only; no permit, File or supplier IO. */
public final class FileParseOcrNativeTargets implements FileParseFlowNativeTargetSource {
    public record Resolved(OcrNativeRecognitionCall.Target target, FileParseResourcePolicy resource,
            ExpressionImplementationManifest implementation) { }
    private record ProviderBinding(OcrNativeProviderBinding source, ExpressionImplementationManifest implementation) { }
    private final OcrExecutionProfileRegistry profiles;
    private final OcrProviderRegistry providers;
    private final FileParseResourcePolicy cpu;
    private final List<FileParseResourceRegistration> registrations;
    private final FileParsingProperties properties;
    private final Map<String,ProviderBinding> implementations;
    private final FileParseOcrTargetEquivalence equivalence;

    public FileParseOcrNativeTargets(OcrExecutionProfileRegistry profiles,OcrProviderRegistry providers,FileParseResourcePolicy cpu,
            ExpressionImplementationManifest implementation,List<FileParseResourceRegistration> registrations,FileParsingProperties properties) {
        this(profiles, providers, cpu, implementation, registrations, properties, check -> false);
    }

    public FileParseOcrNativeTargets(OcrExecutionProfileRegistry profiles, OcrProviderRegistry providers, FileParseResourcePolicy cpu,
            ExpressionImplementationManifest implementation, List<FileParseResourceRegistration> registrations,
            FileParsingProperties properties, FileParseOcrTargetEquivalence equivalence) {
        this.equivalence = Objects.requireNonNull(equivalence);
        this.profiles=Objects.requireNonNull(profiles);this.providers=Objects.requireNonNull(providers);this.cpu=Objects.requireNonNull(cpu);
        this.registrations=List.copyOf(registrations);this.properties=Objects.requireNonNull(properties);
        var indexed=new LinkedHashMap<String,ProviderBinding>();
        for(String code:providers.providerCodes())providers.require(code).nativeBinding().ifPresent(binding->{
            if(!code.equals(binding.providerCode()))throw unavailable();
            var dependencies=new LinkedHashMap<String,Class<?>>();
            dependencies.put("ocr-actual-provider",providers.require(code).getClass());
            binding.implementationDependencies().forEach((name,type)->dependencies.put("ocr-provider-sdk-"+name,type));
            indexed.put(code,new ProviderBinding(binding,FileParseFlowImplementationManifest.complete(implementation,dependencies,Map.of(),Map.of())));
        });
        this.implementations=Map.copyOf(indexed);
    }
    @Override public boolean supports(FileParseTool tool) {return tool.getClass()==OcrExtractTool.class || tool.getClass()==LayoutExtractTool.class;}
    public Resolved resolve(Long appId,Map<String,Object> parameters,FileParseTool tool) {
        if(!supports(tool) || !parameters.keySet().equals(tool.getClass()==LayoutExtractTool.class?Set.of("executionProfile","layoutRules"):Set.of("executionProfile")))throw unavailable();
        var json=JsonContractSupport.strictMapper().valueToTree(parameters);var selection=json.path("executionProfile");
        if(!selection.isObject() || selection.size()!=2 || !selection.path("code").isString() || !selection.path("version").isString())throw unavailable();
        var profile=profiles.freeze(appId,new OcrProfileSelection(selection.path("code").asString(),selection.path("version").asString()));
        var registered=implementations.get(profile.providerCode());
        if(registered==null || !providers.require(profile.providerCode()).nativeBinding().equals(java.util.Optional.of(registered.source())))throw unavailable();
        cpu.authorize(appId);
        var resource=FileParseResourcePolicies.resolve(appId,"ocr",profile.providerCode(),profile.code()+"."+profile.version(),registrations,properties);
        var manifest=FileParseFlowImplementationManifest.complete(registered.implementation(),Map.of(),Map.of(),Map.of(
                "ocr-provider-configuration","sha256:"+registered.source().configurationDigest(),"ocr-profile","sha256:"+profile.digest(),
                "ocr-resource-policy","sha256:"+Sha256Digests.framed(resource.digest(),Long.toString(resource.generation())),
                "extraction-resource-policy","sha256:"+Sha256Digests.framed(cpu.digest(),Long.toString(cpu.generation())),
                "extraction-native-limits","sha256:"+FileParseProductionPreprocessBindings.configurationDigest(properties)));
        return new Resolved(new OcrNativeRecognitionCall.Target(OcrRecognitionType.GENERAL_TEXT,profile,Sha256Digests.framed(manifest.digest())),resource,manifest);
    }
    public Resolved resolvePinned(Long appId, Map<String, Object> parameters, FileParseTool tool,
            FileParseFlowToolTargetBinding pin) {
        var current = resolve(appId, parameters, tool);
        requirePin(appId, parameters, tool, pin, current);
        if (pin.bindingDigest().equals(current.target().bindingDigest()) && pin.implementation().equals(current.implementation())) {
            return current;
        }
        var check = historicalReplacement(appId, pin, current);
        if (!equivalence.permits(check)) throw unavailable();
        var original = new OcrNativeRecognitionCall.Target(current.target().recognitionType(), current.target().executionProfile(),
                Sha256Digests.framed(pin.implementation().digest()));
        return new Resolved(original, current.resource(), pin.implementation());
    }

    /** Verify the replacement through the normal qualifier without granting any historical execution. */
    public FileParseOcrTargetEquivalence.Check qualifyHistoricalReplacement(Long appId, Map<String, Object> parameters,
            FileParseTool tool, FileParseFlowToolTargetBinding pin, String expectedProviderDigest) {
        var current = resolve(appId, parameters, tool);
        requirePin(appId, parameters, tool, pin, current);
        if (!("sha256:" + expectedProviderDigest).equals(current.implementation().configuration().get("ocr-provider-configuration"))
                || pin.bindingDigest().equals(current.target().bindingDigest())) throw unavailable();
        return historicalReplacement(appId, pin, current);
    }

    private static void requirePin(Long appId, Map<String, Object> parameters, FileParseTool tool,
            FileParseFlowToolTargetBinding pin, Resolved current) {
        var profile = current.target().executionProfile();
        String parametersDigest = CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(parameters));
        if (!appId.equals(pin.consumerAppId()) || pin.kind() != FileParseFlowToolTargetBinding.Kind.OCR
                || !pin.toolCode().equals(tool.descriptor().code()) || !pin.toolVersion().equals(tool.descriptor().version())
                || !pin.parametersDigest().equals(parametersDigest) || !pin.targetCode().equals(profile.code())
                || !pin.targetVersion().equals(profile.version()) || !pin.targetDefinitionDigest().equals(profile.digest())) throw unavailable();
    }

    private FileParseOcrTargetEquivalence.Check historicalReplacement(Long appId, FileParseFlowToolTargetBinding pin, Resolved current) {
        var profile = current.target().executionProfile();
        if (!"huawei".equals(profile.providerCode()) || !providers.require(profile.providerCode()).requiresManagedCredentialProof()
                || !nonProviderConfiguration(pin.implementation()).equals(nonProviderConfiguration(current.implementation()))) throw unavailable();
        var original = new OcrNativeRecognitionCall.Target(current.target().recognitionType(), profile,
                Sha256Digests.framed(pin.implementation().digest()));
        if (!pin.bindingDigest().equals(original.bindingDigest())) throw unavailable();
        return new FileParseOcrTargetEquivalence.Check(appId, profile.code(), profile.version(), profile.digest(),
                pin.toolCode(), pin.toolVersion(), pin.parametersDigest(), original.bindingDigest(), pin.implementation().digest(),
                current.target().bindingDigest(), current.implementation().digest());
    }

    private static Map<String, String> nonProviderConfiguration(ExpressionImplementationManifest manifest) {
        var policy = new LinkedHashMap<>(manifest.configuration());
        policy.remove("ocr-provider-configuration");
        return policy;
    }

    @Override public boolean matchesPinned(FileParseFlowCompileRequest request, FileParseFlowNodeDefinition.Tool definition,
            FileParseTool tool, FileParseFlowToolTargetBinding expected) {
        try {
            resolvePinned(appId(request), definition.parameters(), tool, expected);
            return true;
        } catch (IllegalArgumentException rejected) {
            if (!"FLOW_OCR_PROVIDER_BINDING_UNAVAILABLE".equals(rejected.getMessage())) throw rejected;
            return false;
        }
    }

    private static Long appId(FileParseFlowCompileRequest request) {
        return switch (request.scope()) {
            case ExpressionScopeKey.App scoped -> scoped.appId();
            case ExpressionScopeKey.Tenant scoped -> scoped.appId();
            case ExpressionScopeKey.Global ignored -> throw new IllegalArgumentException("FLOW_NATIVE_TARGET_APP_REQUIRED");
        };
    }

    @Override public FileParseFlowToolTargetBinding qualify(FileParseFlowCompileRequest request,
            FileParseFlowNodeDefinition.Tool definition, FileParseTool tool) {
        Long app = appId(request);
        var resolved=resolve(app,definition.parameters(),tool);var profile=resolved.target().executionProfile();
        return new FileParseFlowToolTargetBinding(app,tool.descriptor().code(),tool.descriptor().version(),
                CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(definition.parameters())),FileParseFlowToolTargetBinding.Kind.OCR,
                profile.code(),profile.version(),profile.digest(),resolved.target().bindingDigest(),resolved.implementation());
    }
    private static IllegalArgumentException unavailable() {return new IllegalArgumentException("FLOW_OCR_PROVIDER_BINDING_UNAVAILABLE");}
}
