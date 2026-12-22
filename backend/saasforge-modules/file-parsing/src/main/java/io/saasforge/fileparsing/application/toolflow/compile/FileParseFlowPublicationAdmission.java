package io.saasforge.fileparsing.application.toolflow.compile;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowStageSchema;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFrozenFlowBinding;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission;

import java.util.Objects;
import java.util.Map;
import java.util.function.Function;

public final class FileParseFlowPublicationAdmission {
    private final FileParseFlowCompiler compiler;
    private final Function<FileParseStageCode, FileParseFlowStageSchema> contracts;
    private final FileParseFlowHostAdmission hosts;
    private final ExpressionImplementationManifest implementation;
    private final io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort targets;

    public FileParseFlowPublicationAdmission(FileParseFlowCompiler compiler,
            Function<FileParseStageCode, FileParseFlowStageSchema> contracts, FileParseFlowHostAdmission hosts,
            ExpressionImplementationManifest implementation) {
        this(compiler, contracts, hosts, implementation, io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort.unavailable());
    }
    public FileParseFlowPublicationAdmission(FileParseFlowCompiler compiler,
            Function<FileParseStageCode, FileParseFlowStageSchema> contracts, FileParseFlowHostAdmission hosts,
            ExpressionImplementationManifest implementation, io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort targets) {
        this.compiler = Objects.requireNonNull(compiler); this.contracts = Objects.requireNonNull(contracts);
        this.hosts = Objects.requireNonNull(hosts); this.implementation = FileParseFlowImplementationManifest.complete(Objects.requireNonNull(implementation));
        this.targets = Objects.requireNonNull(targets);
    }

    public FileParseFrozenFlowBinding freeze(FileParseFlowCompileRequest request) { return compile(request, FileParseFlowCompileRequest.Mode.PUBLISH); }

    /** Static authoring only: actual dependencies and Stage schemas are checked, without granting Host readiness. */
    public record CompiledPreview(FileParseFlowStageSchema stageContract, FileParseFlowPlan plan) { }

    public CompiledPreview preview(ExpressionScopeKey scope, String profileCode, long profileVersion,
            FileParseStageCode stage, FileParseFlowDefinition flow) {
        if (!(scope instanceof ExpressionScopeKey.App)) throw new IllegalArgumentException("FLOW_PREVIEW_APP_SCOPE_REQUIRED");
        var contract = Objects.requireNonNull(contracts.apply(stage), "StageContract is required");
        var request = new FileParseFlowCompileRequest(flow, stage, contract.input(), scope, profileCode, profileVersion,
                FileParseFlowLimits.defaults(), FileParseFlowCompileRequest.Mode.VALIDATE);
        return new CompiledPreview(contract, compile(request, FileParseFlowCompileRequest.Mode.VALIDATE, false, false).plan());
    }


    private static boolean retainedPublication(io.saasforge.fileparsing.core.profile.FileParseProfileVersion profile) {
        return profile.status()==io.saasforge.fileparsing.core.profile.FileParseProfileVersion.Status.PUBLISHED
                || profile.status()==io.saasforge.fileparsing.core.profile.FileParseProfileVersion.Status.RETIRED;
    }

    public FileParseFlowPlan verifyStage(io.saasforge.fileparsing.core.profile.FileParseProfileVersion profile,
            FileParseProfileDefinition.StageDefinition stage) {
        retainedStagePlan(profile,stage);
        var definition = new FileParseProfileDefinition(profile.appId(), profile.profileCode(), profile.profileCode(), profile.versionNo(),
                profile.businessHandlerCode(), profile.inputPolicy(), profile.stageConfig(), profile.outputSchema(), profile.qualityPolicy(),
                profile.reviewPolicy(), profile.retentionPolicy());
        return verifyRetained(request(definition, stage), stage.frozenFlow(), false,
                "supplied frozen flow differs from server dependencies");
    }

    /** Historical metadata only. The independent proof verifier still reloads the exact native run and Tool/source facts. */
    public FileParseFlowPlan retainedStagePlan(io.saasforge.fileparsing.core.profile.FileParseProfileVersion profile,
            FileParseProfileDefinition.StageDefinition stage) {
        if (!retainedPublication(profile)
                || !profile.stageConfig().contains(stage) || !isHost(stage) || stage.frozenFlow() == null)
            throw new IllegalArgumentException("FLOW_PUBLISHED_STAGE_BINDING_REQUIRED");
        if(stage.skipped())throw new IllegalArgumentException("FLOW_PUBLISHED_STAGE_BINDING_REQUIRED");
        return retainedPlan(stage.stageCode(),stage.safeParameters(),stage.frozenFlow());
    }

    /** Exact authorized Golden target, including a frozen private draft; this does not publish a Profile. */
    public FileParseFlowPlan verifyDebugStage(FileParseProfileDefinition definition, FileParseProfileDefinition.StageDefinition stage) {
        if (!definition.stages().contains(stage) || !isHost(stage) || stage.frozenFlow() == null)
            throw new IllegalArgumentException("FLOW_DEBUG_STAGE_BINDING_REQUIRED");
        return verify(request(definition, stage), stage.frozenFlow()).plan();
    }

    public FileParseFrozenFlowBinding verify(FileParseFlowCompileRequest request, FileParseFrozenFlowBinding supplied) {
        var actual = compile(request, FileParseFlowCompileRequest.Mode.VALIDATE);
        if (!actual.equals(Objects.requireNonNull(supplied))) throw new IllegalArgumentException("supplied frozen flow differs from server dependencies");
        return actual;
    }

    private FileParseFrozenFlowBinding compile(FileParseFlowCompileRequest request, FileParseFlowCompileRequest.Mode mode) {
        return compile(request, mode, false);
    }
    private FileParseFrozenFlowBinding compile(FileParseFlowCompileRequest request, FileParseFlowCompileRequest.Mode mode, boolean repair) {
        return compile(request, mode, repair, true);
    }
    private FileParseFrozenFlowBinding compile(FileParseFlowCompileRequest request, FileParseFlowCompileRequest.Mode mode, boolean repair, boolean requireHost) {
        return compile(request, mode, repair, requireHost, null);
    }

    private FileParseFlowPlan verifyRetained(FileParseFlowCompileRequest request, FileParseFrozenFlowBinding frozen,
            boolean repair, String driftMessage) {
        var actual = compile(request, FileParseFlowCompileRequest.Mode.VALIDATE, repair, true, frozen.plan());
        if (!actual.equals(frozen)) throw new IllegalArgumentException(driftMessage);
        return frozen.plan();
    }

    private FileParseFrozenFlowBinding compile(FileParseFlowCompileRequest request, FileParseFlowCompileRequest.Mode mode,
            boolean repair, boolean requireHost, FileParseFlowPlan retainedTargets) {
        var contract = Objects.requireNonNull(contracts.apply(request.stageCode()), "StageContract is required");
        if (contract.stage() != request.stageCode() || !contract.input().equals(request.inputSchema()))
            throw new IllegalArgumentException("flow input differs from its native StageContract");
        var actual = new FileParseFlowCompileRequest(request.definition(), request.stageCode(), request.inputSchema(), request.scope(),
                request.resourceId(), request.resourceVersion(), request.limits(), mode);
        FileParseFlowPlan plan;
        try {
            plan = compiler.compile(actual);
        } catch (io.saasforge.expression.error.ExpressionException exception) {
            throw new IllegalArgumentException("FLOW_" + exception.code().name(), exception);
        }
        if (!contract.output().accepts(plan.nodeSchemas().get(plan.definition().body().id())))
            throw new IllegalArgumentException("flow output does not satisfy its native StageContract");
        if (repair) requireRepairCapabilities(plan);
        var bindings = retainedTargets == null ? targets.qualify(actual, plan) : retainedBindings(actual, retainedTargets);
        plan = bindTargets(actual, plan, Map.copyOf(Objects.requireNonNull(bindings)));
        if (requireHost) hosts.requireReady(request.stageCode(), FileParseExecutionTarget.IN_PROCESS, plan);
        return new FileParseFrozenFlowBinding(FileParseFrozenFlowBinding.VERSION, plan.compilerVersion(), implementation,
                request.definition().digest(), contract.digest(), new FileParseFrozenFlowBinding.StageContractReference(
                        contract.code(), contract.version(), contract.implementationDigest(), contract.digest()), plan);
    }

    private Map<String, FileParseFlowToolTargetBinding> retainedBindings(FileParseFlowCompileRequest request,
            FileParseFlowPlan retained) {
        if (!targets.matchesPinned(request, retained)) throw new IllegalArgumentException("FLOW_TARGET_BINDING_DRIFT");
        return retained.targetBindings();
    }

    private FileParseFlowPlan bindTargets(FileParseFlowCompileRequest request, FileParseFlowPlan plan,
            Map<String, FileParseFlowToolTargetBinding> bindings) {
        var required = new java.util.LinkedHashMap<String, io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor>();
        compiler.toolDescriptors(plan).forEach((id, descriptor) -> {
            if (descriptor.effectClass() != io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.EffectClass.PURE) required.put(id, descriptor);
        });
        if (!bindings.keySet().equals(required.keySet())) throw new IllegalArgumentException("FLOW_TARGET_BINDING_INCOMPLETE");
        if (bindings.isEmpty()) return plan;
        Long appId = switch (request.scope()) {
            case ExpressionScopeKey.App app -> app.appId();
            case ExpressionScopeKey.Tenant tenant -> tenant.appId();
            case ExpressionScopeKey.Global ignored -> throw new IllegalArgumentException("FLOW_TARGET_BINDING_APP_REQUIRED");
        };
        var definitions = new java.util.LinkedHashMap<String, io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Tool>();
        collectTools(plan.definition().body(), definitions);
        bindings.forEach((id, binding) -> {
            var descriptor = required.get(id); var definition = definitions.get(id);
            if (!appId.equals(binding.consumerAppId()) || !descriptor.code().equals(binding.toolCode()) || !descriptor.version().equals(binding.toolVersion())
                    || !io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(definition.parameters()))
                    .equals(binding.parametersDigest()) || !kindAllowed(binding.kind(), descriptor))
                throw new IllegalArgumentException("FLOW_TARGET_BINDING_DRIFT");
        });
        return plan.bindTargets(bindings);
    }
    private static void collectTools(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition node,
            Map<String, io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Tool> tools) {
        if (node instanceof io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Tool tool) tools.put(tool.id(), tool);
        node.children().forEach(child -> collectTools(child, tools));
    }
    private static boolean kindAllowed(io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding.Kind kind,
            io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor descriptor) {
        var grants = descriptor.portGrants();
        return switch (kind) {
            case OCR -> descriptor.effectClass() == io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.EffectClass.EXTERNAL_CALL
                    && grants.contains(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.OCR);
            case AI -> descriptor.effectClass() == io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.EffectClass.EXTERNAL_CALL
                    && grants.contains(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.AI);
            case REMOTE_TOOL -> descriptor.effectClass() == io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.EffectClass.EXTERNAL_CALL
                    && grants.contains(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.REMOTE_TOOL);
            case BUSINESS_READ -> descriptor.effectClass() == io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.EffectClass.READ_ONLY_BUSINESS
                    && grants.contains(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.BUSINESS_READ);
            case PREPROCESS -> descriptor.effectClass() == io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.EffectClass.LOCAL_ARTIFACT;
        };
    }

    /** Native extraction exports unit candidates; an explicit aggregation stage builds group candidates. */
    private void requireNativeAggregation(FileParseProfileDefinition definition) {
        boolean nativeUnits=definition.stages().stream().filter(stage -> !stage.skipped()
                && stage.stageCode()==FileParseStageCode.EXTRACT && isHost(stage)).anyMatch(stage -> {
                    var contract=Objects.requireNonNull(contracts.apply(stage.stageCode()),"StageContract is required");
                    return "native.extract".equals(contract.code()) && "1".equals(contract.version());
                });
        if(nativeUnits && definition.stages().stream().noneMatch(stage -> !stage.skipped() && stage.stageCode()==FileParseStageCode.AGGREGATE))
            throw new IllegalArgumentException("FLOW_NATIVE_EXTRACT_AGGREGATE_REQUIRED");
    }

    public void validate(FileParseProfileDefinition definition) {
        requireNativeAggregation(definition);
        for (var stage : definition.stages()) {
            if (!isHost(stage)) {
                if (stage.frozenFlow() != null) throw new IllegalArgumentException("ordinary processor cannot carry a frozen flow");
                continue;
            }
            var request = request(definition, stage);
            var actual = compile(request, FileParseFlowCompileRequest.Mode.VALIDATE);
            if (stage.frozenFlow() != null && !actual.equals(stage.frozenFlow())) throw new IllegalArgumentException("supplied frozen flow differs from server dependencies");
        }
        repairBindings(definition, FileParseFlowCompileRequest.Mode.VALIDATE);
    }

    public FileParseProfileDefinition freeze(FileParseProfileDefinition definition) {
        requireNativeAggregation(definition);
        var result = definition;
        for (int i = 0; i < definition.stages().size(); i++) {
            var stage = definition.stages().get(i);
            if (!isHost(stage)) {
                if (stage.frozenFlow() != null) throw new IllegalArgumentException("ordinary processor cannot carry a frozen flow");
                continue;
            }
            var binding = freeze(request(definition, stage));
            if (stage.frozenFlow() != null && !binding.equals(stage.frozenFlow())) throw new IllegalArgumentException("supplied frozen flow differs from server dependencies");
            result = result.withStage(i, new FileParseProfileDefinition.StageDefinition(stage.stageCode(), stage.processorCode(), stage.processorVersion(),
                    stage.routePolicyCode(), stage.weight(), stage.skipped(), stage.safeParameters(), null, binding));
        }
        return repairBindings(result, FileParseFlowCompileRequest.Mode.PUBLISH);
    }

    private FileParseProfileDefinition repairBindings(FileParseProfileDefinition definition, FileParseFlowCompileRequest.Mode mode) {
        var result = definition;
        for (int index = 0; index < definition.stages().size(); index++) {
            var stage = definition.stages().get(index);
            var rounds = io.saasforge.fileparsing.core.quality.PostQualityConfiguration.rounds(stage);
            if (rounds.stream().noneMatch(io.saasforge.fileparsing.core.quality.PostQualityConfiguration.Round::usesFlowHost)) continue;
            var policy = (tools.jackson.databind.node.ObjectNode) JsonContractSupport.strictMapper().valueToTree(
                    io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.nativeParameters(stage));
            var entries = policy.path("repair").path("rounds");
            for (int roundIndex = 0; roundIndex < rounds.size(); roundIndex++) {
                var round = rounds.get(roundIndex); if (!round.usesFlowHost()) continue;
                var binding = compileRepair(definition, round, mode);
                if (round.frozenFlow() != null && !binding.equals(round.frozenFlow()))
                    throw new IllegalArgumentException("supplied frozen repair Flow differs from server dependencies");
                if (mode == FileParseFlowCompileRequest.Mode.PUBLISH)
                    ((tools.jackson.databind.node.ObjectNode) entries.get(roundIndex)).set("frozenFlow", JsonContractSupport.strictMapper().valueToTree(binding));
            }
            if (mode == FileParseFlowCompileRequest.Mode.PUBLISH) result = result.withStage(index,
                    io.saasforge.fileparsing.core.quality.PostQualityConfiguration.withPolicy(stage, JsonContractSupport.strictMapper().convertValue(policy,
                            new tools.jackson.core.type.TypeReference<Map<String, Object>>() { })));
        }
        return result;
    }
    private FileParseFlowCompileRequest repairRequest(FileParseProfileDefinition definition,
            io.saasforge.fileparsing.core.quality.PostQualityConfiguration.Round round) {
        var extraction = new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT, round.processorCode(), round.processorVersion(),
                "local-only-v1", 0, false, round.parameters());
        return request(definition, extraction);
    }

    private FileParseFrozenFlowBinding compileRepair(FileParseProfileDefinition definition,
            io.saasforge.fileparsing.core.quality.PostQualityConfiguration.Round round, FileParseFlowCompileRequest.Mode mode) {
        return compile(repairRequest(definition, round), mode, true);
    }
    /** Same native Profile/version identity; actual UnitOwner purpose/round provides the separate execution slot. */
    public FileParseFlowPlan verifyRepair(io.saasforge.fileparsing.core.profile.FileParseProfileVersion profile,
            io.saasforge.fileparsing.core.quality.PostQualityConfiguration.Round round) {
        retainedRepairPlan(profile,round);
        var definition = new FileParseProfileDefinition(profile.appId(), profile.profileCode(), profile.profileCode(), profile.versionNo(), profile.businessHandlerCode(),
                profile.inputPolicy(), profile.stageConfig(), profile.outputSchema(), profile.qualityPolicy(), profile.reviewPolicy(), profile.retentionPolicy());
        return verifyRetained(repairRequest(definition, round), round.frozenFlow(), true, "frozen repair Flow implementation changed");
    }
    public FileParseFlowPlan retainedRepairPlan(io.saasforge.fileparsing.core.profile.FileParseProfileVersion profile,
            io.saasforge.fileparsing.core.quality.PostQualityConfiguration.Round round) {
        if (!retainedPublication(profile) || !round.usesFlowHost()
                || round.frozenFlow() == null || profile.stageConfig().stream().flatMap(stage ->
                    io.saasforge.fileparsing.core.quality.PostQualityConfiguration.rounds(stage).stream()).noneMatch(saved ->
                        io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(saved))
                                .equals(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(round)))))
            throw new IllegalArgumentException("FLOW_PUBLISHED_REPAIR_BINDING_REQUIRED");
        return retainedPlan(FileParseStageCode.EXTRACT,round.parameters(),round.frozenFlow());
    }
    private static FileParseFlowPlan retainedPlan(FileParseStageCode stage,Map<String,Object> parameters,FileParseFrozenFlowBinding binding) {
        var definition=FileParseFlowDefinition.parse(JsonContractSupport.strictMapper().valueToTree(parameters.get("flow")));
        if(!definition.digest().equals(binding.definitionDigest()) || binding.plan().stageCode()!=stage)
            throw new IllegalArgumentException("FLOW_RETAINED_DEFINITION_DRIFT");
        return binding.plan();
    }
    public FileParseFlowPlan verifyDebugRepair(FileParseProfileDefinition definition,
            io.saasforge.fileparsing.core.quality.PostQualityConfiguration.Round round) {
        if (!round.usesFlowHost() || round.frozenFlow() == null || definition.stages().stream().flatMap(stage ->
                io.saasforge.fileparsing.core.quality.PostQualityConfiguration.rounds(stage).stream()).noneMatch(round::equals))
            throw new IllegalArgumentException("FLOW_DEBUG_REPAIR_BINDING_REQUIRED");
        var actual = compileRepair(definition, round, FileParseFlowCompileRequest.Mode.VALIDATE);
        if (!actual.equals(round.frozenFlow())) throw new IllegalArgumentException("frozen repair Flow implementation changed");
        return actual.plan();
    }

    private void requireRepairCapabilities(FileParseFlowPlan plan) {
        for (var tool : compiler.toolDescriptors(plan).values()) {
            var grants = tool.portGrants(); var effect = tool.effectClass();
            if (!tool.allowedStages().contains(FileParseStageCode.EXTRACT)
                    || grants.contains(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.BUSINESS_READ)
                    || grants.contains(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.REMOTE_TOOL)
                    || effect == io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.EffectClass.READ_ONLY_BUSINESS
                    || effect == io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.EffectClass.EXTERNAL_CALL
                        && !grants.contains(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.OCR)
                        && !grants.contains(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.AI))
                throw new IllegalArgumentException("FLOW_REPAIR_CAPABILITY_FORBIDDEN");
        }
    }

    private FileParseFlowCompileRequest request(FileParseProfileDefinition definition, FileParseProfileDefinition.StageDefinition stage) {
        if (stage.skipped() || stage.frozenTransform() != null || !stage.safeParameters().containsKey("flow")
                || !java.util.Set.of("flow", "contract").containsAll(stage.safeParameters().keySet())
                || stage.safeParameters().containsKey("contract") && !(stage.safeParameters().get("contract") instanceof java.util.Map<?, ?>))
            throw new IllegalArgumentException("Flow Host requires exactly its explicit flow definition");
        var flow = FileParseFlowDefinition.parse(JsonContractSupport.strictMapper().valueToTree(stage.safeParameters().get("flow")));
        var contract = Objects.requireNonNull(contracts.apply(stage.stageCode()), "StageContract is required");
        return new FileParseFlowCompileRequest(flow, stage.stageCode(), contract.input(), ExpressionScopeKey.app(definition.appId()),
                definition.profileCode(), definition.versionNo(), FileParseFlowLimits.defaults(), FileParseFlowCompileRequest.Mode.PUBLISH);
    }

    public static boolean isHost(FileParseProfileDefinition.StageDefinition stage) {
        return io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(stage.stageCode(), stage.processorCode(), stage.processorVersion());
    }
    public static String hostCode(FileParseStageCode stage) { return io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.code(stage); }
}
