package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParseProductionPreprocessBindings;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowImplementationManifest;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeTargetSource;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.util.Map;
import java.util.Objects;

/** Exact local page projection and owned File writer. External strategies require their own qualified target source. */
public final class FileParseExtractionNativeTargets implements FileParseFlowNativeTargetSource {
    private final FileParseResourcePolicy cpu;
    private final ExpressionImplementationManifest implementation;
    public FileParseExtractionNativeTargets(FileParseResourcePolicy cpu,ExpressionImplementationManifest implementation,FileParsingProperties properties) {
        this.cpu=Objects.requireNonNull(cpu);
        this.implementation=FileParseFlowImplementationManifest.complete(Objects.requireNonNull(implementation),
                Map.of("native-page-extraction",FileParseAtomicPageProjection.class,"extraction-output",FileParseExtractionArtifacts.class),Map.of(),
                Map.of("extraction-resource-policy","sha256:"+Sha256Digests.framed(cpu.digest(),Long.toString(cpu.generation())),
                        "extraction-native-limits","sha256:"+FileParseProductionPreprocessBindings.configurationDigest(Objects.requireNonNull(properties))));
    }
    public ExpressionImplementationManifest implementation() {return implementation;}
    @Override public boolean supports(FileParseTool tool) {return tool.getClass()==NativeExtractTool.class;}
    @Override public FileParseFlowToolTargetBinding qualify(FileParseFlowCompileRequest request,FileParseFlowNodeDefinition.Tool definition,FileParseTool tool) {
        if(!supports(tool) || !definition.parameters().isEmpty())throw new IllegalArgumentException("FLOW_NATIVE_EXTRACTION_TARGET_UNSUPPORTED");
        Long app=switch(request.scope()) {
            case ExpressionScopeKey.App scoped -> scoped.appId();
            case ExpressionScopeKey.Tenant scoped -> scoped.appId();
            case ExpressionScopeKey.Global ignored -> throw new IllegalArgumentException("FLOW_NATIVE_TARGET_APP_REQUIRED");
        };
        cpu.authorize(app);var writer=FileParseExtractionArtifacts.outputIdentity();
        return new FileParseFlowToolTargetBinding(app,tool.descriptor().code(),tool.descriptor().version(),CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(definition.parameters())),
                FileParseFlowToolTargetBinding.Kind.PREPROCESS,writer.code(),writer.version(),writer.digest(),writer.digest(),implementation);
    }
}
