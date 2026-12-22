package io.saasforge.fileparsing.application.profile;

import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.flow.FileParseRoutingConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseInputAdapterRegistry;
import io.saasforge.fileparsing.core.stage.FileParseDefinitionRoutingContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.port.FileParseExecutionPolicy;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Draft202012;

import java.util.HashSet;
import java.util.List;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

public final class FileParseProfileDefinitionValidator {

    private static final Set<FileParseStageCode> NON_SKIPPABLE_STAGES = Set.of(
            FileParseStageCode.INPUT_VALIDATE,
            FileParseStageCode.EXTRACT,
            FileParseStageCode.NORMALIZE,
            FileParseStageCode.BUSINESS_VALIDATE,
            FileParseStageCode.BUILD_CANDIDATE
    );
    private static final Set<String> FORBIDDEN_PROFILE_FIELD_TOKENS = Set.of(
            "class",
            "classname",
            "endpoint",
            "url",
            "uri",
            "sql",
            "script",
            "spel",
            "prompt",
            "model",
            "provider",
            "credential",
            "secret",
            "token",
            "password",
            "apikey"
    );
    private static final Set<String> JSON_SCHEMA_PRIMITIVE_TYPES = Set.of(
            "array",
            "boolean",
            "integer",
            "null",
            "number",
            "object",
            "string"
    );
    private static final Set<String> JSON_SCHEMA_NON_NEGATIVE_INTEGER_KEYWORDS = Set.of(
            "minItems",
            "maxItems",
            "minLength",
            "maxLength",
            "minProperties",
            "maxProperties"
    );
    private static final Set<String> JSON_SCHEMA_NUMERIC_KEYWORDS = Set.of(
            "minimum",
            "maximum",
            "exclusiveMinimum",
            "exclusiveMaximum",
            "multipleOf"
    );
    private static final Set<FileParseRequestStatus> CHECKPOINT_REJECTION_STATUSES = Set.of(
            FileParseRequestStatus.CANCELLED,
            FileParseRequestStatus.FAILED
    );

    private final FileParseBusinessHandlerRegistry businessHandlerRegistry;
    private final FileParseProcessorRegistry processorRegistry;
    private final FileParseExecutionPolicyRegistry executionPolicyRegistry;
    private final FileParseInputAdapterRegistry inputAdapterRegistry;
    private final FileParsingProperties properties;
    private final io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms;
    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private final io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry preprocess;
    private final java.util.function.Supplier<io.saasforge.fileparsing.port.FileParseProfileRepository> profiles;
    private final java.util.Optional<FileParseFlowPublicationAdmission> flows;
    private FileParseRoutingConfiguration routing;
    private final SchemaRegistry schemaRegistry = SchemaRegistry.withDialect(Draft202012.getInstance());

    public FileParseProfileDefinitionValidator(
            FileParseBusinessHandlerRegistry businessHandlerRegistry,
            FileParseProcessorRegistry processorRegistry,
            FileParseExecutionPolicyRegistry executionPolicyRegistry,
            FileParseInputAdapterRegistry inputAdapterRegistry,
            FileParsingProperties properties
    ) {
        this(businessHandlerRegistry, processorRegistry, executionPolicyRegistry, inputAdapterRegistry, properties,
                io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(new tools.jackson.databind.json.JsonMapper()));
    }
    public FileParseProfileDefinitionValidator(FileParseBusinessHandlerRegistry businessHandlerRegistry,
            FileParseProcessorRegistry processorRegistry, FileParseExecutionPolicyRegistry executionPolicyRegistry,
            FileParseInputAdapterRegistry inputAdapterRegistry, FileParsingProperties properties,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms) {
        this(businessHandlerRegistry, processorRegistry, executionPolicyRegistry, inputAdapterRegistry, properties, transforms, null);
    }
    public FileParseProfileDefinitionValidator(FileParseBusinessHandlerRegistry businessHandlerRegistry,
            FileParseProcessorRegistry processorRegistry, FileParseExecutionPolicyRegistry executionPolicyRegistry,
            FileParseInputAdapterRegistry inputAdapterRegistry, FileParsingProperties properties,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms,
            io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry preprocess) {
        this(businessHandlerRegistry, processorRegistry, executionPolicyRegistry, inputAdapterRegistry, properties, transforms, preprocess, null);
    }
    public FileParseProfileDefinitionValidator(FileParseBusinessHandlerRegistry businessHandlerRegistry,
            FileParseProcessorRegistry processorRegistry, FileParseExecutionPolicyRegistry executionPolicyRegistry,
            FileParseInputAdapterRegistry inputAdapterRegistry, FileParsingProperties properties,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms,
            io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry preprocess,
            java.util.function.Supplier<io.saasforge.fileparsing.port.FileParseProfileRepository> profiles) {
        this(businessHandlerRegistry, processorRegistry, executionPolicyRegistry, inputAdapterRegistry, properties,
                transforms, preprocess, profiles, java.util.Optional.empty());
    }
    public FileParseProfileDefinitionValidator(FileParseBusinessHandlerRegistry businessHandlerRegistry,
            FileParseProcessorRegistry processorRegistry, FileParseExecutionPolicyRegistry executionPolicyRegistry,
            FileParseInputAdapterRegistry inputAdapterRegistry, FileParsingProperties properties,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms,
            io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry preprocess,
            java.util.function.Supplier<io.saasforge.fileparsing.port.FileParseProfileRepository> profiles,
            java.util.Optional<FileParseFlowPublicationAdmission> flows) {
        this.flows = java.util.Objects.requireNonNull(flows);
        this.profiles = profiles;
        this.preprocess = preprocess;
        this.transforms = transforms;
        this.businessHandlerRegistry = businessHandlerRegistry;
        this.processorRegistry = processorRegistry;
        this.executionPolicyRegistry = executionPolicyRegistry;
        this.inputAdapterRegistry = inputAdapterRegistry;
        this.properties = properties == null ? new FileParsingProperties() : properties;
    }

    public FileParseProfileDefinition freezeImplementations(FileParseProfileDefinition definition) {
        var result = hasFlows(definition) ? flows.orElseThrow(() -> new IllegalStateException("FLOW_HOST_NOT_READY")).freeze(definition) : definition;
        for (int i = 0; i < result.stages().size(); i++) {
            var stage = result.stages().get(i);
            if (!stage.skipped() && !FileParseFlowPublicationAdmission.isHost(stage)
                    && io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.STAGES.contains(stage.stageCode()))
                result = result.withStage(i, transforms.freeze(stage));
        }
        return result;
    }

    private static boolean hasFlows(FileParseProfileDefinition definition) {
        return definition.stages().stream().anyMatch(stage -> FileParseFlowPublicationAdmission.isHost(stage) || stage.frozenFlow() != null
                || PostQualityConfiguration.rounds(stage).stream().anyMatch(round -> round.usesFlowHost() || round.frozenFlow() != null));
    }

    private void validateFlowDependencies(FileParseProfileDefinition definition) {
        if (hasFlows(definition)) flows.orElseThrow(() -> new IllegalStateException("FLOW_HOST_NOT_READY")).validate(definition);
    }

    private void validateUnsafeDefinitionFields(FileParseProfileDefinition definition) {
        var snapshot = definition.toSnapshotJson(objectMapper);
        for (int index=0;index<definition.stages().size();index++) {
            stripTypedFlowBoundaries(definition.stages().get(index),(tools.jackson.databind.node.ObjectNode)snapshot.path("stages").get(index));
        }
        validateNoUnsafeProfileFields(snapshot);
    }

    /** Only explicitly declared Flow Hosts use the compiler's typed grammar; ordinary siblings retain credential/transport scanning. */
    private static void stripTypedFlowBoundaries(FileParseProfileDefinition.StageDefinition declared,
            tools.jackson.databind.node.ObjectNode snapshot) {
        if (declared.stageCode() == FileParseStageCode.ROUTE && "document.route".equals(declared.processorCode())
                && "1".equals(declared.processorVersion())) {
            // The descriptor and installed provider registry validate these two identifiers.
            ((tools.jackson.databind.node.ObjectNode) snapshot.path("safeParameters")).remove(List.of("providerCode", "providerVersion"));
        }
        if (FileParseFlowPublicationAdmission.isHost(declared)) {
            snapshot.remove("frozenFlow");
            ((tools.jackson.databind.node.ObjectNode)snapshot.path("safeParameters")).remove("flow");
        }
        if (PostQualityConfiguration.rounds(declared).stream().noneMatch(PostQualityConfiguration.Round::usesFlowHost)) return;
        var parameters=snapshot.path("safeParameters");
        var policy=FileParseFlowPublicationAdmission.isHost(declared)?parameters.path("contract"):parameters;
        for (var round:policy.path("repair").path("rounds")) {
            if (!io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(FileParseStageCode.EXTRACT,
                    round.path("processorCode").asString(),round.path("processorVersion").asString())) continue;
            ((tools.jackson.databind.node.ObjectNode)round).remove("frozenFlow");
            ((tools.jackson.databind.node.ObjectNode)round.path("parameters")).remove("flow");
        }
    }

    public FileParseProfileDefinitionValidator withBusinessRouting(FileParseRoutingConfiguration routing) {
        this.routing = java.util.Objects.requireNonNull(routing);
        return this;
    }

    public void validate(FileParseProfileDefinition definition) {
        if (definition == null) {
            throw new IllegalArgumentException("profile definition must not be null");
        }
        businessHandlerRegistry.require(definition.businessHandlerCode());
        validateInputPolicy(definition.inputPolicy());
        validateFlowDependencies(definition);
        validateStages(definition);
        if (routing != null) routing.validateEntry(definition.stages());
        validateExtractionStrategies(definition);
        validatePostQuality(definition);
        validateVariantSources(definition);
        for (var stage : definition.stages()) if (!stage.skipped() && stage.safeParameters().containsKey("pdfRecovery")) {
            if (stage.stageCode() != FileParseStageCode.PREPROCESS || !stage.processorCode().equals("builtin.document-preprocess"))
                throw new IllegalArgumentException("PDF recovery belongs to builtin preprocessing only");
            var recovery = io.saasforge.fileparsing.core.preprocess.FileParsePdfRecovery.parse(stage.safeParameters().get("pdfRecovery"), objectMapper);
            if (preprocess == null) throw new IllegalArgumentException("PDF recovery registry unavailable");
            recovery.recipes().forEach(preprocess::validate);
        }
        validateUnsafeDefinitionFields(definition);
        validateOutputSchema(definition.outputSchema());
        validateReviewPolicy(definition.reviewPolicy());
        validateRetentionPolicy(definition.retentionPolicy());
    }

    private void validateVariantSources(FileParseProfileDefinition definition) {
        io.saasforge.fileparsing.core.preprocess.FileParseInputRecipeProfiles.requireSource(definition, definition.stages(), objectMapper);
        if (profiles == null) return;
        for (var stage : definition.stages()) {
            if (stage.skipped() || stage.stageCode() != FileParseStageCode.ROUTE || !stage.safeParameters().containsKey("routes")) continue;
            var routes = objectMapper.valueToTree(stage.safeParameters().get("routes"));
            if (!routes.isArray() || routes.isEmpty() || routes.size() > 256) throw new IllegalArgumentException("bounded routing target superset required");
            for (var route : routes) {
                var target = profiles.get().findVersion(definition.appId(), route.path("profileCode").asText(), route.path("profileVersionNo").asInt())
                        .orElseThrow(() -> new IllegalArgumentException("routing target Profile is unavailable for input source validation"));
                if (!definition.appId().equals(target.appId()) || target.status() != FileParseProfileVersion.Status.PUBLISHED)
                    throw new IllegalArgumentException("routing target Profile source scope is invalid");
                io.saasforge.fileparsing.core.preprocess.FileParseInputRecipeProfiles.requireSource(definition, target.stageConfig(), objectMapper);
            }
        }
    }

    private void validateInputPolicy(FileParseProfileDefinition.InputPolicy inputPolicy) {
        for (String contentType : inputPolicy.allowedContentTypes()) {
            inputAdapterRegistry.require(contentType);
        }
        if (inputPolicy.maxBytes() > properties.getMaxInputBytes()) {
            throw new IllegalArgumentException("input maxBytes exceeds file-parsing maxInputBytes");
        }
        if (inputPolicy.maxPages() > properties.getMaxPages()) {
            throw new IllegalArgumentException("input maxPages exceeds file-parsing maxPages");
        }
        if (inputPolicy.maxPixelsPerPage() > properties.getMaxPixelsPerPage()) {
            throw new IllegalArgumentException("input maxPixelsPerPage exceeds file-parsing maxPixelsPerPage");
        }
    }

    private void validateStages(FileParseProfileDefinition definition) {
        validateDocumentFlowDependencies(definition);
        int totalWeight = 0;
        Set<FileParseStageCode> declared = new HashSet<>();
        int previousOrder = -1;
        Set<FileParseArtifactRole> availableArtifactRoles = new HashSet<>();
        availableArtifactRoles.add(FileParseArtifactRole.INPUT);
        for (FileParseProfileDefinition.StageDefinition stage : definition.stages()) {
            if (!declared.add(stage.stageCode())) {
                throw new IllegalArgumentException("duplicate stage: " + stage.stageCode());
            }
            int order = stage.stageCode().ordinal();
            if (order <= previousOrder) {
                throw new IllegalArgumentException("profile stage dependency order mismatch: " + stage.stageCode());
            }
            previousOrder = order;
            validateStageDefinition(definition, stage, availableArtifactRoles);
            totalWeight += stage.weight();
        }
        for (FileParseStageCode required : Set.of(FileParseStageCode.INPUT_VALIDATE, FileParseStageCode.EXTRACT,
                FileParseStageCode.BUSINESS_VALIDATE, FileParseStageCode.BUILD_CANDIDATE)) {
            if (!declared.contains(required)) {
                throw new IllegalArgumentException("profile requires stage: " + required);
            }
        }
        if (totalWeight != 100) {
            throw new IllegalArgumentException("profile stage weight total must be 100");
        }
    }

    private static void validateDocumentFlowDependencies(FileParseProfileDefinition definition) {
        var active = definition.stages().stream().filter(stage -> !stage.skipped()).toList();
        boolean routed = active.stream().anyMatch(stage -> stage.processorCode().equals("document.routed-extract"));
        var route = active.stream().filter(stage -> stage.stageCode() == FileParseStageCode.ROUTE).findFirst();
        if (routed != route.isPresent()) throw new IllegalArgumentException("document routed extraction requires ROUTE and document.routed-extract together");
        if (!routed) return;
        for (var required : Set.of(FileParseStageCode.PREPROCESS, FileParseStageCode.INITIALIZE, FileParseStageCode.AGGREGATE)) {
            if (active.stream().noneMatch(stage -> stage.stageCode() == required)) {
                throw new IllegalArgumentException("document routed extraction requires " + required);
            }
        }
        if (active.stream().noneMatch(stage -> stage.stageCode() == FileParseStageCode.PREPARSE)
                && !isFixedDocumentRoute(route.orElseThrow())) {
            throw new IllegalArgumentException("document routed extraction requires PREPARSE");
        }
        if (active.stream().anyMatch(stage -> stage.stageCode() == FileParseStageCode.NORMALIZE)) {
            throw new IllegalArgumentException("document unit candidates require CLEAN/MAP/AGGREGATE instead of whole-candidate NORMALIZE");
        }
    }

    private static boolean isFixedDocumentRoute(FileParseProfileDefinition.StageDefinition stage) {
        return "document.route".equals(stage.processorCode()) && "1".equals(stage.processorVersion())
                && stage.safeParameters().get("routes") instanceof List<?> rules && rules.size() == 1
                && rules.getFirst() instanceof Map<?, ?> rule && Boolean.TRUE.equals(rule.get("fallback"))
                && !rule.containsKey("when") && !rule.containsKey("minimumConfidence");
    }

    private void validateStageDefinition(
            FileParseProfileDefinition definition,
            FileParseProfileDefinition.StageDefinition stage,
            Set<FileParseArtifactRole> availableArtifactRoles
    ) {
        FileParseStageProcessor processor = processorRegistry.find(stage.processorCode(), stage.processorVersion())
                .orElseThrow(() -> new IllegalArgumentException(
                        "profile processor unavailable: " + stage.processorCode() + "@" + stage.processorVersion()
                ));
        FileParseProcessorDescriptor descriptor = processor.descriptor();
        if (descriptor.stageCode() != stage.stageCode()) {
            throw new IllegalArgumentException("profile processor stage mismatch for " + stage.processorCode());
        }

        if (stage.skipped()) {
            if (NON_SKIPPABLE_STAGES.contains(stage.stageCode())) {
                throw new IllegalArgumentException("profile stage cannot be skipped: " + stage.stageCode());
            }
            if (!descriptor.skippable()) {
                throw new IllegalArgumentException("profile stage processor is not skippable: " + stage.processorCode());
            }
            if (stage.weight() != 0) {
                throw new IllegalArgumentException("profile skipped stage weight must be 0");
            }
            return;
        }

        if (stage.weight() < 1) {
            throw new IllegalArgumentException("profile non-skipped stage weight must be positive");
        }
        if (io.saasforge.fileparsing.core.transform.FileParseCleaningRules.isRuleClean(stage)
                && !stage.safeParameters().isEmpty()) {
            throw new IllegalArgumentException("rule-based CLEAN receives its rules from the frozen route");
        }
        var ordinaryBoundary=(tools.jackson.databind.node.ObjectNode)objectMapper.valueToTree(stage);
        stripTypedFlowBoundaries(stage,ordinaryBoundary);
        validateNoUnsafeProfileFields(ordinaryBoundary.path("safeParameters"));
        FileParseExecutionPolicy policy = executionPolicyRegistry.require(stage.routePolicyCode());
        var targets = policy.targetsForDefinition(new FileParseDefinitionRoutingContext(definition.appId(), stage.stageCode(),
                definition.inputPolicy(), stage.safeParameters()));
        if (targets == null || targets.isEmpty() || targets.stream().anyMatch(java.util.Objects::isNull))
            throw new IllegalArgumentException("profile route policy did not declare execution targets: " + stage.routePolicyCode());
        for (var target : targets) {
            if (target == FileParseExecutionTarget.SANDBOX && processorRegistry.sandboxExecutor().isEmpty())
                throw new IllegalArgumentException("profile route selected SANDBOX but no sandbox executor is registered");
            if (!descriptor.supportedTargets().contains(target))
                throw new IllegalArgumentException("profile processor does not support route target " + target);
            processorRegistry.require(stage.processorCode(), stage.processorVersion(), target);
        }
        validateSafeParameters(stage.safeParameters(), descriptor.safeParameterSchema());
        if (FileParseFlowPublicationAdmission.isHost(stage) && !targets.equals(Set.of(FileParseExecutionTarget.IN_PROCESS)))
            throw new IllegalArgumentException("Flow Host route must select IN_PROCESS only");
        if (!FileParseFlowPublicationAdmission.isHost(stage)
                && io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.STAGES.contains(stage.stageCode())) transforms.freeze(stage);
        validateRequiredArtifactRoles(descriptor, availableArtifactRoles);
        validateRemoteOutputArtifactRoles(stage.safeParameters(), descriptor);
        validateCheckpointPolicy(stage.safeParameters(), descriptor);
        availableArtifactRoles.addAll(descriptor.outputArtifactRoles());
    }

    private void validatePostQuality(FileParseProfileDefinition definition) {
        var frozen = new FileParseProfileVersion(null, null, definition.appId(), definition.profileCode(), definition.versionNo(),
                definition.businessHandlerCode(), FileParseProfileVersion.Status.DRAFT, definition.inputPolicy(), definition.stages(), definition.outputSchema(),
                definition.qualityPolicy(), definition.reviewPolicy(), definition.retentionPolicy(), CanonicalJson.sha256Hex(definition.toSnapshotJson(objectMapper)));
        PostQualityConfiguration.validatePipeline(frozen, objectMapper, transforms);
        boolean required = PostQualityConfiguration.required(frozen);
        for (var stage : definition.stages()) {
            if (stage.skipped()) continue;
            if (required && Set.of(FileParseStageCode.ROUTE, FileParseStageCode.EXTRACT, FileParseStageCode.CLEAN,
                    FileParseStageCode.MAP, FileParseStageCode.AGGREGATE, FileParseStageCode.BUSINESS_MATCH).contains(stage.stageCode())) {
                var policy = executionPolicyRegistry.require(stage.routePolicyCode());
                var targets = policy.targetsForDefinition(new FileParseDefinitionRoutingContext(definition.appId(), stage.stageCode(),
                        definition.inputPolicy(), stage.safeParameters()));
                if (!Set.of(FileParseExecutionTarget.IN_PROCESS).equals(targets))
                    throw new IllegalArgumentException("post-quality repair requires IN_PROCESS routing for " + stage.stageCode());
            }
            if (stage.stageCode() != FileParseStageCode.BUSINESS_MATCH) continue;
            for (var round : PostQualityConfiguration.rounds(stage)) {
                validateInputRecipe(round.inputRecipe(), definition);
                var delegate = processorRegistry.require(round.processorCode(), round.processorVersion(), FileParseExecutionTarget.IN_PROCESS);
                var descriptor = delegate.descriptor();
                if (descriptor.stageCode() != FileParseStageCode.EXTRACT)
                    throw new IllegalArgumentException("post-quality repair delegate must be an IN_PROCESS EXTRACT processor");
                validateSafeParameters(round.parameters(), descriptor.safeParameterSchema());
                if (!round.usesFlowHost()) validateNoUnsafeProfileFields(objectMapper.valueToTree(round.parameters()));
            }
        }
    }

    private void validateInputRecipe(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe recipe,
            FileParseProfileDefinition definition) {
        if (recipe == null) return;
        io.saasforge.fileparsing.core.preprocess.FileParseInputRecipe.validate(recipe, objectMapper);
        if (preprocess == null) throw new IllegalArgumentException("input recipe registry unavailable");
        preprocess.validate(recipe);
        if (io.saasforge.fileparsing.core.preprocess.FileParseInputRecipe.pdf(recipe)
                && definition.stages().stream().anyMatch(stage -> !stage.skipped() && stage.stageCode() == FileParseStageCode.PREPROCESS
                && stage.safeParameters().containsKey("regions")))
            throw new IllegalArgumentException("PDF input recipes require whole-page sources; region preprocessing is unsupported");
    }

    private void validateExtractionStrategies(FileParseProfileDefinition definition) {
        for (var stage : definition.stages()) {
            if (stage.skipped() || stage.stageCode() != FileParseStageCode.EXTRACT) continue;
            validateLayoutRules(stage.processorCode(), stage.processorVersion(), stage.safeParameters());
            if (!io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.STRATEGY_PROCESSOR.equals(stage.processorCode())
                    || !"1".equals(stage.processorVersion())) continue;
            for (var strategy : io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.parse(stage.safeParameters(), objectMapper)) {
                validateInputRecipe(strategy.inputRecipe(), definition);
                var delegate = processorRegistry.require(strategy.processorCode(), strategy.processorVersion(), FileParseExecutionTarget.IN_PROCESS);
                var descriptor = delegate.descriptor();
                if (descriptor.stageCode() != FileParseStageCode.EXTRACT
                        || !descriptor.contentFailureReasons().containsAll(strategy.onContentFailure()))
                    throw new IllegalArgumentException("strategy policy requires a concrete EXTRACT delegate with declared content capabilities");
                validateSafeParameters(strategy.parameters(), descriptor.safeParameterSchema());
                validateNoUnsafeProfileFields(objectMapper.valueToTree(strategy.parameters()));
                validateLayoutRules(strategy.processorCode(), strategy.processorVersion(), strategy.parameters());
            }
        }
    }

    private void validateLayoutRules(String processor, String version, Map<String, Object> parameters) {
        if (("document.layout-extract".equals(processor) && "2".equals(version))
                || ("document.pdf-layout-extract".equals(processor)
                        && "1".equals(version)))
            io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine.validateRules(objectMapper.valueToTree(parameters.get("layoutRules")));
    }

    private static void validateRequiredArtifactRoles(
            FileParseProcessorDescriptor descriptor,
            Set<FileParseArtifactRole> availableArtifactRoles
    ) {
        for (FileParseArtifactRole role : descriptor.inputArtifactRoles()) {
            if (!availableArtifactRoles.contains(role)) {
                throw new IllegalArgumentException("input artifact role " + role + " is not produced by previous stages");
            }
        }
    }

    private static void validateRemoteOutputArtifactRoles(
            Map<String, Object> safeParameters,
            FileParseProcessorDescriptor descriptor
    ) {
        Object declared = safeParameters.get("remoteOutputArtifactRoles");
        if (declared == null) {
            return;
        }
        if (!(declared instanceof Iterable<?> roles)) {
            throw new IllegalArgumentException("remoteOutputArtifactRoles must be a collection");
        }
        for (Object value : roles) {
            FileParseArtifactRole role;
            try {
                role = FileParseArtifactRole.valueOf(String.valueOf(value));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("unknown remote output artifact role " + value, ex);
            }
            if (!descriptor.outputArtifactRoles().contains(role)) {
                throw new IllegalArgumentException("remote output artifact role " + role + " is not declared by processor");
            }
        }
    }

    private static void validateCheckpointPolicy(
            Map<String, Object> safeParameters,
            FileParseProcessorDescriptor descriptor
    ) {
        Object declared = safeParameters.get("checkpointTypes");
        validateCheckpointRejectionStatus(safeParameters);
        if (declared == null) {
            return;
        }
        if (!(declared instanceof Iterable<?> types)) {
            throw new IllegalArgumentException("checkpointTypes must be a collection");
        }
        for (Object value : types) {
            FileParseCheckpointType type;
            try {
                type = FileParseCheckpointType.valueOf(String.valueOf(value));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("unknown checkpoint type " + value, ex);
            }
            if (!descriptor.mayCreateCheckpointTypes().contains(type)) {
                throw new IllegalArgumentException("checkpoint type " + type + " is not declared by processor");
            }
        }
    }

    private static void validateCheckpointRejectionStatus(Map<String, Object> safeParameters) {
        Object value = safeParameters.get("checkpointRejectionStatus");
        if (value == null) {
            return;
        }
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException("checkpointRejectionStatus must be CANCELLED or FAILED");
        }
        FileParseRequestStatus status;
        try {
            status = FileParseRequestStatus.valueOf(text);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("checkpointRejectionStatus must be CANCELLED or FAILED", ex);
        }
        if (!CHECKPOINT_REJECTION_STATUSES.contains(status)) {
            throw new IllegalArgumentException("checkpointRejectionStatus must be CANCELLED or FAILED");
        }
    }

    private void validateSafeParameters(Map<String, Object> parameters, JsonNode schema) {
        validateJsonSchemaDocument(schema, "safeParameters schema");
        validateObjectSchemaRoot(schema, "safeParameters schema");
        try {
            Schema compiled = schemaRegistry.getSchema(schema);
            if (!compiled.validate(objectMapper.valueToTree(parameters == null ? Map.of() : parameters)).isEmpty()) {
                throw new IllegalArgumentException("safeParameters violates processor schema");
            }
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("safeParameters schema is invalid", ex);
        }
    }

    private void validateOutputSchema(JsonNode outputSchema) {
        if (outputSchema == null || !outputSchema.isObject()) {
            throw new IllegalArgumentException("profile output JSON Schema must be a JSON object");
        }
        validateJsonSchemaDocument(outputSchema, "profile output schema");
        validateObjectSchemaRoot(outputSchema, "profile output schema");
        try {
            schemaRegistry.getSchema(outputSchema);
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("profile output schema is invalid", ex);
        }
    }

    private static void validateObjectSchemaRoot(JsonNode schema, String subject) {
        JsonNode type = schema.get("type");
        if (type != null && (!type.isTextual() || !"object".equals(type.textValue()))) {
            throw new IllegalArgumentException(subject + " must describe an object");
        }
    }

    private static void validateJsonSchemaDocument(JsonNode schema, String subject) {
        try {
            validateJsonSubschema(schema, "$");
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(subject + " is invalid: " + exception.getMessage(), exception);
        }
    }

    private static void validateJsonSubschema(JsonNode schema, String path) {
        if (schema == null || schema.isNull()) {
            throw new IllegalArgumentException(path + " must be a JSON Schema object or boolean");
        }
        if (schema.isBoolean()) {
            return;
        }
        if (!schema.isObject()) {
            throw new IllegalArgumentException(path + " must be a JSON Schema object or boolean");
        }
        validateJsonSchemaTypeKeyword(schema.get("type"), path + "/type");
        validateJsonSchemaPropertiesKeyword(schema.get("properties"), path + "/properties", false);
        validateJsonSchemaPropertiesKeyword(schema.get("patternProperties"), path + "/patternProperties", true);
        validateJsonSchemaPropertiesKeyword(schema.get("$defs"), path + "/$defs", false);
        validateJsonSchemaPropertiesKeyword(schema.get("definitions"), path + "/definitions", false);
        validateJsonSchemaPropertiesKeyword(schema.get("dependentSchemas"), path + "/dependentSchemas", false);
        validateJsonSchemaSubschemaKeyword(schema.get("items"), path + "/items");
        validateJsonSchemaSubschemaKeyword(schema.get("additionalProperties"), path + "/additionalProperties");
        validateJsonSchemaSubschemaKeyword(schema.get("unevaluatedProperties"), path + "/unevaluatedProperties");
        validateJsonSchemaSubschemaKeyword(schema.get("contains"), path + "/contains");
        validateJsonSchemaSubschemaKeyword(schema.get("not"), path + "/not");
        validateJsonSchemaSubschemaKeyword(schema.get("if"), path + "/if");
        validateJsonSchemaSubschemaKeyword(schema.get("then"), path + "/then");
        validateJsonSchemaSubschemaKeyword(schema.get("else"), path + "/else");
        validateJsonSchemaSubschemaArrayKeyword(schema.get("prefixItems"), path + "/prefixItems");
        validateJsonSchemaSubschemaArrayKeyword(schema.get("allOf"), path + "/allOf");
        validateJsonSchemaSubschemaArrayKeyword(schema.get("anyOf"), path + "/anyOf");
        validateJsonSchemaSubschemaArrayKeyword(schema.get("oneOf"), path + "/oneOf");
        validateJsonSchemaRequiredKeyword(schema.get("required"), path + "/required");
        validateJsonSchemaPatternKeyword(schema.get("pattern"), path + "/pattern");
        validateJsonSchemaEnumKeyword(schema.get("enum"), path + "/enum");
        validateJsonSchemaNumericKeywords(schema, path);
    }

    private static void validateJsonSchemaTypeKeyword(JsonNode type, String path) {
        if (type == null) {
            return;
        }
        if (type.isTextual()) {
            validateJsonSchemaTypeName(type.textValue(), path);
            return;
        }
        if (type.isArray()) {
            Set<String> values = new HashSet<>();
            for (JsonNode item : type) {
                if (!item.isTextual()) {
                    throw new IllegalArgumentException(path + " array items must be text");
                }
                validateJsonSchemaTypeName(item.textValue(), path);
                if (!values.add(item.textValue())) {
                    throw new IllegalArgumentException(path + " must not contain duplicate values");
                }
            }
            if (values.isEmpty()) {
                throw new IllegalArgumentException(path + " must not be empty");
            }
            return;
        }
        throw new IllegalArgumentException(path + " must be text or text array");
    }

    private static void validateJsonSchemaTypeName(String value, String path) {
        if (!JSON_SCHEMA_PRIMITIVE_TYPES.contains(value)) {
            throw new IllegalArgumentException(path + " contains unsupported type " + value);
        }
    }

    private static void validateJsonSchemaPropertiesKeyword(
            JsonNode properties,
            String path,
            boolean compilePropertyNames
    ) {
        if (properties == null) {
            return;
        }
        if (!properties.isObject()) {
            throw new IllegalArgumentException(path + " must be an object");
        }
        Iterator<Map.Entry<String, JsonNode>> fields = properties.properties().iterator();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            if (compilePropertyNames) {
                try {
                    Pattern.compile(field.getKey());
                } catch (PatternSyntaxException exception) {
                    throw new IllegalArgumentException(path + " property name is not a regex: " + field.getKey(), exception);
                }
            }
            validateJsonSubschema(field.getValue(), path + "/" + field.getKey());
        }
    }

    private static void validateJsonSchemaSubschemaKeyword(JsonNode schema, String path) {
        if (schema == null) {
            return;
        }
        validateJsonSubschema(schema, path);
    }

    private static void validateJsonSchemaSubschemaArrayKeyword(JsonNode schemas, String path) {
        if (schemas == null) {
            return;
        }
        if (!schemas.isArray() || schemas.isEmpty()) {
            throw new IllegalArgumentException(path + " must be a non-empty array");
        }
        for (int index = 0; index < schemas.size(); index++) {
            validateJsonSubschema(schemas.get(index), path + "/" + index);
        }
    }

    private static void validateJsonSchemaRequiredKeyword(JsonNode required, String path) {
        if (required == null) {
            return;
        }
        if (!required.isArray()) {
            throw new IllegalArgumentException(path + " must be an array");
        }
        Set<String> values = new HashSet<>();
        for (JsonNode item : required) {
            if (!item.isTextual()) {
                throw new IllegalArgumentException(path + " items must be text");
            }
            if (!values.add(item.textValue())) {
                throw new IllegalArgumentException(path + " must not contain duplicate values");
            }
        }
    }

    private static void validateJsonSchemaPatternKeyword(JsonNode pattern, String path) {
        if (pattern == null) {
            return;
        }
        if (!pattern.isTextual()) {
            throw new IllegalArgumentException(path + " must be text");
        }
        try {
            Pattern.compile(pattern.textValue());
        } catch (PatternSyntaxException exception) {
            throw new IllegalArgumentException(path + " must be a valid regex", exception);
        }
    }

    private static void validateJsonSchemaEnumKeyword(JsonNode values, String path) {
        if (values == null) {
            return;
        }
        if (!values.isArray() || values.isEmpty()) {
            throw new IllegalArgumentException(path + " must be a non-empty array");
        }
    }

    private static void validateJsonSchemaNumericKeywords(JsonNode schema, String path) {
        for (String keyword : JSON_SCHEMA_NON_NEGATIVE_INTEGER_KEYWORDS) {
            JsonNode value = schema.get(keyword);
            if (value != null && (!value.isIntegralNumber() || value.longValue() < 0)) {
                throw new IllegalArgumentException(path + "/" + keyword + " must be a non-negative integer");
            }
        }
        for (String keyword : JSON_SCHEMA_NUMERIC_KEYWORDS) {
            JsonNode value = schema.get(keyword);
            if (value != null && !value.isNumber()) {
                throw new IllegalArgumentException(path + "/" + keyword + " must be a number");
            }
        }
    }

    private static void validateReviewPolicy(FileParseProfileDefinition.ReviewPolicy reviewPolicy) {
        if (!reviewPolicy.required()) {
            throw new IllegalArgumentException("profile review policy must require human review");
        }
    }

    private void validateRetentionPolicy(FileParseProfileDefinition.RetentionPolicy retentionPolicy) {
        if (retentionPolicy.intermediateDays() > properties.getIntermediateRetention().toDays()) {
            throw new IllegalArgumentException("profile intermediate retention exceeds configured bound");
        }
    }

    private static void validateNoUnsafeProfileFields(JsonNode node) {
        validateNoUnsafeProfileFields(node, "");
    }

    private static void validateNoUnsafeProfileFields(JsonNode node, String path) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                String normalizedName = field.getKey().replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
                for (String forbidden : FORBIDDEN_PROFILE_FIELD_TOKENS) {
                    if (isForbiddenFieldName(normalizedName, forbidden)) {
                        throw new IllegalArgumentException("forbidden profile field: " + path + "/" + field.getKey());
                    }
                }
                validateNoUnsafeProfileFields(field.getValue(), path + "/" + field.getKey());
            }
            return;
        }
        if (node.isArray()) {
            for (int index = 0; index < node.size(); index++) {
                validateNoUnsafeProfileFields(node.get(index), path + "/" + index);
            }
            return;
        }
        if (node.isTextual()) {
            String value = node.textValue().trim().toLowerCase(Locale.ROOT);
            if (value.startsWith("http://") || value.startsWith("https://") || value.startsWith("jdbc:")) {
                throw new IllegalArgumentException("forbidden profile field value: " + path);
            }
        }
    }

    private static boolean isForbiddenFieldName(String normalizedName, String forbidden) {
        return normalizedName.equals(forbidden)
                || normalizedName.startsWith(forbidden)
                || normalizedName.endsWith(forbidden);
    }
}
