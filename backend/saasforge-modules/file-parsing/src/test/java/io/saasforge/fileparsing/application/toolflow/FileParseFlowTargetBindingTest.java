package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowStageSchema;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.support.FileParseToolFlowFixtures;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Controlled native target metadata only; publication never executes a Tool or provider. */
class FileParseFlowTargetBindingTest {
    private static final String HASH = "a".repeat(64);
    private static final ExpressionImplementationManifest IMPLEMENTATION = new ExpressionImplementationManifest(
            Map.of("test-source", "sha256:" + HASH), Map.of(), Map.of());

    @Test void everyStaticNativeNodeIncludingUnusedFallbackMustHaveAnExactScopedTargetPin() {
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var base = FileParseToolFlowFixtures.descriptor("test.native", "1", FileParseToolDescriptor.EffectClass.EXTERNAL_CALL,
                    FileParseStageCode.EXTRACT, FileParseToolDescriptor.ReplayContract.NATIVE_FACT_VERIFY);
            var descriptor = new FileParseToolDescriptor(base.code(), base.version(), base.implementationDigest(), base.allowedStages(), base.supportedTargets(),
                    base.inputSchema(), base.parameterSchema(), io.saasforge.common.json.JsonContractSupport.strictMapper().readTree(
                    "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"value\":{\"type\":\"string\",\"maxLength\":16}},\"required\":[\"value\"]}"),
                    base.effectClass(), base.resourceLimits(), base.supportedContentFailures(), base.replayContract(), base.debugSupport(), base.outputRoles(),
                    base.provenanceContract(), base.retryContract(), java.util.Set.of(FileParseToolDescriptor.PortGrant.AI, FileParseToolDescriptor.PortGrant.PREPROCESS));
            var calls = new AtomicInteger();
            var tool = new FileParseTool() {
                public FileParseToolDescriptor descriptor() { return descriptor; }
                public FileParseToolResult execute(FileParseToolInput input, FileParseToolExecutionContext context) {
                    calls.incrementAndGet(); throw new AssertionError("publication cannot execute native work");
                }
            };
            var compiler = new FileParseFlowCompiler(new FileParseToolRegistry(List.of(tool)), runtime.expressions);
            String body = """
                    {"type":"FALLBACK","id":"choose","attempts":[
                      {"code":"first","body":{"type":"TOOL","id":"primary","tool":{"code":"test.native","version":"1"},"inputs":{},"parameters":{},"retry":{"maxAttempts":1}}},
                      {"code":"second","body":{"type":"TOOL","id":"backup","tool":{"code":"test.native","version":"1"},"inputs":{},"parameters":{},"retry":{"maxAttempts":1}}}],
                     "continueOn":{"qualityRejected":true,"contentReasons":[]}}
                    """;
            var request = FileParseToolFlowTestRuntime.request(body);
            var schema = new FileParseFlowPortSchema(io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("{\"type\":\"object\"}"));
            var contract = new FileParseFlowStageSchema("test.extract", "1", HASH, FileParseStageCode.EXTRACT, request.inputSchema(), schema);
            var closed = new FileParseFlowPublicationAdmission(compiler, stage -> contract, (stage, target, plan) -> { }, IMPLEMENTATION);
            assertThatThrownBy(() -> closed.freeze(request)).hasMessageContaining("TARGET_BINDING");
            var partial = new FileParseFlowPublicationAdmission(compiler, stage -> contract, (stage, target, plan) -> { }, IMPLEMENTATION,
                    (source, plan) -> Map.of("primary", pin(21L, HASH)));
            assertThatThrownBy(() -> partial.freeze(request)).hasMessageContaining("TARGET_BINDING");
            var complete = new FileParseFlowPublicationAdmission(compiler, stage -> contract, (stage, target, plan) -> { }, IMPLEMENTATION,
                    (source, plan) -> Map.of("primary", pin(21L, HASH), "backup", pin(21L, "b".repeat(64))));
            var frozen = complete.freeze(request);
            assertThat(frozen.plan().targetBindings()).containsOnlyKeys("primary", "backup");
            assertThat(frozen.plan().digest()).isNotEqualTo(compiler.compile(request).digest());
            var wrongApp = new FileParseFlowPublicationAdmission(compiler, stage -> contract, (stage, target, plan) -> { }, IMPLEMENTATION,
                    (source, plan) -> Map.of("primary", pin(22L, HASH), "backup", pin(22L, "b".repeat(64))));
            assertThatThrownBy(() -> wrongApp.freeze(request)).hasMessageContaining("TARGET_BINDING");
            var original = pin(21L, HASH);
            var auxiliaryOnly = new FileParseFlowToolTargetBinding(original.consumerAppId(), original.toolCode(), original.toolVersion(), original.parametersDigest(),
                    FileParseFlowToolTargetBinding.Kind.PREPROCESS, original.targetCode(), original.targetVersion(), original.targetDefinitionDigest(), original.bindingDigest(), original.implementation());
            var missingVendor = new FileParseFlowPublicationAdmission(compiler, stage -> contract, (stage, target, plan) -> { }, IMPLEMENTATION,
                    (source, plan) -> Map.of("primary", auxiliaryOnly, "backup", auxiliaryOnly));
            assertThatThrownBy(() -> missingVendor.freeze(request)).hasMessageContaining("TARGET_BINDING");
            assertThat(calls).hasValue(0);
        }
    }

    private static FileParseFlowToolTargetBinding pin(long app, String binding) {
        return new FileParseFlowToolTargetBinding(app, "test.native", "1",
                io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(
                        io.saasforge.common.json.JsonContractSupport.strictMapper().createObjectNode()),
                FileParseFlowToolTargetBinding.Kind.AI, "model-profile", "1", HASH, binding, IMPLEMENTATION);
    }
}
