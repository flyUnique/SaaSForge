package io.saasforge.app.metadatarelease;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.application.ExpressionDigestService;
import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionAuthoringProfile;
import io.saasforge.expression.model.ExpressionCapabilities;
import io.saasforge.expression.model.ExpressionCompilation;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionEvaluationReceipt;
import io.saasforge.expression.model.ExpressionEvaluationRequest;
import io.saasforge.expression.model.ExpressionEvaluationResult;
import io.saasforge.expression.model.ExpressionExecutionMode;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEngineProvider;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.expression.registry.ExpressionEngineRegistry;
import io.saasforge.fileparsing.application.profile.FileParseProfileDefinitionValidator;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService.CreateProfileCommand;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService.PublishDraftCommand;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseInputAdapterRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowStageSchema;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.core.type.TypeReference;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Native Profile publication/export/install across real databases and HTTP receivers.
 * Host readiness, the metadata-only Tool and literal Provider are explicit controlled fixtures.
 * No file parse, external extraction, business match or adoption is executed by this test. */
class TwoEnvironmentFileParseToolFlowNativeAcceptanceTest {
    private static final String EMPTY = "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}";
    private static final String TOOL = "fixture.metadata-extract";

    @Test void logicalFlowsAreReboundForEachTargetAndMissingDependenciesCannotBePublished() {
        for (String omitted : List.of("NONE", "TOOL", "PROVIDER", "TARGET")) {
            try (var sourceDatabase = new PostgreSQLContainer("postgres:16-alpine");
                 var targetDatabase = new PostgreSQLContainer("postgres:16-alpine")) {
                sourceDatabase.start();
                targetDatabase.start();
                try (var fixture = new TwoEnvironmentMetadataReleaseFixture(sourceDatabase, targetDatabase,
                        List.of(TwoEnvironmentFileParseNativeAcceptanceTest.FileParseExternalConfiguration.class, FlowMetadataConfiguration.class),
                        Map.of("native.acceptance.omit-flow-dependency", omitted))) {
                    String code = "NATIVE_TOOL_FLOW_" + omitted;
                    var source = fixture.source;
                    var target = fixture.target;
                    for(var environment:List.of(source,target)) {
                        assertThat(environment.bean(io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort.class))
                                .isInstanceOf(io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowArtifactAuthority.class);
                        assertThat(environment.bean(io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository.class))
                                .isInstanceOf(io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.MybatisFileParseFlowPreprocessRepository.class);
                        assertThat(environment.bean(io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeInspectionPort.class))
                                .isInstanceOf(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry.class);
                        assertThat(environment.bean(FileParsePreprocessRegistry.class).requireIdentity(io.saasforge.fileparsing.adapter.preprocess.PdfInspectPreprocessOperation.descriptor())).isNotNull();
                    }
                    assertThat(source.bean(io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.class))
                            .isInstanceOf(io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowRecoveryRepository.class);
                    assertThat(target.bean(io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.class))
                            .isInstanceOf(io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowRecoveryRepository.class);
                    var manager = source.bean(FileParseProfileManagementApplicationService.class);
                    var stages = stages();
                    var created = manager.create(source.caller(source.appId, 1L), new CreateProfileCommand(code, "Native Tool Flow", "native-file-parse-business-fixture",
                            new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1048576, 5, 1000000), stages,
                            JsonContractSupport.strictMapper().readTree(EMPTY), new FileParseProfileDefinition.QualityPolicy(75),
                            new FileParseProfileDefinition.ReviewPolicy(true), new FileParseProfileDefinition.RetentionPolicy(1)));
                    manager.publishDraft(source.caller(source.appId, 1L), new PublishDraftCommand(code, created.draftVersion().orElseThrow().rowVersionNo()));
                    var original = source.bean(FileParseProfileRepository.class).findCurrentPublishedVersion(source.appId, code).orElseThrow();
                    var originalBinding = original.stageConfig().get(2).frozenFlow();
                    assertThat(originalBinding).isNotNull();
                    var access = source.access(source.appId, 1L);
                    var promotion = fixture.promote(List.of(new ExportRequest(new ArtifactKey("FILE_PARSE_PROFILE", "APP", access.appCode(), null, code),
                            original.profileVersionId(), "file-parsing")), "native-tool-flow:" + omitted);
                    var artifact = source.bean(ReleasePromotionService.class).getBundle(access, promotion.sourceBundleId()).artifacts().getFirst();
                    assertThat(artifact.payloadJson()).doesNotContain("frozenFlow", "compilerImplementation", "sourceAppId", "runCaseId");
                    var installation = fixture.bindAll(promotion, source.appId, target.appId);
                    if (!omitted.equals("NONE")) {
                        var preflight = target.bean(io.saasforge.metadatarelease.core.ReleasePreflightService.class)
                                .preflight(target.access(target.appId, 1L), installation);
                        assertThat(preflight.state()).isEqualTo(InstallationState.BLOCKED);
                        assertThat(preflight.validationReport().issues()).extracting(io.saasforge.metadatarelease.core.model.ValidationIssue::code)
                                .contains("FILE_PARSE_PROFILE_TARGET_VALIDATION_FAILED");
                        assertThat(target.bean(FileParseProfileRepository.class).findCurrentPublishedVersion(target.appId, code)).isEmpty();
                        continue;
                    }
                    var state = target.prepare(installation, target.appId);
                    assertThat(state).isEqualTo(InstallationState.READY);
                    target.apply(installation, "native-tool-flow-apply", target.appId);
                    var installed = target.bean(FileParseProfileRepository.class).findCurrentPublishedVersion(target.appId, code).orElseThrow();
                    var binding = installed.stageConfig().get(2).frozenFlow();
                    assertThat(binding).isNotNull();
                    assertThat(installed.profileVersionId()).isNotEqualTo(original.profileVersionId());
                    assertThat(binding.compilerImplementation()).isNotEqualTo(originalBinding.compilerImplementation());
                    assertThat(originalBinding.plan().targetBindings().values()).allSatisfy(pin -> assertThat(pin.consumerAppId()).isEqualTo(source.appId));
                    assertThat(binding.plan().targetBindings().values()).hasSize(2).allSatisfy(pin -> assertThat(pin.consumerAppId()).isEqualTo(target.appId));
                    assertThat(binding.plan().targetBindings().get("first").bindingDigest()).isNotEqualTo(originalBinding.plan().targetBindings().get("first").bindingDigest());
                    assertThat(binding.plan().expressions().values()).allSatisfy(plan -> assertThat(plan.identity().appId()).isEqualTo(target.appId));
                    assertThat(target.bean(FileParseProfileRepository.class).findVersionById(target.otherAppId, installed.profileVersionId())).isEmpty();
                    assertThat(source.bean(FileParseProfileRepository.class).findCurrentPublishedVersion(source.appId, code)).contains(original);
                }
            }
        }
    }

    private static List<StageDefinition> stages() {
        String tool = "{\"type\":\"TOOL\",\"id\":\"first\",\"tool\":{\"code\":\"" + TOOL + "\",\"version\":\"1\"},\"inputs\":{},\"parameters\":{},\"retry\":{\"maxAttempts\":1}}";
        String expression = "{\"type\":\"EVAL\",\"definition\":{\"providerCode\":\"FIXTURE_BOOL\",\"providerContractVersion\":\"1\",\"dialectVersion\":\"LITERAL_V1\",\"source\":\"true\"},\"resultType\":\"BOOLEAN\",\"inputs\":{}}";
        String flow = "{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":{\"type\":\"SWITCH\",\"id\":\"choice\",\"cases\":[{\"code\":\"first\",\"when\":" + expression + ",\"body\":" + tool + "}],\"default\":{\"code\":\"other\",\"body\":" + tool.replace("\"id\":\"first\"", "\"id\":\"other\"") + "}}}";
        Map<String, Object> definition = JsonContractSupport.strictMapper().readValue(flow, new TypeReference<>() { });
        return List.of(stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", 5), stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", 20),
                new StageDefinition(FileParseStageCode.EXTRACT, "flow.extract", "1", "local-only-v1", 35, false, Map.of("flow", definition)),
                stage(FileParseStageCode.NORMALIZE, "builtin.normalize", 10), stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", 10),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", 10), stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", 10));
    }
    private static StageDefinition stage(FileParseStageCode stage, String processor, int weight) {
        return new StageDefinition(stage, processor, stage == FileParseStageCode.BUSINESS_MATCH ? "2" : "1", "local-only-v1", weight, false, Map.of());
    }
    private static boolean omitted(Environment environment, String kind) {
        return "native-target".equals(environment.getProperty("saasforge.env")) && kind.equals(environment.getProperty("native.acceptance.omit-flow-dependency"));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FlowMetadataConfiguration {
        @Bean FileParseToolRegistry fixtureFlowTools(Environment environment) {
            if (omitted(environment, "TOOL")) return new FileParseToolRegistry(List.of());
            var schema = JsonContractSupport.strictMapper().readTree(EMPTY);
            var descriptor = new FileParseToolDescriptor(TOOL, "1", new ExpressionDigestService().sha256(environment.getProperty("saasforge.env")).substring(7),
                    Set.of(FileParseStageCode.EXTRACT), Set.of(FileParseExecutionTarget.IN_PROCESS), schema, schema, schema,
                    FileParseToolDescriptor.EffectClass.LOCAL_ARTIFACT, new FileParseToolDescriptor.ResourceLimits(4096, 256, 4096, 100, 1), Set.of(),
                    FileParseToolDescriptor.ReplayContract.NATIVE_FACT_VERIFY, Set.of(FileParseDebugRecords.Mode.PARSE_COMPARE), Set.of(FileParseArtifactRole.EXTRACTED_JSON), "fixture-metadata/v1",new FileParseToolDescriptor.RetryContract(Set.of(),1,false,false),Set.of(FileParseToolDescriptor.PortGrant.ARTIFACT_WRITE));
            return new FileParseToolRegistry(List.of(new FileParseTool() {
                @Override public FileParseToolDescriptor descriptor() { return descriptor; }
                @Override public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult execute(
                        io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput input,
                        io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext context) { throw new AssertionError("metadata validation cannot execute tools"); }
            }));
        }
        @Bean @Conditional(ProviderAvailable.class) ExpressionEngineProvider fixtureFlowBooleanProvider() { return new LiteralBooleanProvider(); }
        @Bean FileParseFlowPublicationAdmission fixtureFlowPublicationAdmission(FileParseToolRegistry tools, ExpressionCompiler compiler,
                ExpressionEvaluator evaluator, ExpressionEngineRegistry providers, Environment environment) {
            var schema = new FileParseFlowPortSchema(JsonContractSupport.strictMapper().readTree(EMPTY));
            var contract = new FileParseFlowStageSchema("fixture.extract-contract", "1", "a".repeat(64), FileParseStageCode.EXTRACT, schema, schema);
            var manifest = new ExpressionImplementationManifest(Map.of("fixture-compiler", new ExpressionDigestService().sha256(environment.getProperty("saasforge.env"))), Map.of(), Map.of());
            return new FileParseFlowPublicationAdmission(new FileParseFlowCompiler(tools, new FileParseFlowExpressionAdapter(compiler, evaluator, providers)),
                    stage -> { if (stage != FileParseStageCode.EXTRACT) throw new IllegalArgumentException("fixture StageContract unavailable"); return contract; },
                    (stage, target, plan) -> { if (target != FileParseExecutionTarget.IN_PROCESS) throw new IllegalStateException("fixture host target mismatch"); }, manifest,
                    (request, plan) -> {
                        if(omitted(environment,"TARGET"))return Map.of();
                        Long appId=switch(request.scope()) {
                            case io.saasforge.expression.model.ExpressionScopeKey.App app -> app.appId();
                            case io.saasforge.expression.model.ExpressionScopeKey.Tenant tenant -> tenant.appId();
                            case io.saasforge.expression.model.ExpressionScopeKey.Global ignored -> throw new IllegalArgumentException("fixture target requires App");
                        };
                        var targets=new java.util.LinkedHashMap<String,io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding>();
                        var digest=new ExpressionDigestService().sha256("fixture-native-target:"+environment.getProperty("saasforge.env")).substring(7);
                        for(var node:io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex.of(plan.definition().body()).values())
                            if(node instanceof io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Tool tool)
                                targets.put(tool.id(),new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding(appId,
                                        tool.tool().code(),tool.tool().version(),io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(tool.parameters())),
                                        io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding.Kind.PREPROCESS,"fixture-native-target","1",digest,digest,manifest));
                        return Map.copyOf(targets);
                    });
        }
        @Bean FileParseProfileDefinitionValidator fileParseProfileDefinitionValidator(FileParseBusinessHandlerRegistry handlers, FileParseProcessorRegistry processors,
                FileParseExecutionPolicyRegistry routes, FileParseInputAdapterRegistry inputs, FileParsingProperties properties, FileParseProjectionTransformRegistry transforms,
                FileParsePreprocessRegistry preprocess, ObjectProvider<FileParseProfileRepository> profiles, FileParseFlowPublicationAdmission flows) {
            return new FileParseProfileDefinitionValidator(handlers, processors, routes, inputs, properties, transforms, preprocess, profiles::getObject, Optional.of(flows));
        }
        @Bean("fileParseFlowExtractHost") FileParseStageProcessor fixtureFlowHostMetadata() {
            var descriptor = FileParseProcessorDescriptor.builder("flow.extract", "1", FileParseStageCode.EXTRACT)
                    .inputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE)).outputRoles(Set.of(FileParseArtifactRole.EXTRACTED_JSON))
                    .safeParameters(JsonContractSupport.strictMapper().readTree("{\"type\":\"object\",\"properties\":{\"flow\":{\"type\":\"object\"}},\"required\":[\"flow\"],\"additionalProperties\":false}")).build();
            return new FileParseStageProcessor() {
                @Override public FileParseProcessorDescriptor descriptor() { return descriptor; }
                @Override public long maximumInputBytes() { return 1048576; }
                @Override public long maximumOutputBytes() { return 262144; }
                @Override public io.saasforge.fileparsing.core.stage.FileParseProcessorResult execute(io.saasforge.fileparsing.core.stage.FileParseProcessorContext context) {
                    throw new AssertionError("metadata validation cannot execute a Flow Host");
                }
            };
        }
    }
    static class ProviderAvailable implements Condition {
        @Override public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) { return !omitted(context.getEnvironment(), "PROVIDER"); }
    }
    private static final class LiteralBooleanProvider implements ExpressionEngineProvider {
        private final ExpressionDigestService digests = new ExpressionDigestService();
        @Override public ExpressionProviderDescriptor descriptor() {
            var policy = new ExpressionPolicy("FIXTURE_LITERAL_V1", ExpressionTrustLevel.UNTRUSTED_AUTHOR, Set.of("input"), Set.of(), ExpressionHardLimits.defaults());
            return new ExpressionProviderDescriptor(new ExpressionProviderCoordinates("FIXTURE_BOOL", "1", "LITERAL_V1"), "FIXTURE_LITERAL_V1", "fixture-1",
                    Optional.of(new ExpressionAuthoringProfile(policy, Set.of("LITERAL"), ExpressionExecutionMode.IN_PROCESS_SYNCHRONOUS)),
                    new ExpressionCapabilities(Set.of(ExpectedResultType.BOOLEAN), true, Set.of(), new ExpressionImplementationManifest(Map.of("fixture-bool", "sha256:" + "a".repeat(64)), Map.of(), Map.of())));
        }
        @Override public ExpressionCompilation compile(ExpressionCompileRequest request) {
            if (!Set.of("true", "false").contains(request.definition().source()) || request.expectedResultType() != ExpectedResultType.BOOLEAN) throw new IllegalArgumentException("fixture literal required");
            var plan = new PublishedExpressionPlan(request.definition(), request.contextSchema(), request.policy(), "fixture-1", "FIXTURE_LITERAL_V1",
                    digests.normalizedExpressionDigest(request.definition().source()), digests.functionRegistryDigest(request.policy().allowedFunctions()),
                    digests.contextSchemaDigest(request.contextSchema()), digests.policyDigest(request.policy()), ExpectedResultType.BOOLEAN);
            return new ExpressionCompilation(plan, rehydrate(plan), List.of());
        }
        @Override public CompiledExpression rehydrate(PublishedExpressionPlan plan) { return new Literal(descriptor().coordinates(), plan.normalizedExpressionDigest(), plan.policyDigest(), Boolean.valueOf(plan.definition().source())); }
        @Override public ExpressionEvaluationResult evaluate(CompiledExpression compiled, ExpressionEvaluationRequest request) {
            var literal = (Literal) compiled;
            return new ExpressionEvaluationResult(literal.value(), new ExpressionEvaluationReceipt("FIXTURE_BOOL", "LITERAL_V1", "FIXTURE_LITERAL_V1", literal.normalizedExpressionDigest(), literal.policyDigest(), 0, "SUCCESS"));
        }
    }
    private record Literal(ExpressionProviderCoordinates coordinates, String normalizedExpressionDigest, String policyDigest, Boolean value) implements CompiledExpression {
        @Override public int estimatedWeightBytes() { return 128; }
    }
}
