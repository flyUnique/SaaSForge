package io.saasforge.fileparsing.adapter.tooldebug;

import io.saasforge.ai.application.NativeAiModelTurnService;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.expression.port.ExpressionProviderDescriptorResolver;
import io.saasforge.fileparsing.adapter.ai.ToolDebugAiRequests;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseOcrNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.transform.NormalizeCandidateTool;
import io.saasforge.fileparsing.adapter.toolflow.transform.ProjectionTransformTool;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugContext;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Standalone owner adapters bind to the exact catalog tools and their shared contracts. */
public final class BuiltinToolDebugOperations {
    public record ExecutionPolicy(io.saasforge.fileparsing.config.FileParsingProperties properties,io.saasforge.ai.port.AiNativeModelTargetResolver aiModels,
            io.saasforge.ocr.application.SynchronousOcrRecognitionService ocrSynchronous,java.time.Clock clock) {
        public ExecutionPolicy {java.util.Objects.requireNonNull(properties).validate();java.util.Objects.requireNonNull(clock);}
        public ExecutionPolicy(io.saasforge.fileparsing.config.FileParsingProperties properties,io.saasforge.ai.port.AiNativeModelTargetResolver aiModels,
                io.saasforge.ocr.application.SynchronousOcrRecognitionService ocrSynchronous){this(properties,aiModels,ocrSynchronous,java.time.Clock.systemUTC());}
    }
    public record Dependencies(FileParsePreprocessRegistry preprocess, FileParseProjectionTransformRegistry transforms,
            FileParseResourceAdmission resources, FileParseResourcePolicy cpu, FileParseResourceCalls calls,
            FileParseOcrNativeTargets ocrTargets, io.saasforge.ocr.port.OcrExecutionProfileCatalog ocrProfiles, OcrNativeRecognitionRepository ocrFacts, NativeOcrRecognitionService ocr,
            FileParseAiNativeTargets aiTargets, AiUseCaseRepository useCases, ToolDebugAiRequests requests, AiNativeModelRepository aiFacts, NativeAiModelTurnService ai,
            ExpressionCompiler compiler, ExpressionEvaluator evaluator, ExpressionProviderDescriptorResolver expressionProviders, io.saasforge.ocr.port.OcrNativeIdentityLookup ocrIdentityLookup, io.saasforge.ai.port.AiNativeIdentityLookup aiIdentityLookup, ObjectMapper json,ExecutionPolicy policy) {
        public Dependencies(FileParsePreprocessRegistry preprocess,FileParseProjectionTransformRegistry transforms,FileParseResourceAdmission resources,FileParseResourcePolicy cpu,FileParseResourceCalls calls,
                FileParseOcrNativeTargets ocrTargets,io.saasforge.ocr.port.OcrExecutionProfileCatalog ocrProfiles,OcrNativeRecognitionRepository ocrFacts,NativeOcrRecognitionService ocr,
                FileParseAiNativeTargets aiTargets,AiUseCaseRepository useCases,ToolDebugAiRequests requests,AiNativeModelRepository aiFacts,NativeAiModelTurnService ai,
                ExpressionCompiler compiler,ExpressionEvaluator evaluator,ExpressionProviderDescriptorResolver expressionProviders,io.saasforge.ocr.port.OcrNativeIdentityLookup ocrIdentityLookup,io.saasforge.ai.port.AiNativeIdentityLookup aiIdentityLookup,ObjectMapper json) {
            this(preprocess,transforms,resources,cpu,calls,ocrTargets,ocrProfiles,ocrFacts,ocr,aiTargets,useCases,requests,aiFacts,ai,compiler,evaluator,expressionProviders,ocrIdentityLookup,aiIdentityLookup,json,
                    new ExecutionPolicy(new io.saasforge.fileparsing.config.FileParsingProperties(),null,null));
        }
        public io.saasforge.fileparsing.config.FileParsingProperties properties(){return policy.properties();}
    }
    private BuiltinToolDebugOperations() { }
    /** Binds only the exact registered builtin objects; extensions require an explicit adapter. */
    public static List<ToolDebugOperation> create(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry registry, Dependencies dependencies) {
        return registry.list().stream().filter(BuiltinToolDebugOperations::isBuiltin)
                .<ToolDebugOperation>map(tool -> new Operation(tool, dependencies)).toList();
    }
    /** Native truth belongs to the Run, and remains queryable after executable versions are removed. */
    public static java.util.Optional<ToolDebugOperation.NativeReconciliation> reconcileNative(Dependencies ports,ToolDebugContext context) {
        String code=context.run().toolCode();
        if(!Set.of("document.ai-extract","document.ocr-extract","document.layout-extract").contains(code))return java.util.Optional.empty();
        return java.util.Optional.of(ToolDebugNativeOperations.reconcile(ports,code,context));
    }
    private static boolean isBuiltin(FileParseTool tool) {
        if (!"1".equals(tool.descriptor().version())) return false;
        return switch (tool.descriptor().code()) {
            case "pdf.inspect" -> tool.getClass() == io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfInspectTool.class;
            case "pdf.native-text" -> tool.getClass() == io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfNativeTextTool.class;
            case "pdf.render" -> tool.getClass() == io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfRenderTool.class;
            case "image.normalize" -> tool.getClass() == io.saasforge.fileparsing.adapter.toolflow.preprocess.ImageNormalizeTool.class;
            case "region.crop" -> tool.getClass() == io.saasforge.fileparsing.adapter.toolflow.preprocess.RegionCropTool.class;
            case "zip.member" -> tool.getClass() == io.saasforge.fileparsing.adapter.toolflow.preprocess.ZipMemberTool.class;
            case "document.inspect-page" -> tool.getClass() == io.saasforge.fileparsing.adapter.toolflow.extract.DocumentInspectPageTool.class;
            case "document.native-extract" -> tool.getClass() == io.saasforge.fileparsing.adapter.toolflow.extract.NativeExtractTool.class;
            case "document.ocr-extract" -> tool.getClass() == io.saasforge.fileparsing.adapter.toolflow.extract.OcrExtractTool.class;
            case "document.layout-extract" -> tool.getClass() == io.saasforge.fileparsing.adapter.toolflow.extract.LayoutExtractTool.class;
            case "document.ai-extract" -> tool.getClass() == io.saasforge.fileparsing.adapter.toolflow.extract.MultimodalExtractTool.class;
            case "candidate.collect-pages" -> tool.getClass() == io.saasforge.fileparsing.adapter.toolflow.extract.CollectPagesTool.class;
            case "candidate.normalize" -> tool.getClass() == NormalizeCandidateTool.class;
            case "expression.eval" -> tool.getClass() == io.saasforge.fileparsing.adapter.toolflow.expression.ExpressionEvalTool.class;
            case "builtin.clean", "builtin.map", "builtin.aggregate" -> tool.getClass() == ProjectionTransformTool.class;
            default -> false;
        };
    }
    private static final class Operation implements ToolDebugOperation {
        private final FileParseTool original;
        private final Dependencies ports;
        private final FileParseToolDescriptor descriptor;
        private final Capability capability;
        Operation(FileParseTool original, Dependencies ports) {
            this.original = original; this.ports = ports; var old = original.descriptor(); String code = old.code();
            boolean pure = code.startsWith("builtin.") || code.startsWith("candidate.") || code.equals("expression.eval");
            boolean ai = code.equals("document.ai-extract"); boolean ocr = code.equals("document.ocr-extract") || code.equals("document.layout-extract");
            var parameters = (ObjectNode) old.parameterSchema();
            if (ai || ocr) { ((ObjectNode) parameters.path("properties")).remove("executionProfile"); parameters.withArray("required").removeAll(); if (code.equals("document.layout-extract")) parameters.withArray("required").add("layoutRules"); }
            if(code.equals("region.crop")){((ObjectNode)parameters.path("properties")).remove("regionCode");parameters.withArray("required").add("rectangle");}
            var input = pure ? code.equals("expression.eval") ? FileParseToolSchemas.jsonObject()
                    : FileParseToolSchemas.object(Map.of(code.equals("candidate.collect-pages") || code.equals("builtin.aggregate") ? "candidates" : "candidate",
                        code.equals("candidate.collect-pages") || code.equals("builtin.aggregate") ? FileParseToolSchemas.array(FileParseToolSchemas.jsonObject(), 10000, null) : FileParseToolSchemas.jsonObject()),
                        Set.of(code.equals("candidate.collect-pages") || code.equals("builtin.aggregate") ? "candidates" : "candidate"))
                    : FileParseToolSchemas.object(Map.of("pageIndex", FileParseToolSchemas.integer(0,9999), "memberOrder", FileParseToolSchemas.integer(0,9999)),
                        code.equals("zip.member") ? Set.of("memberOrder") : Set.of());
            descriptor = old;
            Set<String> types = pure ? Set.of() : code.startsWith("pdf.") ? Set.of("application/pdf") : code.equals("zip.member") ? Set.of("application/zip")
                    : code.equals("document.native-extract") ? Set.of("application/pdf","text/plain","application/json","text/csv")
                    : code.equals("document.inspect-page") ? Set.of("application/pdf","text/plain","application/json","text/csv","image/jpeg","image/png","image/webp")
                    : code.equals("image.normalize") || code.equals("region.crop") ? Set.of("image/jpeg","image/png","image/webp")
                    : Set.of("application/pdf","image/jpeg","image/png","image/webp");
            String unavailable = (ports.resources()==null || ports.cpu()==null || ports.calls()==null) ? "TOOL_DEBUG_RESOURCE_RUNTIME_UNAVAILABLE"
                    : !pure && ports.preprocess()==null ? "TOOL_DEBUG_PREPROCESS_UNAVAILABLE"
                    : ai && (ports.aiTargets()==null || ports.requests()==null || ports.aiFacts()==null || ports.aiIdentityLookup()==null || ports.ai()==null || ports.policy().aiModels()==null) ? "TOOL_DEBUG_AI_UNAVAILABLE"
                    : ocr && (ports.ocrTargets()==null || ports.ocrProfiles()==null || ports.ocrFacts()==null || ports.ocrIdentityLookup()==null || ports.ocr()==null || ports.policy().ocrSynchronous()==null) ? "TOOL_DEBUG_OCR_UNAVAILABLE"
                    : code.equals("expression.eval") && (ports.compiler()==null || ports.evaluator()==null || ports.expressionProviders()==null) ? "TOOL_DEBUG_EXPRESSION_UNAVAILABLE" : null;
            capability = new Capability(code,descriptor.version(),descriptor.implementationDigest(),unavailable==null,unavailable,pure?code.equals("expression.eval")?"EXPRESSION":"JSON":"FILE",
                    types,Math.min(20971520,ports.properties().getMaxInputBytes()),input,parameters,ai || code.equals("document.layout-extract"),ai?Set.of("AI"):ocr?Set.of("OCR"):Set.of());
        }
        @Override public FileParseToolDescriptor descriptor() { return descriptor; }
        @Override public Capability capability() { return capability; }
        @Override public JsonNode freeze(SecurityContext current, JsonNode input, JsonNode parameters, JsonNode execution) {
            if(original instanceof io.saasforge.fileparsing.port.toolflow.FileParseExpressionEvaluationTool expression
                    && !expression.resultType().name().equals(execution.path("resultType").asString()))throw new IllegalArgumentException("TOOL_DEBUG_EXPRESSION_RESULT_TYPE_INVALID");
            return ToolDebugNativeOperations.freeze(ports,descriptor.code(),current,input,parameters,execution);
        }
        /** The owner deadline covers queueing and input preparation; the tool call has its own bound. */
        @Override public java.time.Duration executionTimeout(JsonNode frozenExecution) {
            var value=frozenExecution.path("_frozenLimits").path("timeoutMillis");
            if(!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue()<1 || value.longValue()>300000)
                throw new IllegalArgumentException("TOOL_DEBUG_TIMEOUT_INVALID");
            return java.time.Duration.ofMillis(value.longValue());
        }
        @Override public List<Target> targets(SecurityContext current,String kind) { return ToolDebugNativeOperations.targets(ports,current,kind); }
        @Override public NativeReconciliation reconcileNative(ToolDebugContext context){return ToolDebugNativeOperations.reconcile(ports,descriptor.code(),context);}
        @Override public JsonNode execute(ToolDebugContext context,JsonNode input,JsonNode parameters,JsonNode execution) {
            if (!capability.supported()) throw new IllegalArgumentException(capability.unavailableReason());
            ToolDebugLimits.verify(ports,descriptor.code(),input,parameters,execution);
            if(java.time.Duration.between(context.run().createdAt(),context.run().deadline()).toMillis()>execution.path("_frozenLimits").path("timeoutMillis").longValue())throw new IllegalArgumentException("TOOL_DEBUG_DEADLINE_DRIFT");
            context.inputFile().ifPresent(file->{if(file.sizeBytes()>execution.path("_frozenLimits").path("maximumInputBytes").longValue())throw new IllegalArgumentException("TOOL_DEBUG_INPUT_LIMIT");});
            return ToolDebugLocalOperations.admitted(ports,context,() -> descriptor.code().equals("document.ai-extract") || descriptor.code().equals("document.ocr-extract") || descriptor.code().equals("document.layout-extract")
                    ? ToolDebugLocalOperations.executeExternal(ports,original,context,input,parameters,execution)
                    : ToolDebugLocalOperations.execute(ports,original,context,input,parameters,execution));
        }
    }
}
