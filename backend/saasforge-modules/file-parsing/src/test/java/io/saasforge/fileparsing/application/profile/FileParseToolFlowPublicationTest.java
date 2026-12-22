package io.saasforge.fileparsing.application.profile;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowStageSchema;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFrozenFlowBinding;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.node;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseToolFlowPublicationTest {
    @Test void freezesRepairFlowSeparatelyAndPortableContentDropsItsServerBinding() {
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var fixtures = new FileParseProfilePublisherTest();
            var original = fixtures.validDefinition(21L, "repair-flow", 1, fixtures.outputSchema());
            var normalized = original.stages().get(3);
            var definition = original.withStage(3, new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(
                    normalized.stageCode(), normalized.processorCode(), normalized.processorVersion(), normalized.routePolicyCode(), 0, true, normalized.safeParameters()));
            var round = Map.of("code", "r1", "processorCode", "flow.extract", "processorVersion", "1", "parameters",
                    Map.of("flow", request(node("inspect", "inspect", "{}")).definition().toJson()));
            var match = definition.stages().get(4);
            definition = definition.withStage(4, new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(
                    match.stageCode(), match.processorCode(), match.processorVersion(), match.routePolicyCode(), match.weight() + normalized.weight(), false,
                    Map.of("repair", Map.of("rounds", java.util.List.of(round)))));
            var ready = new AtomicInteger();
            var admission = admission(runtime, (stage, target, plan) -> { assertThat(stage).isEqualTo(FileParseStageCode.EXTRACT); ready.incrementAndGet(); });
            var json = io.saasforge.common.json.JsonContractSupport.strictMapper();
            var validator = new FileParseProfileDefinitionValidator(null, null, null, null, new io.saasforge.fileparsing.config.FileParsingProperties(),
                    io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(json), null, null, java.util.Optional.of(admission));
            var frozen = validator.freezeImplementations(definition);
            var binding = json.valueToTree(frozen.stages().get(4).safeParameters()).at("/repair/rounds/0/frozenFlow");
            assertThat(binding.isObject()).as("each actual repair round owns its server-frozen EXTRACT flow").isTrue();
            assertThat(binding.path("plan").path("stageCode").asString()).isEqualTo("EXTRACT");
            assertThat(ready).hasValue(1); assertThat(runtime.evaluations).hasValue(0);
            var published = io.saasforge.fileparsing.core.profile.FileParseProfileVersion.published(21L, frozen.profileCode(), 1,
                    frozen.businessHandlerCode(), frozen, "a".repeat(64));
            var selectedRound = io.saasforge.fileparsing.core.quality.PostQualityConfiguration.rounds(frozen.stages().get(4)).getFirst();
            assertThat(admission.verifyRepair(published, selectedRound)).isEqualTo(selectedRound.frozenFlow().plan());
            var retiredSnapshot=(tools.jackson.databind.node.ObjectNode)json.valueToTree(published);retiredSnapshot.put("status","RETIRED");
            var retired=json.treeToValue(retiredSnapshot,io.saasforge.fileparsing.core.profile.FileParseProfileVersion.class);
            var retiredRound=io.saasforge.fileparsing.core.quality.PostQualityConfiguration.rounds(retired.stageConfig().get(4)).getFirst();
            assertThat(admission.verifyRepair(retired,retiredRound)).isEqualTo(selectedRound.frozenFlow().plan());
            var modifiedPolicy = (tools.jackson.databind.node.ObjectNode) json.valueToTree(frozen.stages().get(4).safeParameters());
            ((tools.jackson.databind.node.ObjectNode) modifiedPolicy.at("/repair/rounds/0/frozenFlow/compilerImplementation/codeArtifacts")).remove("file-parsing");
            var modified = frozen.withStage(4, io.saasforge.fileparsing.core.quality.PostQualityConfiguration.withPolicy(frozen.stages().get(4),
                    json.convertValue(modifiedPolicy, new tools.jackson.core.type.TypeReference<Map<String, Object>>() { })));
            assertThatThrownBy(() -> admission.validate(modified)).isInstanceOf(IllegalArgumentException.class);
            var portable = FileParseProfileInstallationService.Content.of(frozen);
            assertThat(json.valueToTree(portable.stages().get(4).safeParameters()).at("/repair/rounds/0/frozenFlow").isMissingNode()).isTrue();
            assertThat(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(json.valueToTree(portable.stages().get(4).safeParameters())))
                    .isEqualTo(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(json.valueToTree(definition.stages().get(4).safeParameters())));
            var unfrozen = definition;
            assertThatThrownBy(() -> io.saasforge.fileparsing.core.profile.FileParseProfileVersion.published(21L, "repair-flow", 1,
                    unfrozen.businessHandlerCode(), unfrozen, "a".repeat(64))).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new FileParseProfileInstallationService.Content(frozen.profileCode(), frozen.displayName(), frozen.businessHandlerCode(),
                    frozen.inputPolicy(), frozen.stages(), frozen.outputSchema(), frozen.qualityPolicy(), frozen.reviewPolicy(), frozen.retentionPolicy()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void freezesEveryExactDependencyAndRequiresActualHostReadinessWithoutRunningTools() {
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var ready = new AtomicInteger();
            var admission = admission(runtime, (stage, target, plan) -> {
                assertThat(stage).isEqualTo(FileParseStageCode.EXTRACT);
                assertThat(target).isEqualTo(FileParseExecutionTarget.IN_PROCESS);
                ready.incrementAndGet();
            });
            var request = request(node("inspect", "inspect", "{}"));
            var binding = admission.freeze(request);
            assertThat(binding.definitionDigest()).isEqualTo(request.definition().digest());
            assertThat(binding.plan().tools()).hasSize(1);
            assertThat(binding.stageContractDigest()).hasSize(64);
            assertThat(binding.stageContract().code()).isEqualTo("test.extract");
            assertThat(ready).hasValue(1);
            assertThat(runtime.evaluations).hasValue(0);
        }
    }

    @Test void unusedFallbackStillRequiresItsExactBackupDependency() {
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var admission = admission(runtime, (stage, target, plan) -> { });
            String fallback = "{\"id\":\"fallback\",\"type\":\"FALLBACK\",\"attempts\":[{\"code\":\"first\",\"body\":"
                    + node("inspect", "inspect", "{}") + "},{\"code\":\"backup\",\"body\":" + node("backup", "missing", "{}")
                    + "}],\"continueOn\":{\"qualityRejected\":true,\"contentReasons\":[]}}";
            assertThatThrownBy(() -> admission.freeze(request(fallback))).isInstanceOf(IllegalArgumentException.class);
            assertThat(runtime.evaluations).hasValue(0);
        }
    }

    @Test void suppliedFrozenBindingsAreVerifiedAgainstCurrentServerMetadata() {
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var admission = admission(runtime, (stage, target, plan) -> { });
            var request = request(node("inspect", "inspect", "{}"));
            var binding = admission.freeze(request);
            var tampered = new FileParseFrozenFlowBinding(binding.schemaVersion(), binding.compilerVersion(), binding.compilerImplementation(),
                    binding.definitionDigest(), "b".repeat(64), new FileParseFrozenFlowBinding.StageContractReference(
                            binding.stageContract().code(), binding.stageContract().version(), binding.stageContract().implementationDigest(), "b".repeat(64)), binding.plan());
            assertThatThrownBy(() -> admission.verify(request, tampered)).isInstanceOf(IllegalArgumentException.class);
            assertThat(admission.verify(request, binding)).isEqualTo(binding);
        }
    }

    @Test void aSuppliedBindingCannotDropTheActualFlowCompilerAndRuntimeArtifactClosure() {
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var admission = admission(runtime, (stage, target, plan) -> { });
            var request = request(node("inspect", "inspect", "{}"));
            var binding = admission.freeze(request);
            var code = new java.util.TreeMap<>(binding.compilerImplementation().codeArtifacts());
            code.remove("file-parsing");
            var missing = new ExpressionImplementationManifest(code, binding.compilerImplementation().algorithmDependencies(),
                    binding.compilerImplementation().configuration());
            var tampered = new FileParseFrozenFlowBinding(binding.schemaVersion(), binding.compilerVersion(), missing,
                    binding.definitionDigest(), binding.stageContractDigest(), binding.stageContract(), binding.plan());
            assertThatThrownBy(() -> admission.verify(request, tampered)).hasMessageContaining("server dependencies");
        }
    }

    @Test void missingRuntimeAssemblyCannotPublishAnExecutableHost() {
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var admission = admission(runtime, FileParseFlowHostAdmission.rejecting());
            assertThatThrownBy(() -> admission.freeze(request(node("inspect", "inspect", "{}"))))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("FLOW_HOST_NOT_READY");
        }
    }

    @Test void ordinaryProfileContentAndDigestsRemainUntouched() {
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var fixtures = new FileParseProfilePublisherTest();
            var definition = fixtures.validDefinition(21L, "ordinary", 1, fixtures.outputSchema());
            var before = definition.toSnapshotJson(io.saasforge.common.json.JsonContractSupport.strictMapper());
            var admission = admission(runtime, (stage, target, plan) -> { throw new AssertionError("ordinary processor is not a Flow Host"); });
            assertThat(admission.freeze(definition)).isSameAs(definition);
            assertThat(definition.toSnapshotJson(io.saasforge.common.json.JsonContractSupport.strictMapper())).isEqualTo(before);
        }
    }

    @Test void theNativePublisherFreezesFlowsAndKeepsSameCodesInDifferentAppsIndependent() {
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var fixtures = new FileParseProfilePublisherTest();
            var repository = new FileParseProfilePublisherTest.InMemoryProfileRepository();
            var publisher = fixtures.publisher(repository, false, java.util.Optional.of(admission(runtime, (stage, target, plan) -> { })));
            for (Long appId : java.util.List.of(21L, 22L)) {
                var original = fixtures.validDefinition(appId, "shared-code", 1, fixtures.outputSchema());
                var flow = request(node("inspect", "inspect", "{}")).definition().toJson();
                var definition = original.withStage(2, new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(
                        FileParseStageCode.EXTRACT, "flow.extract", "1", "local-only-v1", 45, false,
                        io.saasforge.common.json.JsonContractSupport.strictMapper().convertValue(
                                io.saasforge.common.json.JsonContractSupport.strictMapper().valueToTree(Map.of("flow", flow)),
                                new tools.jackson.core.type.TypeReference<Map<String, Object>>() { })));
                var published = publisher.publish(definition, io.saasforge.fileparsing.port.FileParseProfilePublication.system(appId, "test:flow-publish"));
                assertThat(published.appId()).isEqualTo(appId);
                assertThat(published.stageConfig().get(2).frozenFlow()).isNotNull();
                assertThat(repository.findVersion(appId, "shared-code", 1)).contains(published);
                assertThat(publisher.publish(definition, io.saasforge.fileparsing.port.FileParseProfilePublication.system(appId, "test:flow-publish"))).isEqualTo(published);
            }
            assertThat(repository.findVersion(21L, "shared-code", 1).orElseThrow().profileVersionId())
                    .isNotEqualTo(repository.findVersion(22L, "shared-code", 1).orElseThrow().profileVersionId());
        }
    }

    @Test void portableContentStripsServerBindingsAfterNativeContentHasBeenVerified() {
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var fixtures = new FileParseProfilePublisherTest();
            var original = fixtures.validDefinition(21L, "portable-flow", 1, fixtures.outputSchema());
            var values = io.saasforge.common.json.JsonContractSupport.strictMapper().convertValue(
                    io.saasforge.common.json.JsonContractSupport.strictMapper().valueToTree(Map.of("flow", request(node("inspect", "inspect", "{}")).definition().toJson())),
                    new tools.jackson.core.type.TypeReference<Map<String, Object>>() { });
            var definition = original.withStage(2, new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(
                    FileParseStageCode.EXTRACT, "flow.extract", "1", "local-only-v1", 45, false, values));
            var frozen = admission(runtime, (stage, target, plan) -> { }).freeze(definition);
            assertThat(frozen.stages().get(2).frozenFlow()).isNotNull();
            var portable = FileParseProfileInstallationService.Content.of(frozen);
            assertThat(portable.stages().get(2).frozenFlow()).isNull();
            assertThat(portable.stages().get(2).safeParameters()).isEqualTo(frozen.stages().get(2).safeParameters());
            assertThatThrownBy(() -> new FileParseProfileInstallationService.Content(frozen.profileCode(), frozen.displayName(), frozen.businessHandlerCode(),
                    frozen.inputPolicy(), frozen.stages(), frozen.outputSchema(), frozen.qualityPolicy(), frozen.reviewPolicy(), frozen.retentionPolicy()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void publishedFlowVersionsCannotExistWithoutTheirServerFrozenBinding() {
        var fixtures = new FileParseProfilePublisherTest();
        var original = fixtures.validDefinition(21L, "unfrozen", 1, fixtures.outputSchema());
        var values = io.saasforge.common.json.JsonContractSupport.strictMapper().convertValue(
                io.saasforge.common.json.JsonContractSupport.strictMapper().valueToTree(Map.of("flow", request(node("inspect", "inspect", "{}")).definition().toJson())),
                new tools.jackson.core.type.TypeReference<Map<String, Object>>() { });
        var definition = original.withStage(2, new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(
                FileParseStageCode.EXTRACT, "flow.extract", "1", "local-only-v1", 45, false, values));
        assertThatThrownBy(() -> io.saasforge.fileparsing.core.profile.FileParseProfileVersion.published(21L, "unfrozen", 1,
                definition.businessHandlerCode(), definition, "a".repeat(64))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void missingExpressionProvidersAreStablePublicationValidationErrors() {
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            String condition = "{\"type\":\"EVAL\",\"definition\":{\"providerCode\":\"AVIATOR\",\"providerContractVersion\":\"1\",\"dialectVersion\":\"SAFE_V1\",\"source\":\"true\"},\"resultType\":\"BOOLEAN\",\"inputs\":{}}";
            String body = "{\"id\":\"choice\",\"type\":\"SWITCH\",\"cases\":[{\"code\":\"first\",\"when\":" + condition + ",\"body\":"
                    + node("first", "inspect", "{}") + "}],\"default\":{\"code\":\"other\",\"body\":" + node("other", "inspect", "{}") + "}}";
            var admission = admission(runtime, (stage, target, plan) -> { });
            assertThat(admission.freeze(request(body)).plan().expressions()).hasSize(1);
            assertThatThrownBy(() -> admission.freeze(request(body.replace("AVIATOR", "NOT_INSTALLED"))))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("FLOW_EXPRESSION_PROVIDER_UNAVAILABLE");
        }
    }

    @Test void frozenExpressionPolicySetsHaveCanonicalSerializationOrder() {
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var plan = runtime.compiler.compile(request(FileParseToolFlowTestRuntime.sequence(node("inspect", "inspect", "{}"),
                    node("decide", "decide", "{\"accepted\":" + FileParseToolFlowTestRuntime.EVAL + "}"))));
            var mapper = io.saasforge.common.json.JsonContractSupport.strictMapper();
            var policy = mapper.valueToTree(plan.expressions().values().iterator().next().expression().policySnapshot());
            assertThat(policy.path("allowedVariableRoots")).isEqualTo(mapper.valueToTree(java.util.List.of("evaluation", "input", "variables", "workflow")));
            assertThat(policy.path("allowedFunctions")).isEqualTo(mapper.valueToTree(java.util.List.of("contains", "exists", "include")));
        }
    }


    @Test void acceptedExactPublicationRemainsVerifiableAfterRetirementWithoutChoosingAnotherVersion() {
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            var fixtures=new FileParseProfilePublisherTest();
            var definition=fixtures.validDefinition(21L,"retained-flow",1,fixtures.outputSchema());
            var original=definition.stages().stream().filter(stage->stage.stageCode()==FileParseStageCode.EXTRACT).findFirst().orElseThrow();
            var index=definition.stages().indexOf(original);
            definition=definition.withStage(index,new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(
                    FileParseStageCode.EXTRACT,"flow.extract","1","local-only-v1",original.weight(),false,
                    Map.of("flow",request(node("inspect","inspect","{}")).definition().toJson())));
            var admission=admission(runtime,(stage,target,plan)->{});
            var frozen=admission.freeze(definition);
            var published=io.saasforge.fileparsing.core.profile.FileParseProfileVersion.published(21L,frozen.profileCode(),1,
                    frozen.businessHandlerCode(),frozen,"a".repeat(64));
            var json=io.saasforge.common.json.JsonContractSupport.strictMapper();
            var snapshot=(tools.jackson.databind.node.ObjectNode)json.valueToTree(published);snapshot.put("status","RETIRED");
            var retained=json.treeToValue(snapshot,io.saasforge.fileparsing.core.profile.FileParseProfileVersion.class);
            var stage=retained.stageConfig().get(index);
            assertThat(admission.verifyStage(retained,stage)).isEqualTo(stage.frozenFlow().plan());
            snapshot.put("status","DRAFT");
            var draft=json.treeToValue(snapshot,io.saasforge.fileparsing.core.profile.FileParseProfileVersion.class);
            assertThatThrownBy(()->admission.verifyStage(draft,draft.stageConfig().get(index))).hasMessage("FLOW_PUBLISHED_STAGE_BINDING_REQUIRED");
        }
    }

    @Test void nativeRoutingAndProcessorContextsUseOnlyLogicalRepairParametersWhileTypedPlansStayServerOwned() {
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            String graph="{\"type\":\"SEQUENCE\",\"id\":\"sequence\",\"steps\":["+node("inspect","inspect","{}")
                    +",{\"type\":\"SWITCH\",\"id\":\"choose\",\"cases\":[{\"code\":\"yes\",\"when\":"+FileParseToolFlowTestRuntime.EVAL
                    +",\"body\":"+node("chosen","inspect","{}")+"}],\"default\":{\"code\":\"no\",\"body\":"+node("otherwise","inspect","{}")+"}}],\"yield\":{\"type\":\"REFERENCE\",\"from\":\"NODE_OUTPUT\",\"node\":\"choose\",\"pointer\":\"\"}}";
            var compiled=admission(runtime,(stage,target,plan)->{}).freeze(request(graph));
            assertThat(compiled.plan().expressions()).isNotEmpty();
            var json=io.saasforge.common.json.JsonContractSupport.strictMapper();
            var round=Map.<String,Object>of("code","r1","processorCode","flow.extract","processorVersion","1",
                    "parameters",Map.of("flow",request(graph).definition().toJson()),"frozenFlow",json.convertValue(compiled,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}));
            var parameters=Map.<String,Object>of("repair",Map.of("rounds",java.util.List.of(round)));
            var input=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.InputPolicy(java.util.Set.of("image/png"),1024,1,1000);
            var routing=new io.saasforge.fileparsing.core.stage.FileParseDefinitionRoutingContext(21L,FileParseStageCode.BUSINESS_MATCH,input,parameters);
            var processor=new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L,21L,100L,FileParseStageCode.BUSINESS_MATCH,Map.of(),parameters);
            assertThat(json.valueToTree(routing.safeParameters()).at("/repair/rounds/0/frozenFlow").isMissingNode()).isTrue();
            assertThat(json.valueToTree(processor.safeParameters()).at("/repair/rounds/0/parameters/flow").isMissingNode()).isTrue();
            assertThat(json.valueToTree(parameters).at("/repair/rounds/0/frozenFlow").isObject()).isTrue();
            var unsafeRound=new java.util.LinkedHashMap<>(round);unsafeRound.put("parameters",Map.of("flow",request(graph).definition().toJson(),"secret","forbidden"));
            assertThatThrownBy(()->new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L,21L,100L,FileParseStageCode.BUSINESS_MATCH,Map.of(),
                    Map.of("repair",Map.of("rounds",java.util.List.of(unsafeRound))))).hasMessageContaining("secret");
            var ordinaryRound=new java.util.LinkedHashMap<>(round);ordinaryRound.put("processorCode","document.ocr-extract");
            assertThatThrownBy(()->new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L,21L,100L,FileParseStageCode.BUSINESS_MATCH,Map.of(),
                    Map.of("repair",Map.of("rounds",java.util.List.of(ordinaryRound))))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void nativeUnitExtractionRequiresAnActiveAggregationStageBeforePublication() {
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            var fixtures=new FileParseProfilePublisherTest();
            var original=fixtures.validDefinition(21L,"native-unit-output",1,fixtures.outputSchema());
            var stage=original.stages().get(2);
            var definition=original.withStage(2,new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(
                    FileParseStageCode.EXTRACT,"flow.extract","1",stage.routePolicyCode(),stage.weight(),false,
                    Map.of("flow",request(node("inspect","inspect","{}")).definition().toJson())));
            var nativeAdmission=admission(runtime,(code,target,plan)->{},"native.extract");
            assertThatThrownBy(()->nativeAdmission.validate(definition)).hasMessage("FLOW_NATIVE_EXTRACT_AGGREGATE_REQUIRED");
            assertThatThrownBy(()->nativeAdmission.freeze(definition)).hasMessage("FLOW_NATIVE_EXTRACT_AGGREGATE_REQUIRED");
            var stages=new java.util.ArrayList<>(definition.stages());
            stages.add(stages.size()-3,new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(
                    FileParseStageCode.AGGREGATE,"builtin.aggregate","1","local-only-v1",0,false,Map.of("rules",Map.of("version","1"))));
            var complete=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition(definition.appId(),definition.profileCode(),definition.displayName(),definition.versionNo(),
                    definition.businessHandlerCode(),definition.inputPolicy(),stages,definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy());
            nativeAdmission.validate(complete);
            assertThat(nativeAdmission.freeze(complete).stages().get(2).frozenFlow()).isNotNull();
            admission(runtime,(code,target,plan)->{}).validate(definition);
        }
    }

    private static FileParseFlowPublicationAdmission admission(FileParseToolFlowTestRuntime runtime, FileParseFlowHostAdmission hosts) {
        return admission(runtime,hosts,"test.extract");
    }
    private static FileParseFlowPublicationAdmission admission(FileParseToolFlowTestRuntime runtime, FileParseFlowHostAdmission hosts,String schemaCode) {
        var input = request(node("inspect", "inspect", "{}")).inputSchema();
        var output = new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(
                io.saasforge.common.json.JsonContractSupport.strictMapper().readTree(FileParseToolFlowTestRuntime.NUMERIC_OUTPUT));
        var stage = new FileParseFlowStageSchema(schemaCode, "1", "a".repeat(64), FileParseStageCode.EXTRACT, input, output);
        var implementation = new ExpressionImplementationManifest(Map.of("test-compiler", "sha256:" + "a".repeat(64)), Map.of(), Map.of());
        return new FileParseFlowPublicationAdmission(runtime.compiler, code -> {
            if (code != FileParseStageCode.EXTRACT) throw new IllegalArgumentException("stage not registered");
            return stage;
        }, hosts, implementation);
    }
}
