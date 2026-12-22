package io.saasforge.fileparsing.application.preprocess;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessContext;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessResult;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParsePreprocessStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import io.saasforge.common.crypto.Sha256Digests;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.Objects;
import tools.jackson.databind.json.JsonMapper;

/** Rendering and object I/O are outside locks; only complete's publication callback touches the workspace. */
public class FileParsePreprocessService {
    private final FileParsePreprocessUnitRepository units;
    private final FileParsePreprocessRegistry operations;
    private final FileParseArtifactPort files;
    private final FileParseArtifactRepository artifacts;
    private final FileParseStageReceiptRepository receipts;
    private final FileParseWorkspaceWriter publisher;
    private final Clock clock;
    private final io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions transactions;
    public FileParsePreprocessService(FileParsePreprocessUnitRepository units, FileParsePreprocessRegistry operations,
            FileParseArtifactPort files, FileParseArtifactRepository artifacts, FileParseStageReceiptRepository receipts,
            FileParseWorkspaceWriter publisher, Clock clock,
            io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions transactions) {
        this.units = Objects.requireNonNull(units); this.operations = Objects.requireNonNull(operations); this.files = Objects.requireNonNull(files);
        this.artifacts = Objects.requireNonNull(artifacts); this.receipts = Objects.requireNonNull(receipts);
        this.publisher = Objects.requireNonNull(publisher); this.clock = Objects.requireNonNull(clock);
        this.transactions = Objects.requireNonNull(transactions);
    }
    public List<FileParsePreprocessResult> prepare(FileParseProcessorContext context, List<FileParsePreprocessPlan> plans) {
        var fence = fence(context);
        validateDependencies(List.of(plans));
        var batch = freezePreparedBatch(context, fence, plans);
        List<FileParsePreprocessResult> results = new ArrayList<>();
        for (var unit : batch.frozen) results.add(prepareUnit(context, fence, batch, unit));
        return List.copyOf(results);
    }
    private FileParsePreprocessContext fence(FileParseProcessorContext context) {
        if (context.stageReceiptId() == null) throw new IllegalArgumentException("preprocessing requires actual stage receipt");
        var receipt = transactions.readSnapshot(() -> receipts.findById(context.tenantId(), context.sourceAppId(), context.stageReceiptId())).orElseThrow();
        if (!receipt.requestId().equals(context.requestId()) || receipt.stageCode() != context.stageCode()) throw sourceFailure();
        return new FileParsePreprocessContext(new FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId()),
                receipt.receiptId(), receipt.requestGeneration());
    }
    private void validateDependencies(List<List<FileParsePreprocessPlan>> attempts) {
        var checked = new java.util.HashSet<io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity>();
        for (var plans : attempts) for (var plan : plans) for (var step : plan.recipe().steps())
            if (checked.add(step.operation())) operations.require(step.operation());
    }
    /** Per-invocation state only: each frozen batch and successful object's bytes are checked once. */
    private PreparedBatch freezePreparedBatch(FileParseProcessorContext context, FileParsePreprocessContext fence, List<FileParsePreprocessPlan> plans) {
        if (plans.isEmpty()) throw new IllegalArgumentException("preprocessing batch must not be empty");
        Long frozenBudget = plans.getFirst().maximumBatchOutputBytes();
        if (plans.stream().anyMatch(plan -> !Objects.equals(plan.maximumBatchOutputBytes(), frozenBudget)))
            throw new IllegalArgumentException("one batch must have one output byte budget");
        var persisted = units.freezeBatch(fence, plans, clock.instant());
        if (persisted.size() != plans.size()) throw sourceFailure();
        Map<String, FileParsePreprocessUnit> byCode = new LinkedHashMap<>();
        for (var unit : persisted) if (byCode.putIfAbsent(unit.plan().unitCode(), unit) != null) throw sourceFailure();
        List<FileParsePreprocessUnit> ordered = new ArrayList<>();
        long maximumBytes = frozenBudget == null ? Long.MAX_VALUE : frozenBudget;
        long totalBytes = 0;
        for (var plan : plans) {
            var unit = byCode.get(plan.unitCode());
            // Includes the server-reconstructed recoveryAttempt; a stored relationship cannot authorize itself.
            if (unit == null || !fence.scope().equals(unit.context().scope()) || !plan.digest().equals(unit.plan().digest())) throw sourceFailure();
            ordered.add(unit);
            if (unit.state() == FileParsePreprocessUnit.State.SUCCEEDED) {
                checkedBytes(context, unit.result().artifact(), null);
                totalBytes = chargeBytes(totalBytes, unit.result().artifact().sizeBytes(), maximumBytes);
            }
        }
        return new PreparedBatch(List.copyOf(ordered), maximumBytes, totalBytes);
    }
    private static final class PreparedBatch {
        private final List<FileParsePreprocessUnit> frozen;
        private final long maximumBytes;
        private long totalBytes;
        private PreparedBatch(List<FileParsePreprocessUnit> frozen, long maximumBytes, long totalBytes) {
            this.frozen = frozen; this.maximumBytes = maximumBytes; this.totalBytes = totalBytes;
        }
    }
    private FileParsePreprocessResult prepareUnit(FileParseProcessorContext context, FileParsePreprocessContext fence,
            PreparedBatch batch, FileParsePreprocessUnit unit) {
        var source = findSource(context, unit.plan().sourceArtifactId());
        if (!source.checksumSha256().equals(unit.plan().inputDigest())) throw sourceFailure();
        var stageProof = formalStorage(context);
        if (unit.state() == FileParsePreprocessUnit.State.SUCCEEDED) {
            checkedBytes(context, source, null);
            return unit.result();
        }
        byte[] legacySource = stageProof == null ? checkedBytes(context, source, null) : null;
        var lease = units.claim(fence, unit.plan().unitCode(), clock.instant(), clock.instant().plusSeconds(1500))
                .orElseThrow(() -> new IllegalStateException("preprocessing unit is not claimable"));
        if (!unit.id().equals(lease.id()) || !unit.plan().digest().equals(lease.plan().digest())
                || !fence.equals(lease.context())) throw sourceFailure();
        try {
            var fileLease = stageProof == null ? null : FileParsePreprocessStorageProof.Lease.of(lease);
            byte[] sourceBytes = fileLease == null ? legacySource : checkedBytes(context, source, fileLease);
            if (batch.totalBytes == batch.maximumBytes) throw batchBudgetFailure();
            var output = execute(lease.plan(), sourceBytes, source.contentType());
            byte[] bytes = output.bytes();
            String checksum = Sha256Digests.bytes(bytes);
            batch.totalBytes = chargeBytes(batch.totalBytes, bytes.length, batch.maximumBytes);
            var fileOutput = fileLease == null ? null : new FileParsePreprocessStorageProof.Output(
                    stageProof, fileLease, lease.plan().outputRole(), output.contentType(), bytes.length, checksum);
            String key = FileParsePreprocessStorageProof.key(context.requestId(), lease.id(), lease.plan().digest());
            var stored = files.storeArtifact(new StoreFileParseArtifactCommand(context.tenantId(), context.sourceAppId(), context.requestId(),
                    lease.plan().outputRole(), output.contentType(), bytes, key, fileOutput));
            if (!checksum.equals(stored.checksumSha256()) || stored.sizeBytes() != bytes.length) throw sourceFailure();
            var readBack = fileOutput == null ? null : new FileParsePreprocessStorageProof.Stored(fileOutput, stored.fileCode());
            var check = files.readContent(ReadFileParseArtifactContentCommand.preprocess(context.tenantId(), context.sourceAppId(), context.requestId(),
                    stored.fileCode(), lease.plan().outputRole(), FileParsePreprocessStorageProof.VERIFY, Set.of(stored.contentType()), readBack));
            if (!stored.checksumSha256().equals(Sha256Digests.bytes(check.bytes()))) throw sourceFailure();
            return units.complete(lease, () -> publish(context, lease, source, stored, output), clock.instant());
        } catch (io.saasforge.fileparsing.application.scheduling.FileParseResourceWait wait) {
            if (!units.defer(lease, "FILE_PARSE_RESOURCE_WAIT", wait.nextRunAt(), clock.instant())) {
                throw new IllegalStateException("FILE_PARSE_RESOURCE_WAIT_NOT_RECORDED");
            }
            throw wait;
        } catch (RuntimeException error) {
            boolean retryable = error instanceof io.saasforge.fileparsing.core.stage.FileParseStageExecutionException failure && failure.retryable();
            String code = error instanceof FileParsePreprocessFailure failure ? failure.code() : "FILE_PARSE_PREPROCESS_FAILED";
            try { units.fail(lease, error instanceof FileParsePreprocessFailure typed ? typed : new FileParsePreprocessFailure(
                    retryable ? FileParsePreprocessFailure.Kind.TEMPORARY : FileParsePreprocessFailure.Kind.CONFIGURATION, code, error), clock.instant()); }
            catch (RuntimeException fenceError) { error.addSuppressed(fenceError); }
            throw error;
        }
    }
    /** Freeze the complete page/attempt superset before rendering; only a persisted permitted failure advances a page. */
    public List<FileParsePreprocessResult> preparePdf(FileParseProcessorContext context, List<FileParsePreprocessPlan> primary,
            io.saasforge.fileparsing.core.preprocess.FileParsePdfRecovery recovery) {
        if (recovery == null) return prepare(context, primary);
        if (primary.isEmpty() || primary.stream().anyMatch(p -> p.maximumBatchOutputBytes() != null || p.recoveryAttempt() != null))
            throw new IllegalArgumentException("PDF recovery requires an explicit ordinary page batch");
        var fence = fence(context);
        // A Set's iteration order is not stable between JVMs; recovery identity must survive restart.
        var policySnapshot = Map.of("onFailure", recovery.onFailure().stream().map(Enum::name).sorted().toList(), "recipes", recovery.recipes());
        String policyDigest = io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(new JsonMapper().valueToTree(policySnapshot));
        List<List<FileParsePreprocessPlan>> attempts = new ArrayList<>(); attempts.add(primary);
        for (var recipe : recovery.recipes()) {
            io.saasforge.fileparsing.core.preprocess.FileParseInputRecipe.validate(recipe, new JsonMapper());
            var effective = new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe(
                    "pdf-recovery-" + io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(new JsonMapper().valueToTree(
                    Map.of("primary", primary, "policy", policySnapshot, "recipe", recipe))), recipe.version(), recoverySteps(recipe, primary.getFirst()));
            int attemptIndex = attempts.size();
            attempts.add(primary.stream().map(p -> new FileParsePreprocessPlan("pdf-recovery-" +
                    io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(new JsonMapper().valueToTree(List.of(p.unitCode(), effective.digest()))),
                    p.sourceArtifactId(), p.inputDigest(), p.pageIndex(), p.order(), effective, p.outputRole(), p.relationType(), p.maximumBatchOutputBytes(),
                    new FileParsePreprocessPlan.PdfRecoveryAttempt(p.unitCode(), p.digest(), policyDigest, attemptIndex))).toList());
        }
        validateDependencies(attempts);
        List<PreparedBatch> batches = new ArrayList<>();
        for (var plans : attempts) batches.add(freezePreparedBatch(context, fence, plans));
        List<FileParsePreprocessResult> results = new ArrayList<>();
        for (int page = 0; page < primary.size(); page++) {
            FileParsePreprocessResult selected = null;
            for (int index = 0; index < attempts.size(); index++) {
                var plans = attempts.get(index); var plan = plans.get(page);
                var persisted = batches.get(index).frozen.get(page);
                if (!plan.digest().equals(persisted.plan().digest())) throw sourceFailure();
                if (persisted.state() == FileParsePreprocessUnit.State.FAILED && !persisted.retryable()) {
                    if (!recovery.permits(persisted.failureKind(), persisted.safeErrorCode()) || index + 1 == attempts.size())
                        throw new FileParsePreprocessFailure(persisted.failureKind() == null ? FileParsePreprocessFailure.Kind.CONFIGURATION : persisted.failureKind(), persisted.safeErrorCode(), null);
                    continue;
                }
                try {
                    selected = prepareUnit(context, fence, batches.get(index), persisted); break;
                } catch (FileParsePreprocessFailure failure) {
                    if (failure.retryable() || !recovery.onFailure().contains(failure.kind()) || !recovery.permits(failure.kind(), failure.code())
                            || index + 1 == attempts.size()) throw failure;
                    var recorded = units.findByUnitCode(fence.scope(), plan.unitCode()).orElseThrow();
                    if (recorded.state() != FileParsePreprocessUnit.State.FAILED || recorded.retryable()
                            || recorded.failureKind() != failure.kind() || !failure.code().equals(recorded.safeErrorCode()) || !plan.digest().equals(recorded.plan().digest())
                            || recorded.context().generation() != fence.generation() || !recorded.context().receiptId().equals(fence.receiptId()))
                        throw new IllegalStateException("PDF recovery failure was not durably recorded", failure);
                }
            }
            if (selected == null) throw new IllegalStateException("PDF recovery has no successful page");
            results.add(selected);
        }
        return List.copyOf(results);
    }

    private List<io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step> recoverySteps(
            io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe recipe, FileParsePreprocessPlan primary) {
        var renderLimits = primary.recipe().steps().getFirst().parameters();
        var image = primary.recipe().steps().getLast();
        List<io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step> steps = new ArrayList<>();
        for (var step : recipe.steps()) {
            Map<String, Object> parameters = new LinkedHashMap<>(step.parameters());
            var limits = step.operation().code().equals("local.image-normalize") ? image.parameters() : renderLimits;
            for (var limit : limits.entrySet()) {
                if (!Set.of("maxWidth", "maxHeight", "maxPixels", "maxSourcePixels", "maxOutputBytes", "maxPages", "timeoutSeconds").contains(limit.getKey())
                        || step.operation().code().equals("poppler.render") && limit.getKey().equals("maxPages")) continue;
                long maximum = ((Number) limit.getValue()).longValue();
                if (parameters.get(limit.getKey()) instanceof Number requested) maximum = Math.min(maximum, requested.longValue());
                parameters.put(limit.getKey(), maximum);
            }
            steps.add(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(step.operation(), parameters));
        }
        if (!steps.getLast().operation().code().equals("local.image-normalize")) steps.add(image);
        return List.copyOf(steps);
    }

    public List<FileParsePreprocessPlan> frozenPlans(FileParseProcessorContext context, Long sourceArtifactId, String recipeCode) {
        return units.findByRequest(new FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId())).stream()
                .map(FileParsePreprocessUnit::plan).filter(plan -> plan.sourceArtifactId().equals(sourceArtifactId)
                        && plan.recipe().code().equals(recipeCode)).sorted(java.util.Comparator.comparingInt(FileParsePreprocessPlan::order)).toList();
    }

    private FileParsePreprocessOperation.Output execute(FileParsePreprocessPlan plan, byte[] bytes, String contentType) {
        FileParseAffineGeometry geometry = null;
        Map<String, Object> metadata = new LinkedHashMap<>();
        FileParsePreprocessOperation.Output output = null;
        for (var step : plan.recipe().steps()) {
            if (step.operation().code().equals("local.image-crop")) {
                var geometryFact = io.saasforge.fileparsing.core.region.FileParseRegionGeometry.fromSummary((Map<?, ?>) step.parameters().get("geometry"));
                if (!geometryFact.sourceArtifactId().equals(plan.sourceArtifactId()) || !Integer.valueOf(geometryFact.pageIndex()).equals(plan.pageIndex())) throw sourceFailure();
            }
            if (Thread.currentThread().isInterrupted()) throw new FileParsePreprocessFailure(FileParsePreprocessFailure.Kind.TEMPORARY, "FILE_PARSE_PREPROCESS_INTERRUPTED", null);
            output = operations.require(step.operation()).execute(new FileParsePreprocessOperation.Input(bytes, contentType, plan.pageIndex()), step.parameters());
            if (output.bytes().length < 1 || output.bytes().length > 64 * 1024 * 1024) throw new FileParsePreprocessFailure(FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_PREPROCESS_BYTE_LIMIT", null);
            if (output.geometry() != null) geometry = geometry == null ? output.geometry() : geometry.compose(output.geometry());
            metadata.putAll(output.metadata()); bytes = output.bytes(); contentType = output.contentType();
        }
        return new FileParsePreprocessOperation.Output(bytes, contentType, geometry, metadata);
    }
    private FileParsePreprocessResult publish(FileParseProcessorContext context, FileParsePreprocessUnit lease, FileParseArtifact source,
            StoredFileParseArtifact stored, FileParsePreprocessOperation.Output output) {
        var authority = new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPublicationContext(
                new FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId()),
                context.stageReceiptId(), lease.context().generation(), lease.executionRef());
        return FileParsePreprocessPublication.publish(publisher, authority, lease, source, stored, output.geometry(), output.metadata());
    }
    private FileParseArtifact findSource(FileParseProcessorContext context, Long id) {
        var value = context.requireWorkspace().sourceEvidenceArtifacts().stream().filter(artifact -> artifact.artifactId().equals(id)).findFirst();
        return value.orElseGet(() -> transactions.readSnapshot(() -> artifacts.findByRequestId(context.tenantId(), context.sourceAppId(), context.requestId())).stream()
                .filter(artifact -> artifact.artifactId().equals(id)).findFirst().orElseThrow(FileParsePreprocessService::sourceFailure));
    }
    private static FileParseStorageProof formalStorage(FileParseProcessorContext context) {
        return context.stageCode() == FileParseStageCode.PREPROCESS ? context.storageProof() : null;
    }

    private byte[] checkedBytes(FileParseProcessorContext context, FileParseArtifact artifact, FileParsePreprocessStorageProof.Lease lease) {
        if (!artifact.tenantId().equals(context.tenantId()) || !artifact.sourceAppId().equals(context.sourceAppId()) || !artifact.requestId().equals(context.requestId())) throw sourceFailure();
        var execution = formalStorage(context);
        var proof = execution == null ? null : new FileParsePreprocessStorageProof.Source(execution, artifact.artifactId(), lease);
        var content = files.readContent(ReadFileParseArtifactContentCommand.preprocess(context.tenantId(), context.sourceAppId(),
                context.requestId(), artifact.fileCode(), artifact.artifactRole(), FileParsePreprocessStorageProof.VERIFY,
                Set.of(artifact.contentType()), proof));
        if (content == null || !artifact.checksumSha256().equals(Sha256Digests.bytes(content.bytes())) || artifact.sizeBytes() != content.bytes().length) throw sourceFailure();
        return content.bytes();
    }
    private static long chargeBytes(long used, long additional, long maximum) {
        if (additional > maximum - used) throw batchBudgetFailure();
        return used + additional;
    }
    private static FileParsePreprocessFailure batchBudgetFailure() {
        return new FileParsePreprocessFailure(FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_PREPROCESS_BATCH_BYTE_LIMIT", null);
    }
    private static FileParsePreprocessFailure sourceFailure() {
        return new FileParsePreprocessFailure(FileParsePreprocessFailure.Kind.SOURCE, "FILE_PARSE_PREPROCESS_SOURCE_MISMATCH", null);
    }
}
