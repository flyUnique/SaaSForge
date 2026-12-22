package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowImplementationManifest;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicPreprocessTool;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeTargetSource;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Registered local operation identity +SDK/algorithm artifacts +actual server CPU policy; never runs preprocessing. */
public final class FileParsePreprocessNativeTargets implements FileParseFlowNativeTargetSource {
    private static final Set<Class<?>> TOOLS=Set.of(PdfInspectTool.class,PdfNativeTextTool.class,PdfRenderTool.class,ImageNormalizeTool.class,RegionCropTool.class,ZipMemberTool.class);
    private final FileParsePreprocessRegistry operations;
    private final FileParseResourcePolicy cpu;
    private final ExpressionImplementationManifest implementation;
    private final io.saasforge.fileparsing.config.FileParsingProperties properties;
    private final java.util.concurrent.ConcurrentMap<Class<?>,ExpressionImplementationManifest> implementations=new java.util.concurrent.ConcurrentHashMap<>();
    public FileParsePreprocessNativeTargets(FileParsePreprocessRegistry operations,FileParseResourcePolicy cpu,ExpressionImplementationManifest implementation,io.saasforge.fileparsing.config.FileParsingProperties properties) {
        this.operations=Objects.requireNonNull(operations);this.cpu=Objects.requireNonNull(cpu);this.implementation=Objects.requireNonNull(implementation);this.properties=Objects.requireNonNull(properties);
    }
    @Override public boolean supports(FileParseTool tool) {return TOOLS.contains(tool.getClass());}
    @Override public FileParseFlowToolTargetBinding qualify(FileParseFlowCompileRequest request,FileParseFlowNodeDefinition.Tool definition,FileParseTool selected) {
        if(!supports(selected) || !(selected instanceof FileParseAtomicPreprocessTool tool))throw new IllegalArgumentException("FLOW_PREPROCESS_TARGET_UNSUPPORTED");
        Long app=switch(request.scope()) {
            case ExpressionScopeKey.App scoped -> scoped.appId();
            case ExpressionScopeKey.Tenant scoped -> scoped.appId();
            case ExpressionScopeKey.Global ignored -> throw new IllegalArgumentException("FLOW_NATIVE_TARGET_APP_REQUIRED");
        };
        cpu.authorize(app);var operation=operations.require(tool.operation());
        var code=implementations.computeIfAbsent(operation.getClass(),type->FileParseFlowImplementationManifest.complete(implementation,Map.of("native-preprocess",type),Map.of(),
                Map.of("preprocess-resource-policy","sha256:"+Sha256Digests.framed(cpu.digest(),Long.toString(cpu.generation())))));
        var manifest=FileParseFlowImplementationManifest.complete(code,Map.of(),Map.of(),Map.of("preprocess-native-limits","sha256:"+FileParseProductionPreprocessBindings.configurationDigest(properties)));
        return new FileParseFlowToolTargetBinding(app,tool.descriptor().code(),tool.descriptor().version(),CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(definition.parameters())),
                FileParseFlowToolTargetBinding.Kind.PREPROCESS,operation.identity().code(),operation.identity().version(),operation.identity().digest(),operation.identity().digest(),manifest);
    }
}
