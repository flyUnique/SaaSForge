package io.saasforge.fileparsing.support;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.adapter.cache.CaffeineExpressionPlanCache;
import io.saasforge.expression.adapter.cache.ExpressionCacheLimits;
import io.saasforge.expression.application.DefaultExpressionCompiler;
import io.saasforge.expression.application.DefaultExpressionEvaluator;
import io.saasforge.expression.application.ExpressionContextSanitizer;
import io.saasforge.expression.application.ExpressionDigestService;
import io.saasforge.expression.aviator.provider.AviatorSafeV1EvaluatorFactory;
import io.saasforge.expression.aviator.provider.AviatorSafeV1FunctionRegistry;
import io.saasforge.expression.aviator.provider.AviatorSafeV1Provider;
import io.saasforge.expression.aviator.safev1.SafeV1CanonicalEmitter;
import io.saasforge.expression.aviator.safev1.SafeV1Parser;
import io.saasforge.expression.aviator.safev1.SafeV1TypeChecker;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.port.ExpressionMetrics;
import io.saasforge.expression.registry.ExpressionEngineRegistry;
import io.saasforge.expression.runtime.BoundedExpressionExecutor;
import io.saasforge.expression.runtime.ExpressionExecutionLimits;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.support.FileParseToolFlowFixtures;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public final class FileParseToolFlowTestRuntime implements AutoCloseable {
    public static final String EMPTY = "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}";
    public static final String NUMERIC_OUTPUT = "{\"type\":\"object\",\"properties\":{\"nativeTextLength\":{\"type\":\"number\"}},\"required\":[\"nativeTextLength\"],\"additionalProperties\":false}";
    public static final String EVAL = """
            {"type":"EVAL","definition":{"providerCode":"AVIATOR","providerContractVersion":"1","dialectVersion":"SAFE_V1","source":"input.nativeTextLength >= 80"},
            "resultType":"BOOLEAN","inputs":{"nativeTextLength":{"type":"REFERENCE","from":"NODE_OUTPUT","node":"inspect","pointer":"/nativeTextLength"}}}
            """;
    public final AtomicInteger evaluations = new AtomicInteger();
    public final BoundedExpressionExecutor compileExecutor = BoundedExpressionExecutor.compile(ExpressionExecutionLimits.compileDefaults());
    public final BoundedExpressionExecutor evaluateExecutor = BoundedExpressionExecutor.evaluation(ExpressionExecutionLimits.evaluationDefaults());
    public final CaffeineExpressionPlanCache cache = new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);
    public final FileParseFlowExpressionAdapter expressions;
    public final FileParseFlowCompiler compiler;

    public FileParseToolFlowTestRuntime() { this(List.of()); }

    public FileParseToolFlowTestRuntime(List<io.saasforge.expression.port.ExpressionEngineProvider> extraProviders) {
        var provider = new AviatorSafeV1Provider(new AviatorSafeV1EvaluatorFactory(), new SafeV1Parser(), new SafeV1TypeChecker(),
                new SafeV1CanonicalEmitter(), new AviatorSafeV1FunctionRegistry(), new ExpressionDigestService());
        var providers = new java.util.ArrayList<io.saasforge.expression.port.ExpressionEngineProvider>(extraProviders);
        providers.add(provider);
        var registry = ExpressionEngineRegistry.from(providers);
        var metrics = org.mockito.Mockito.mock(ExpressionMetrics.class);
        var nativeCompiler = new DefaultExpressionCompiler(registry, cache, compileExecutor, metrics);
        var nativeEvaluator = new DefaultExpressionEvaluator(registry, cache, new ExpressionContextSanitizer(), compileExecutor, evaluateExecutor, metrics);
        expressions = new FileParseFlowExpressionAdapter(nativeCompiler, (plan, request) -> {
            evaluations.incrementAndGet(); return nativeEvaluator.evaluate(plan, request);
        }, registry);
        compiler = new FileParseFlowCompiler(new FileParseToolRegistry(List.of(
                tool("inspect", EMPTY, NUMERIC_OUTPUT),
                tool("decide", "{\"type\":\"object\",\"properties\":{\"accepted\":{\"type\":\"boolean\"}},\"required\":[\"accepted\"],\"additionalProperties\":false}", EMPTY),
                tool("number", "{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"number\"}},\"required\":[\"value\"],\"additionalProperties\":false}", EMPTY))), expressions);
    }
    public static FileParseTool tool(String name, String input, String output) {
        var old = FileParseToolFlowFixtures.tool("test." + name, "1").descriptor();
        var descriptor = new FileParseToolDescriptor(old.code(), old.version(), old.implementationDigest(), old.allowedStages(), old.supportedTargets(),
                JsonContractSupport.strictMapper().readTree(input), old.parameterSchema(), JsonContractSupport.strictMapper().readTree(output), old.effectClass(),
                new FileParseToolDescriptor.ResourceLimits(4096, 256, 4096, 100, 1), old.supportedContentFailures(), old.replayContract(), old.debugSupport(), old.outputRoles(), old.provenanceContract(),old.retryContract(),old.portGrants());
        return new FileParseTool() {
            @Override public FileParseToolDescriptor descriptor() { return descriptor; }
            @Override public FileParseToolResult execute(FileParseToolInput input, FileParseToolExecutionContext context) { throw new AssertionError("compiler must not execute tools"); }
        };
    }
    public static String node(String id, String tool, String inputs) {
        return "{\"type\":\"TOOL\",\"id\":\"" + id + "\",\"tool\":{\"code\":\"test." + tool + "\",\"version\":\"1\"},\"inputs\":" + inputs + ",\"parameters\":{},\"retry\":{\"maxAttempts\":1}}";
    }
    public static String sequence(String... steps) {
        return "{\"type\":\"SEQUENCE\",\"id\":\"root\",\"steps\":[" + String.join(",", steps)
                + "],\"yield\":{\"type\":\"CONSTANT\",\"value\":true}}";
    }
    public static FileParseFlowCompileRequest request(String body) { return request(body, EMPTY); }
    public static FileParseFlowCompileRequest request(String body, String inputSchema) {
        return new FileParseFlowCompileRequest(FileParseFlowDefinition.parse("{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":" + body + "}"),
                FileParseStageCode.EXTRACT, new FileParseFlowPortSchema(JsonContractSupport.strictMapper().readTree(inputSchema)),
                ExpressionScopeKey.app(21L), "profile-test", 1L, FileParseFlowLimits.defaults(), FileParseFlowCompileRequest.Mode.VALIDATE);
    }
    @Override public void close() { compileExecutor.close(); evaluateExecutor.close(); }
}
