package io.saasforge.fileparsing.application.preprocess;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseDerivedInputBinding;
import io.saasforge.fileparsing.core.flow.FileParseRepairSource;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.preprocess.FileParseInputRecipe;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.ArrayList;

/** One expected plan for execution, recovery, content witnesses and final adoption. Read-only verification never prepares. */
public final class FileParseExpectedChildPlanner {
    private final Supplier<FileParsePreprocessService> preprocess;
    private final Supplier<FileParsePreprocessUnitRepository> units;
    private final Supplier<FileParseArtifactRepository> artifacts;
    private final Supplier<FileParsePreprocessRegistry> registry;
    private final ObjectMapper mapper;
    private final Supplier<io.saasforge.fileparsing.port.FileParseProfileRepository> profiles;
    private final Supplier<io.saasforge.fileparsing.port.FileParseRequestRepository> requests;
    private final Supplier<io.saasforge.fileparsing.port.FileParseStageReceiptRepository> receipts;
    private final Supplier<io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions> transactions;
    public FileParseExpectedChildPlanner(Supplier<FileParsePreprocessService> preprocess,
            Supplier<FileParsePreprocessUnitRepository> units, Supplier<FileParseArtifactRepository> artifacts,
            Supplier<FileParsePreprocessRegistry> registry, ObjectMapper mapper) {
        this(preprocess, units, artifacts, registry, mapper, null, null, null, null);
    }
    public FileParseExpectedChildPlanner(Supplier<FileParsePreprocessService> preprocess,
            Supplier<FileParsePreprocessUnitRepository> units, Supplier<FileParseArtifactRepository> artifacts,
            Supplier<FileParsePreprocessRegistry> registry, ObjectMapper mapper,
            Supplier<io.saasforge.fileparsing.port.FileParseProfileRepository> profiles,
            Supplier<io.saasforge.fileparsing.port.FileParseRequestRepository> requests,
            Supplier<io.saasforge.fileparsing.port.FileParseStageReceiptRepository> receipts,
            Supplier<io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions> transactions) {
        this.profiles = profiles; this.requests = requests; this.receipts = receipts; this.transactions = transactions;
        this.preprocess = preprocess; this.units = units; this.artifacts = artifacts; this.registry = registry; this.mapper = mapper;
    }
    public FileParseUnitPlan strategy(FileParseUnitSnapshot root, ExtractionStrategyConfiguration.Strategy strategy,
            FileParseProcessorContext preparation) {
        return derive(root, ExtractionStrategyConfiguration.childPlan(root.plan(), strategy, mapper), strategy.inputRecipe(), preparation);
    }
    public FileParseUnitPlan repair(FileParseUnitSnapshot root, PostQualityConfiguration.Round round, FileParseProcessorContext preparation) {
        return derive(root, originalRepair(root, round, mapper), round.inputRecipe(), preparation);
    }
    public static FileParseUnitPlan originalRepair(FileParseUnitSnapshot root, PostQualityConfiguration.Round round, ObjectMapper mapper) {
        String code = "repair-" + CanonicalJson.sha256Hex(mapper.valueToTree(List.of(root.plan().unitCode(), round.code(), root.generation(), root.attempt(), root.resultDigest())));
        var base = new FileParseUnitPlan(code, root.plan().groupId(), root.plan().artifactIds(), root.plan().profileVersionId(),
                root.plan().businessHandlerCode(), round.processorCode(), round.processorVersion(), round.parameters(), root.plan().inputDigest(),
                root.plan().unitCode(), FileParseUnitKind.REPAIR, new FileParseRepairSource(root.generation(), root.attempt(), root.resultDigest()));
        return base;
    }
    public void verify(FileParseUnitSnapshot root, FileParseUnitPlan child) {
        FileParseUnitPlan expected;
        if (child.kind() == FileParseUnitKind.STRATEGY) {
            var strategy = ExtractionStrategyConfiguration.parseFrozenRoot(root.plan(), mapper).stream()
                    .filter(value -> ExtractionStrategyConfiguration.childPlan(root.plan(), value, mapper).unitCode().equals(child.unitCode()))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException("unknown frozen strategy"));
            expected = strategy(root, strategy, null);
        } else {
            if (profiles == null || requests == null) throw new IllegalArgumentException("repair recipe authority unavailable");
            var request = requests.get().findSnapshotById(root.scope().tenantId(), root.scope().sourceAppId(), root.scope().requestId()).orElseThrow();
            var target = profiles.get().findVersionById(root.scope().sourceAppId(), root.plan().profileVersionId()).orElseThrow();
            var rootProfile = profiles.get().findVersionById(root.scope().sourceAppId(), request.profileVersionId()).orElseThrow();
            var round = PostQualityConfiguration.parse(PostQualityConfiguration.matchParameters(target, rootProfile), mapper).stream()
                    .filter(value -> originalRepair(root, value, mapper).unitCode().equals(child.unitCode())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("repair input recipe differs from published round"));
            expected = repair(root, round, null);
        }
        if (!digest(expected).equals(digest(child))) throw new IllegalArgumentException("derived child differs from authoritative prepared inputs");
    }
    private FileParseUnitPlan derive(FileParseUnitSnapshot root, FileParseUnitPlan base, FileParsePreprocessRecipe recipe,
            FileParseProcessorContext preparation) {
        if (recipe == null) return base;
        var expectedStage = base.kind() == FileParseUnitKind.STRATEGY ? io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT
                : io.saasforge.fileparsing.core.stage.FileParseStageCode.BUSINESS_MATCH;
        if (preparation != null && preparation.stageCode() != expectedStage) throw new IllegalArgumentException("derived preparation uses the wrong stage receipt");
        if (profiles != null && requests != null) {
            var request = requests.get().findSnapshotById(root.scope().tenantId(), root.scope().sourceAppId(), root.scope().requestId()).orElseThrow();
            var rootProfile = profiles.get().findVersionById(root.scope().sourceAppId(), request.profileVersionId()).orElseThrow();
            var target = profiles.get().findVersionById(root.scope().sourceAppId(), root.plan().profileVersionId()).orElseThrow();
            io.saasforge.fileparsing.core.preprocess.FileParseInputRecipeProfiles.requireEffective(rootProfile.stageConfig(), target.stageConfig(), mapper);
        }
        FileParseInputRecipe.validate(recipe, mapper);
        if (preparation != null) registry.get().validate(recipe);
        else recipe.steps().forEach(step -> registry.get().requireIdentity(step.operation()));
        var metadata = read(() -> artifacts.get().findByRequestId(root.scope().tenantId(), root.scope().sourceAppId(), root.scope().requestId()));
        var prepared = read(() -> units.get().findByRequest(root.scope()));
        List<FileParseDerivedInputBinding.Source> sources = new ArrayList<>();
        for (Long id : root.plan().artifactIds()) {
            var original = artifact(root, metadata, id);
            var source = original;
            if (FileParseInputRecipe.pdf(recipe)) {
                if (original.safeSummary().containsKey("geometry")) throw new IllegalArgumentException("PDF input recipe does not support cropped source");
                source = pdfSource(root, original, metadata, prepared);
            } else if (!original.contentType().startsWith("image/")) throw new IllegalArgumentException("image input recipe requires an image source");
            if (FileParseInputRecipe.pdf(recipe) && original.pageIndex() == null) throw new IllegalArgumentException("PDF recipe requires an actual frozen page index");
            var effective = new FileParsePreprocessRecipe("variant-" + digest(List.of(root.unitId(), base.unitCode(), id, recipe.digest())), recipe.version(), boundedSteps(root, recipe));
            var plan = new FileParsePreprocessPlan("variant-" + digest(List.of(root.unitId(), base.unitCode(), id)), source.artifactId(),
                    source.checksumSha256(), original.pageIndex(), 0, effective, FileParseArtifactRole.PREPROCESS_PAGE,
                    FileParseInputRecipe.pdf(recipe) ? FileParseArtifactRelationType.PDF_RENDERED_PAGE : FileParseArtifactRelationType.IMAGE_DERIVED_TO);
            if (preparation != null) {
                preprocess.get().prepare(preparation, List.of(plan));
                prepared = read(() -> units.get().findByRequest(root.scope()));
                metadata = read(() -> artifacts.get().findByRequestId(root.scope().tenantId(), root.scope().sourceAppId(), root.scope().requestId()));
            }
            var unit = prepared.stream().filter(value -> value.plan().unitCode().equals(plan.unitCode())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("derived input has no durable successful preparation"));
            var result = unit.result();
            if (!root.scope().equals(unit.context().scope()) || unit.state() != FileParsePreprocessUnit.State.SUCCEEDED
                    || !digest(plan).equals(digest(unit.plan())) || result == null || !unit.id().equals(result.unitId())
                    || result.attempt() != unit.attempt() || result.generation() != unit.context().generation()
                    || !plan.digest().equals(result.planDigest()) || result.generation() > root.generation() && base.kind() == FileParseUnitKind.STRATEGY
                    || result.geometry() == null)
                throw new IllegalArgumentException("derived input preparation identity changed");
            if (!Objects.equals(result.artifact().stageReceiptId(), unit.context().receiptId()))
                throw new IllegalArgumentException("derived preparation artifact receipt changed");
            if (receipts != null) {
                var receipt = receipts.get().findById(root.scope().tenantId(), root.scope().sourceAppId(), unit.context().receiptId()).orElseThrow();
                if (!root.scope().requestId().equals(receipt.requestId()) || receipt.stageCode() != expectedStage
                        || receipt.requestGeneration() != result.generation())
                    throw new IllegalArgumentException("derived preparation receipt identity changed");
            }
            if (!artifactDigest(artifact(root, metadata, result.artifact().artifactId())).equals(artifactDigest(result.artifact()))
                    || !FileParseInputRecipe.pdf(recipe) && (!Objects.equals(original.width(), result.geometry().sourceWidth())
                    || !Objects.equals(original.height(), result.geometry().sourceHeight())))
                throw new IllegalArgumentException("prepared image differs from current artifact or source dimensions");
            var geometry = result.geometry();
            if (FileParseInputRecipe.pdf(recipe)) {
                if (original.width() == null || original.height() == null) throw new IllegalArgumentException("PDF variant needs a verified original raster");
                geometry = io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.scale(original.width(), original.height(),
                        geometry.sourceWidth(), geometry.sourceHeight()).compose(geometry);
            }
            sources.add(new FileParseDerivedInputBinding.Source(id, original.checksumSha256(), digest(original),
                    source.artifactId(), source.checksumSha256(), unit.id(), plan.digest(), result.generation(), result.attempt(),
                    result.artifact().artifactId(), result.artifact().checksumSha256(), geometry));
        }
        var binding = new FileParseDerivedInputBinding(root.unitId(), digest(root.plan()), recipe, sources);
        return new FileParseUnitPlan(base.unitCode(), base.groupId(), sources.stream().map(FileParseDerivedInputBinding.Source::artifactId).toList(),
                base.profileVersionId(), base.businessHandlerCode(), base.processorCode(), base.processorVersion(), base.parameters(),
                digest(Map.of("rootInputDigest", root.plan().inputDigest(), "derivedInputBinding", binding)), base.parentUnitCode(), base.kind(), base.repairSource(), binding);
    }
    private List<FileParsePreprocessRecipe.Step> boundedSteps(FileParseUnitSnapshot root, FileParsePreprocessRecipe recipe) {
        if (profiles == null) return recipe.steps();
        var profile = profiles.get().findVersionById(root.scope().sourceAppId(), root.plan().profileVersionId()).orElseThrow();
        if (!root.scope().sourceAppId().equals(profile.appId()) || profile.status() != io.saasforge.fileparsing.core.profile.FileParseProfileVersion.Status.PUBLISHED)
            throw new IllegalArgumentException("variant Profile is unavailable");
        return recipe.steps().stream().map(step -> {
            var parameters = new java.util.LinkedHashMap<>(step.parameters());
            long bytes = profile.inputPolicy().maxBytes(), pixels = profile.inputPolicy().maxPixelsPerPage();
            if (parameters.get("maxOutputBytes") instanceof Number limit) bytes = Math.min(bytes, limit.longValue());
            if (parameters.get("maxPixels") instanceof Number limit) pixels = Math.min(pixels, limit.longValue());
            parameters.put("maxOutputBytes", Math.min(bytes, 67108864));
            parameters.put("maxPixels", Math.min(pixels, 40000000));
            return new FileParsePreprocessRecipe.Step(step.operation(), parameters);
        }).toList();
    }

    private FileParseArtifact pdfSource(FileParseUnitSnapshot root, FileParseArtifact original, List<FileParseArtifact> metadata,
            List<FileParsePreprocessUnit> prepared) {
        var cursor = original;
        var seen = new java.util.HashSet<Long>();
        while (!cursor.contentType().equals("application/pdf")) {
            if (!seen.add(cursor.artifactId()) || seen.size() > 8 || cursor.safeSummary().containsKey("geometry"))
                throw new IllegalArgumentException("unsupported PDF source ancestry");
            Long output = cursor.artifactId();
            var unit = prepared.stream().filter(u -> u.state() == FileParsePreprocessUnit.State.SUCCEEDED && u.result() != null
                    && u.result().artifact().artifactId().equals(output)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("PDF ancestor has no verified preprocessing lineage"));
            if (!root.scope().equals(unit.context().scope()) || !unit.plan().digest().equals(unit.result().planDigest())
                    || !unit.id().equals(unit.result().unitId()) || unit.result().attempt() != unit.attempt()
                    || unit.result().generation() != unit.context().generation() || !artifactDigest(cursor).equals(artifactDigest(unit.result().artifact()))
                    || !unit.plan().inputDigest().equals(artifact(root, metadata, unit.plan().sourceArtifactId()).checksumSha256()))
                throw new IllegalArgumentException("PDF ancestor preparation changed");
            if (!Objects.equals(unit.plan().pageIndex(), original.pageIndex())) throw new IllegalArgumentException("PDF source page changed");
            cursor = artifact(root, metadata, unit.plan().sourceArtifactId());
        }
        return cursor;
    }
    public List<FileParseArtifact> inputs(FileParseUnitPlan plan, FileParseProcessorContext context) {
        return read(() -> artifacts.get().findByRequestId(context.tenantId(), context.sourceAppId(), context.requestId())).stream()
                .filter(value -> plan.artifactIds().contains(value.artifactId())).toList();
    }
    private FileParseArtifact artifact(FileParseUnitSnapshot root, List<FileParseArtifact> values, Long id) {
        var value = values.stream().filter(a -> a.artifactId().equals(id)).findFirst().orElseThrow();
        if (!root.scope().tenantId().equals(value.tenantId()) || !root.scope().sourceAppId().equals(value.sourceAppId())
                || !root.scope().requestId().equals(value.requestId())) throw new IllegalArgumentException("foreign derived source");
        return value;
    }
    private String artifactDigest(FileParseArtifact artifact) {
        var identity = (tools.jackson.databind.node.ObjectNode) mapper.valueToTree(artifact);
        // PostgreSQL may round creation timestamps; provenance is the durable identity/content/geometry, not timestamp precision.
        identity.remove("createdAt");
        return CanonicalJson.sha256Hex(identity);
    }
    private <T> T read(Supplier<T> operation) { return transactions == null ? operation.get() : transactions.get().readSnapshot(operation); }
    private String digest(Object value) { return CanonicalJson.sha256Hex(mapper.valueToTree(value)); }
}
