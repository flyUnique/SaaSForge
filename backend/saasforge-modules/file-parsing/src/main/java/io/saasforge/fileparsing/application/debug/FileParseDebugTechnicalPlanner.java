package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine;
import io.saasforge.fileparsing.core.preprocess.FileParseInputRecipe;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.OcrProfileSelection;
import io.saasforge.ocr.application.OcrProviderRegistry;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Internal pure planning after Source/Target authorization. It grants no execution or File access. */
public final class FileParseDebugTechnicalPlanner {
    private final FileParseProjectionTransformRegistry transforms;
    private final FileParsePreprocessRegistry recipes;
    private final OcrExecutionProfileRegistry ocr;
    private final io.saasforge.ocr.application.OcrProviderRegistry providers;
    private final ObjectMapper json;
    private final long maximumInputBytes;
    public FileParseDebugTechnicalPlanner(FileParseProjectionTransformRegistry transforms, FileParsePreprocessRegistry recipes,
            OcrExecutionProfileRegistry ocr, ObjectMapper json) {
        this(transforms,recipes,ocr,json,20L * 1024 * 1024);
    }
    public FileParseDebugTechnicalPlanner(FileParseProjectionTransformRegistry transforms, FileParsePreprocessRegistry recipes,
            OcrExecutionProfileRegistry ocr, ObjectMapper json, long maximumInputBytes) {
        this(transforms,recipes,ocr,null,json,maximumInputBytes);
    }
    public FileParseDebugTechnicalPlanner(FileParseProjectionTransformRegistry transforms, FileParsePreprocessRegistry recipes,
            OcrExecutionProfileRegistry ocr, io.saasforge.ocr.application.OcrProviderRegistry providers, ObjectMapper json, long maximumInputBytes) {
        this.transforms = transforms; this.recipes = recipes; this.ocr = ocr; this.providers = providers; this.json = json;
        if (maximumInputBytes < 1) throw invalid("INPUT_BUDGET");
        this.maximumInputBytes = maximumInputBytes;
    }
    private java.util.function.Supplier<io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission> flowAdmission=()->null;
    public FileParseDebugTechnicalPlanner withFlowAdmission(
            io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission admission) {
        java.util.Objects.requireNonNull(admission);return withFlowAdmissionSupplier(()->admission);
    }
    public FileParseDebugTechnicalPlanner withFlowAdmissionSupplier(java.util.function.Supplier<io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission> admission) {
        this.flowAdmission=java.util.Objects.requireNonNull(admission);return this;
    }
    private StageDefinition verifyFlow(FileParseDebugTarget target, StageDefinition stage) {
        var admission=flowAdmission.get();
        if (admission == null) throw invalid("FLOW_ADMISSION_UNAVAILABLE");
        admission.verifyDebugStage(target.definition(), stage);
        return stage;
    }
    public FileParseDebugTechnicalPlan prepare(FileParseVerifiedDebugSource source, FileParseDebugTarget target,
            Mode mode, FileParseDebugAiDependencies ai) {
        return prepare(source,target,mode,ai,null);
    }

    FileParseDebugTechnicalPlan prepare(FileParseVerifiedDebugSource source, FileParseDebugTarget target,
            Mode mode, FileParseDebugAiDependencies ai, FileParseDebugTechnicalPlan acceptedOcrRoutes) {
        if (!source.scope().sourceAppId().equals(target.appId()) || mode == Mode.PARSE_COMPARE && (ai == null || !ai.scope().equals(source.scope())
                || !ai.targetDigest().equals(target.digest()) || ai.mode() != mode)) throw invalid("SCOPE");
        var stages = target.definition().stages().stream().filter(stage -> !Set.of(FileParseStageCode.BUSINESS_MATCH,FileParseStageCode.BUSINESS_VALIDATE,FileParseStageCode.BUILD_CANDIDATE).contains(stage.stageCode()))
                .filter(stage -> !stage.skipped()
                && (stage.frozenFlow() != null || FileParseProjectionTransformRegistry.STAGES.contains(stage.stageCode()) || stage.stageCode() == FileParseStageCode.NORMALIZE))
                .sorted(java.util.Comparator.comparing(StageDefinition::stageCode)).map(stage -> {
                    if (stage.frozenFlow() != null) return verifyFlow(target, stage);
                    if (io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission.isHost(stage))
                        throw invalid("FLOW_BINDING_REQUIRED");
                    if (FileParseProjectionTransformRegistry.STAGES.contains(stage.stageCode())) {
                        transforms.verify(stage);
                        return stage;
                    }
                    if (!stage.processorCode().equals("builtin.normalize") || !stage.processorVersion().equals("1")) throw invalid("NORMALIZE_UNSUPPORTED");
                    return stage;
                }).toList();
        var extracts = target.definition().stages().stream().filter(stage -> stage.stageCode() == FileParseStageCode.EXTRACT && !stage.skipped()).toList();
        if (extracts.size() != 1) throw invalid("EXTRACT_REQUIRED");
        var extract = extracts.getFirst();
        List<FileParseDebugTechnicalPlan.Root> roots = new ArrayList<>();
        for (var selected : source.selection().roots()) {
            var root = source.roots().stream().filter(value -> value.selection().equals(selected)).findFirst().orElse(null);
            if (mode == Mode.RULE_REPLAY && (root == null || root.replayInputs().isEmpty())) throw invalid("REPLAY_DATA_MISSING");
            List<FileParseDebugTechnicalPlan.Input> inputs = root == null ? List.of() : root.replayInputs().stream().map(input -> {
                var artifact = source.artifacts().stream().filter(value -> value.artifactId().equals(input.artifactId())).findFirst().orElseThrow();
                return new FileParseDebugTechnicalPlan.Input(input.artifactId(),input.producerUnitId(),artifact.artifactRole(),input.sourceArtifactIds());
            }).toList();
            String code = selected.rootCode() == null ? "input" : selected.rootCode();
            var calls = calls(source,target,mode,ai,extract,selected.pageArtifactIds(),acceptedOcrRoutes);
            var sourceRecipes = source.preprocess().stream().filter(value -> selected.pageArtifactIds().contains(value.artifactId())
                    || inputs.stream().anyMatch(input -> input.sourceArtifactIds().contains(value.artifactId()))).toList();
            roots.add(new FileParseDebugTechnicalPlan.Root(code,selected.groupId(),root == null ? null : root.unitId(),
                    selected.pageArtifactIds(),inputs,sourceRecipes,calls));
        }
        long pageCount = roots.stream().flatMap(root -> root.pageArtifactIds().stream()).distinct().mapToLong(id -> source.media().stream().filter(m -> m.artifactId().equals(id) && "application/pdf".equals(m.contentType()))
                .mapToLong(m -> m.frames() == null ? 0 : m.frames()).findFirst().orElse(1)).sum();
        if (pageCount > target.definition().inputPolicy().maxPages()) throw invalid("PAGE_BUDGET_EXCEEDED");
        for (var root : roots) for (Long id : root.pageArtifactIds()) {
            var media = source.media().stream().filter(value -> value.artifactId().equals(id)).findFirst().orElse(null);
            if (media != null && media.width() != null && media.height() != null
                    && (long) media.width() * media.height() > target.definition().inputPolicy().maxPixelsPerPage()) throw invalid("PIXEL_BUDGET_EXCEEDED");
        }
        int bytes = (int) Math.min(20L * 1024 * 1024,Math.min(maximumInputBytes,target.definition().inputPolicy().maxBytes()));
        var limits = new io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor.Limits(bytes,64,200_000,10_000,10_000);
        return new FileParseDebugTechnicalPlan(1,mode,source.sourceDigest(),target.digest(),mode==Mode.RULE_REPLAY?FileParseRuleReplayEngine.implementationDigest():FileParseDebugCompareService.implementationDigest(),
                limits,target.definition().outputSchema(),stages,roots);
    }
    private List<FileParseDebugTechnicalPlan.Call> calls(FileParseVerifiedDebugSource source, FileParseDebugTarget target,
            Mode mode, FileParseDebugAiDependencies ai, StageDefinition extract, List<Long> pages,
            FileParseDebugTechnicalPlan acceptedOcrRoutes) {
        if (io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission.isHost(extract)) {
            verifyFlow(target, extract);
            var routes = mode == Mode.RULE_REPLAY ? List.<FileParseDebugPlan.Route>of() : extract.frozenFlow().plan().targetBindings().values().stream()
                    .filter(binding -> binding.kind() == io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding.Kind.OCR
                            || binding.kind() == io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding.Kind.AI
                            || binding.kind() == io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding.Kind.REMOTE_TOOL)
                    .map(binding -> new FileParseDebugPlan.Route(binding.kind().name().toLowerCase(java.util.Locale.ROOT),
                            binding.targetCode(), binding.bindingDigest())).distinct().toList();
            return List.of(new FileParseDebugTechnicalPlan.Call("flow:extract",pages,extract,null,target.definition().outputSchema(),routes));
        }
        if (ExtractionStrategyConfiguration.STRATEGY_PROCESSOR.equals(extract.processorCode())) {
            if (!extract.processorVersion().equals("1")) throw invalid("EXTRACT_UNSUPPORTED");
            var result = new ArrayList<FileParseDebugTechnicalPlan.Call>();
            for (var strategy : ExtractionStrategyConfiguration.parse(extract.safeParameters(),json)) {
                var delegate = new StageDefinition(FileParseStageCode.EXTRACT,strategy.processorCode(),strategy.processorVersion(),
                        extract.routePolicyCode(),extract.weight(),false,strategy.parameters());
                result.addAll(delegateCalls(source,target,mode,ai,delegate,pages,"strategy:" + strategy.code(),strategy.inputRecipe(),acceptedOcrRoutes).stream().map(call -> call.withStrategy(strategy)).toList());
            }
            return result;
        }
        return delegateCalls(source,target,mode,ai,extract,pages,"extract",FileParseInputRecipe.parse(json.valueToTree(extract.safeParameters()).get("inputRecipe"),json),acceptedOcrRoutes);
    }
    private static List<FileParseDebugPlan.Route> frozenOcrRoute(FileParseDebugTechnicalPlan accepted,
            StageDefinition extract, String location, tools.jackson.databind.JsonNode parameters) {
        var routes = accepted.roots().stream().flatMap(root -> root.calls().stream())
                .filter(call -> call.extraction().equals(extract) && call.location().startsWith(location + ":page:"))
                .map(FileParseDebugTechnicalPlan.Call::routes).distinct().toList();
        if (routes.size() != 1 || routes.getFirst().size() != 1) throw invalid("OCR_ROUTE_EVIDENCE_INVALID");
        var route = routes.getFirst().getFirst();
        boolean explicitProfile = parameters.path("executionProfile").isObject();
        if (!"ocr".equals(route.kind()) || (explicitProfile ? !route.profile().matches("[a-f0-9]{64}") : !"default".equals(route.profile()))
                || parameters.has("ocrProviderCode") && !OcrProviderRegistry.canonicalCode(parameters.path("ocrProviderCode").asText()).equals(route.provider()))
            throw invalid("OCR_ROUTE_EVIDENCE_INVALID");
        return routes.getFirst();
    }

    private List<FileParseDebugTechnicalPlan.Call> delegateCalls(FileParseVerifiedDebugSource source, FileParseDebugTarget target,
            Mode mode, FileParseDebugAiDependencies ai, StageDefinition extract, List<Long> pages, String location,
            FileParsePreprocessRecipe recipe, FileParseDebugTechnicalPlan acceptedOcrRoutes) {
        var p = json.valueToTree(extract.safeParameters());
        String code = extract.processorCode();
        boolean layout = code.equals("document.layout-extract") && extract.processorVersion().equals("2");
        boolean nativeOcr = code.equals("document.ocr-extract") && extract.processorVersion().equals("1");
        boolean structured = Set.of("builtin.document-multimodal-ai-extract-v1","builtin.native-extract","structured-text.ai-extract").contains(code)
                && extract.processorVersion().equals("1");
        if (!layout && !nativeOcr && !structured) throw invalid("EXTRACT_UNSUPPORTED");
        if (layout) LayoutFieldExtractionEngine.validateRules(p.path("layoutRules"));
        if (recipe != null) recipes.validate(recipe);
        if (code.equals("builtin.native-extract") && recipe != null) throw invalid("NATIVE_RECIPE_MUST_PRODUCE_NATIVE_CONTENT");
        var schema = p.path("outputSchema").isObject() ? p.path("outputSchema") : target.definition().outputSchema();
        if (mode == Mode.RULE_REPLAY) return List.of(new FileParseDebugTechnicalPlan.Call(location,pages,extract,recipe,schema,List.of()));
        List<FileParseDebugPlan.Route> routes = List.of();
        if (layout || nativeOcr) {
            if (acceptedOcrRoutes != null) {
                routes = frozenOcrRoute(acceptedOcrRoutes,extract,location,p);
            } else if (p.path("executionProfile").isObject()) {
                var selection = new OcrProfileSelection(p.path("executionProfile").path("code").asText(),p.path("executionProfile").path("version").asText());
                var profile = ocr.freeze(source.scope().sourceAppId(),selection);
                if (p.has("ocrProviderCode") && !io.saasforge.ocr.application.OcrProviderRegistry.canonicalCode(p.path("ocrProviderCode").asText()).equals(profile.providerCode()))
                    throw invalid("OCR_PROFILE_PROVIDER_CONFLICT");
                routes = List.of(new FileParseDebugPlan.Route("ocr",profile.providerCode(),profile.digest()));
            } else {
                if (providers == null) throw invalid("OCR_CAPABILITY_UNAVAILABLE");
                // Native synchronous OCR deliberately has no profile in this route. Freeze the actual server selection.
                String provider = providers.selectCode(p.has("ocrProviderCode") ? p.path("ocrProviderCode").asText() : null);
                routes = List.of(new FileParseDebugPlan.Route("ocr",provider,"default"));
            }
        } else if (code.equals("builtin.document-multimodal-ai-extract-v1") || code.equals("structured-text.ai-extract")) {
            var dependency = ai.require(code.equals("structured-text.ai-extract") ? ai.generationPolicy().structuredTextUseCaseCode() : p.path("aiUseCaseCode").asText());
            routes = List.of(dependency.route());
        }
        if (layout || nativeOcr) {
            var result = new ArrayList<FileParseDebugTechnicalPlan.Call>();
            for (int index=0;index<pages.size();index++) {
                Long id=pages.get(index);
                var media=source.media().stream().filter(m -> m.artifactId().equals(id)).findFirst().orElseThrow();
                boolean pdf=media.contentType().equals("application/pdf");
                var effective=recipe;
                if (pdf && effective==null) effective=pdfRecipe(target);
                if (effective!=null) recipes.validate(effective);
                if (pdf && (media.frames()==null || media.frames()<1)) throw invalid("PDF_PAGES_MISSING");
                for (int page=0;page<(pdf?media.frames():1);page++) result.add(new FileParseDebugTechnicalPlan.Call(
                        location+":page:"+index+(pdf?":pdf:"+page:""),List.of(id),extract,effective,schema,routes,null,pdf?page:null));
            }
            return result;
        }
        boolean hasPdf=pages.stream().anyMatch(id -> source.media().stream().anyMatch(m -> m.artifactId().equals(id) && m.contentType().equals("application/pdf")));
        if(hasPdf && recipe==null) {
            if(code.equals("builtin.document-multimodal-ai-extract-v1")) recipe=pdfRecipe(target);
            else {
                var identity=io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation.descriptor(); recipes.require(identity);
                recipe=new FileParsePreprocessRecipe("debug-pdf-text","1",List.of(new FileParsePreprocessRecipe.Step(identity,java.util.Map.of())));
            }
        }
        return List.of(new FileParseDebugTechnicalPlan.Call(location,pages,extract,recipe,schema,routes));
    }
    private FileParsePreprocessRecipe pdfRecipe(FileParseDebugTarget target) {
        var operation=io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation.descriptor(false);
        recipes.require(operation);
        return new FileParsePreprocessRecipe("debug-pdf-render","1",List.of(new FileParsePreprocessRecipe.Step(operation,
                java.util.Map.of("dpi",150,"maxPages",target.definition().inputPolicy().maxPages(),
                        "maxPixels",target.definition().inputPolicy().maxPixelsPerPage(),"maxOutputBytes",Math.min(maximumInputBytes,target.definition().inputPolicy().maxBytes())))));
    }
    private static IllegalArgumentException invalid(String reason) { return new IllegalArgumentException("FILE_PARSE_DEBUG_" + reason); }
}
