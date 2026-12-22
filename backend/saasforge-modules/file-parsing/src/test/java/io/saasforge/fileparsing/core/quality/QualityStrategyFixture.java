package io.saasforge.fileparsing.core.quality;

import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace;
import io.saasforge.fileparsing.adapter.capability.DocumentExtractionAttemptProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentStrategyExtractProcessor;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

public final class QualityStrategyFixture {
    public static final Instant NOW = Instant.parse("2026-10-26T00:00:00Z");
    public final JsonMapper mapper = new JsonMapper();
    public final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    public final MemoryUnits units = new MemoryUnits();
    public final List<String> calls = new ArrayList<>();
    public final List<FileParseStageProcessor> delegates = new ArrayList<>();
    public final List<FileParseArtifact> artifacts = new ArrayList<>();
    public final FileParseStrategyProofVerifier proofs;
    public final DocumentStrategyExtractProcessor strategy;
    public final DocumentExtractionAttemptProcessor attempt;
    public FileParseProcessorRegistry registry;
    public io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter workspaceWriter;

    public final io.saasforge.fileparsing.support.PreprocessTestSupport.MemoryUnits preprocessUnits = new io.saasforge.fileparsing.support.PreprocessTestSupport.MemoryUnits();
    public final Map<String, byte[]> fileBytes = new LinkedHashMap<>();
    public final java.util.concurrent.atomic.AtomicInteger imageCalls = new java.util.concurrent.atomic.AtomicInteger();
    public final boolean derivedEnabled;
    public io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner;
    public io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService preprocessing;
    public QualityStrategyFixture() { this(false); }
    public QualityStrategyFixture(boolean derivedEnabled) {
        this.derivedEnabled = derivedEnabled;
        var artifactRepository = mock(FileParseArtifactRepository.class);
        when(artifactRepository.findByRequestId(any(), any(), any())).thenAnswer(call -> artifacts.stream()
                .filter(a -> a.tenantId().equals(call.getArgument(0)) && a.sourceAppId().equals(call.getArgument(1))
                        && a.requestId().equals(call.getArgument(2))).toList());
        if (derivedEnabled) {
            byte[] source;
            try {
                var buffer = new java.io.ByteArrayOutputStream();
                javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(20, 20, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", buffer);
                source = buffer.toByteArray();
            } catch (java.io.IOException e) { throw new IllegalStateException(e); }
            fileBytes.put("page", source);
            var files = mock(io.saasforge.fileparsing.port.FileParseArtifactPort.class);
            when(files.readContent(any())).thenAnswer(call -> {
                var command = (io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand) call.getArgument(0);
                var bytes = fileBytes.get(command.fileCode());
                return new io.saasforge.fileparsing.port.FileParseArtifactContent(command.fileCode(), "image.png", "image/png", bytes.length,
                        io.saasforge.common.crypto.Sha256Digests.bytes(bytes), bytes);
            });
            when(files.storeArtifact(any())).thenAnswer(call -> {
                var command = (io.saasforge.fileparsing.port.StoreFileParseArtifactCommand) call.getArgument(0);
                String code = "derived-" + fileBytes.size();
                fileBytes.put(code, command.bytes());
                return new io.saasforge.fileparsing.port.StoredFileParseArtifact(code, "image.png", command.contentType(), command.bytes().length,
                        io.saasforge.common.crypto.Sha256Digests.bytes(command.bytes()));
            });
            var writer = mock(io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter.class);
            when(writer.addArtifact(any())).thenAnswer(call -> {
                var command = (io.saasforge.fileparsing.core.stage.FileParseArtifactWrite) call.getArgument(0);
                var node = (tools.jackson.databind.node.ObjectNode) mapper.valueToTree(command);
                node.put("artifactId", 1000 + artifacts.size()); node.put("createdAt", NOW.toString());
                var artifact = mapper.treeToValue(node, FileParseArtifact.class);
                artifacts.add(artifact); return artifact;
            });
            var image = new io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation(new io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer());
            io.saasforge.fileparsing.port.FileParsePreprocessOperation counting = new io.saasforge.fileparsing.port.FileParsePreprocessOperation() {
                public io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity identity() { return image.identity(); }
                public Output execute(Input input, Map<String, Object> parameters) { imageCalls.incrementAndGet(); return image.execute(input, parameters); }
            };
            var operations = List.of(counting, new io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation(false, io.saasforge.fileparsing.port.FileParseWorkloadGuard.unlimited()));
            var service = io.saasforge.fileparsing.support.PreprocessTestSupport.create(files, writer, preprocessUnits, operations); preprocessing = service;
            planner = new io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner(() -> service, () -> preprocessUnits,
                    () -> artifactRepository, () -> new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry(operations), mapper);
            units.planner = planner;
        }
        proofs = new FileParseStrategyProofVerifier(() -> units, () -> artifactRepository, mapper, planner);
        var service = new FileParseUnitExecutionService(units, (plan, context) -> {
            Map<String, Object> inputs = new LinkedHashMap<>(context.safeInputs());
            inputs.put("executionUnitCode", plan.unitCode());
            var workspace = context.workspace();
            if (plan.derivedInputBinding() != null) {
                var mapping = plan.derivedInputBinding().sources().stream().collect(java.util.stream.Collectors.toMap(
                        io.saasforge.fileparsing.core.flow.FileParseDerivedInputBinding.Source::originalArtifactId,
                        io.saasforge.fileparsing.core.flow.FileParseDerivedInputBinding.Source::artifactId));
                workspace = new FileParseStageWorkspace(workspace.request(), workspace.inputItems(), planner.inputs(plan, context), workspace.groups(),
                        workspace.groupItems(), List.of(), List.of(), Optional.empty(), workspace.sourceEvidenceArtifacts(), mapping);
            }
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(registry.require(plan.processorCode(), plan.processorVersion(), FileParseExecutionTarget.IN_PROCESS)
                    .execute(new FileParseProcessorContext(context.tenantId(), context.sourceAppId(), context.requestId(),
                            FileParseStageCode.EXTRACT, inputs, plan.parameters(), workspace, workspaceWriter, context.stageReceiptId())));
        }, mapper, clock);
        strategy = new DocumentStrategyExtractProcessor(service, units, mapper, clock, proofs);
        attempt = new DocumentExtractionAttemptProcessor(() -> registry, units, mapper, clock, proofs);
    }

    public void delegate(String code, Function<FileParseProcessorContext, FileParseProcessorResult> body) {
        delegate(code, Set.of(), body);
    }
    public void delegate(String code, Set<FileParseContentFailureReason> reasons,
            Function<FileParseProcessorContext, FileParseProcessorResult> body) {
        delegates.add(new FileParseStageProcessor() {
            @Override public FileParseProcessorDescriptor descriptor() {
                return FileParseProcessorDescriptor.builder(code, "1", FileParseStageCode.EXTRACT)
                        .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                        .inputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE))
                        .outputRoles(reasons.isEmpty() ? Set.of(FileParseArtifactRole.EXTRACTED_JSON)
                                : Set.of(FileParseArtifactRole.OCR_RAW, FileParseArtifactRole.EXTRACTED_JSON))
                        .contentFailures(reasons).build();
            }
            @Override public long maximumInputBytes() { return 1_000_000; }
            @Override public long maximumOutputBytes() { return 1_000_000; }
            @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
                calls.add(code);
                return body.apply(context);
            }
        });
    }

    public FileParseProcessorContext context(Long app, List<Map<String, Object>> strategies) {
        return context(app, strategies, Map.of());
    }

    public FileParseProcessorContext context(Long app, List<Map<String, Object>> strategies, Map<String, Object> serverParameters) {
        var scope = new FileParseExecutionScope(7L, app, 9L);
        Map<String, Object> parameters = new LinkedHashMap<>(serverParameters);
        parameters.put("strategies", strategies);
        String digest = io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest.compute(31L, "a".repeat(64),
                "document.strategy-extract", "1", parameters, List.of(new io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest.Source(101L, sourceDigest())), mapper);
        var rootPlan = new FileParseUnitPlan("root-1", 21L, List.of(101L), 31L, "handler", "document.strategy-extract", "1", parameters, digest, null, FileParseUnitKind.ROOT, null);
        units.values.put(scope + ":root-1", new FileParseUnitSnapshot(1L, scope, rootPlan, FileParseUnitSnapshot.State.RUNNING,
                2L, 1, NOW.plusSeconds(600), null, null, List.of(), null, false));
        var request = mock(FileParseRequestSnapshot.class);
        when(request.tenantId()).thenReturn(7L); when(request.sourceAppId()).thenReturn(app); when(request.requestId()).thenReturn(9L);
        when(request.versionNo()).thenReturn(2L); when(request.status()).thenReturn(FileParseRequestStatus.PROCESSING);
        var page = new FileParseArtifact(101L, 7L, app, 9L, 11L, 41L, FileParseArtifactRole.PREPROCESS_PAGE, "page", "image/png", derivedEnabled ? fileBytes.get("page").length : 100,
                sourceDigest(), 0, "page-1", 20, 20, true, true, Map.of(), "SYSTEM", null, "test:41", NOW);
        artifacts.removeIf(a -> a.artifactId().equals(101L) && a.sourceAppId().equals(app));
        artifacts.add(page);
        var group = new FileParseGroup(21L, 7L, app, 9L, "one", "document", 0, FileParseGroupState.CONFIRMED, BigDecimal.ONE,
                Map.of(), 0, "SYSTEM", null, "test:41", NOW, "SYSTEM", null, "test:41", NOW);
        var groupItem = new FileParseGroupItem(22L, 7L, app, 9L, 21L, 101L, 0, FileParseGroupItemRole.PAGE, "SYSTEM", null, "test:41", NOW);
        var workspace = new FileParseStageWorkspace(request, List.of(), List.of(page), List.of(group), List.of(groupItem), List.of(), List.of(), Optional.empty());
        var all = new ArrayList<FileParseStageProcessor>(delegates); all.add(strategy); all.add(attempt);
        registry = new FileParseProcessorRegistry(all, Optional.empty());
        return new FileParseProcessorContext(7L, app, 9L, FileParseStageCode.EXTRACT,
                Map.of("executionUnitCode", "root-1", "businessHandlerCode", "handler", "profileVersionId", "31"),
                parameters, workspace, null, 41L);
    }

    private String sourceDigest() { return derivedEnabled ? io.saasforge.common.crypto.Sha256Digests.bytes(fileBytes.get("page")) : "a".repeat(64); }

    public static Map<String, Object> strategy(String code, String delegate, Map<String, Object> quality) {
        return Map.of("code", code, "processorCode", delegate, "processorVersion", "1", "parameters", Map.of(), "quality", quality);
    }

    public static FileParseProcessorResult result(String value, Long artifact) {
        return FileParseProcessorResult.success(Map.of("extractedCandidate", Map.of("fields", Map.of("value", value))))
                .withCreatedArtifactIds(List.of(artifact));
    }

    public void artifact(Long id, Long app, FileParseArtifactRole role) {
        artifacts.removeIf(a -> a.artifactId().equals(id) && a.sourceAppId().equals(app));
        artifacts.add(new FileParseArtifact(id, 7L, app, 9L, 11L, 41L, role, "artifact-" + id, "application/json", 1,
                "b".repeat(64), null, null, null, null, false, true, Map.of("sourceArtifactId", "101"), "SYSTEM", null, "test:41", NOW));
    }

    public FileParseUnitSnapshot finish(FileParseProcessorResult result) {
        return finish(11L, result);
    }
    public FileParseUnitSnapshot finish(Long app, FileParseProcessorResult result) {
        var root = units.findByRequest(new FileParseExecutionScope(7L, app, 9L)).getFirst();
        var payload = new LinkedHashMap<>(result.safePayload());
        payload.put("_fileParseUnitIssues", result.issues());
        JsonNode json = mapper.valueToTree(payload);
        units.complete(root, json, CanonicalJson.sha256Hex(json), result.createdArtifactIds(), NOW);
        return units.findByRequest(root.scope()).getFirst();
    }

    public static final class MemoryUnits implements FileParseExecutionUnitRepository {
        public final Map<String, FileParseUnitSnapshot> values = new LinkedHashMap<>();
        public boolean recordFailures = true;
        private long sequence = 10;
        public io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner;
    public io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService preprocessing;
        @Override public synchronized List<FileParseUnitSnapshot> freezeBatch(FileParseExecutionScope scope,
                List<FileParseUnitPlan> plans, long generation, Instant now) {
            if (plans == null || plans.isEmpty() || plans.size() > MAXIMUM_FREEZE_BATCH_SIZE
                    || plans.stream().anyMatch(java.util.Objects::isNull)
                    || plans.stream().map(FileParseUnitPlan::unitCode).distinct().count() != plans.size()) {
                throw new IllegalArgumentException("invalid unit batch");
            }
            var before = new LinkedHashMap<>(values);
            try {
                return List.copyOf(plans).stream().map(plan -> freeze(scope, plan, generation, now)).toList();
            } catch (RuntimeException failure) {
                values.clear();
                values.putAll(before);
                throw failure;
            }
        }
        @Override public FileParseUnitSnapshot freeze(FileParseExecutionScope scope, FileParseUnitPlan plan, long generation, Instant now) {
            String key = scope + ":" + plan.unitCode();
            var existing = values.get(key);
            if (existing != null) {
                if (!existing.plan().equals(plan)) throw new IllegalStateException("plan changed");
                return existing;
            }
            var parent = values.get(scope + ":" + plan.parentUnitCode());
            if (parent == null || parent.state() != FileParseUnitSnapshot.State.RUNNING || parent.generation() != generation
                    || plan.derivedInputBinding() == null && !parent.plan().artifactIds().containsAll(plan.artifactIds())) throw new IllegalStateException("untrusted parent");
            if (plan.derivedInputBinding() != null) planner.verify(parent, plan);
            var created = new FileParseUnitSnapshot(++sequence, scope, plan, FileParseUnitSnapshot.State.PENDING, generation, 0,
                    null, null, null, List.of(), null, false);
            values.put(key, created); return created;
        }
        @Override public java.util.Optional<FileParseUnitSnapshot> findById(FileParseExecutionScope scope,Long unitId) {
            return values.values().stream().filter(unit->unit.scope().equals(scope) && unit.unitId().equals(unitId)).findFirst();
        }
        @Override public List<FileParseUnitSnapshot> findByRequest(FileParseExecutionScope scope) {
            return values.values().stream().filter(unit -> unit.scope().equals(scope) && unit.plan().parentUnitCode() == null).toList();
        }
        @Override public List<FileParseUnitSnapshot> findAttempts(FileParseExecutionScope scope, String parentCode) {
            return values.values().stream().filter(unit -> unit.scope().equals(scope) && parentCode.equals(unit.plan().parentUnitCode())).toList();
        }
        @Override public Optional<FileParseUnitSnapshot> claim(FileParseExecutionScope scope, String code, long generation, Instant now, Instant until) {
            String key = scope + ":" + code; var before = values.get(key);
            var parent = values.get(scope + ":" + before.plan().parentUnitCode());
            if (before.state() == FileParseUnitSnapshot.State.SUCCEEDED) return Optional.empty();
            var running = new FileParseUnitSnapshot(before.unitId(), scope, before.plan(), FileParseUnitSnapshot.State.RUNNING,
                    generation, before.attempt() + 1, until, null, null, List.of(), null, false, parent.attempt(), null);
            values.put(key, running); return Optional.of(running);
        }
        @Override public boolean complete(FileParseUnitSnapshot lease, JsonNode result, String digest, List<Long> artifacts, Instant now) {
            if (!CanonicalJson.sha256Hex(result).equals(digest)) throw new IllegalArgumentException("result digest");
            values.put(lease.scope() + ":" + lease.plan().unitCode(), new FileParseUnitSnapshot(lease.unitId(), lease.scope(), lease.plan(),
                    FileParseUnitSnapshot.State.SUCCEEDED, lease.generation(), lease.attempt(), null, result, digest, artifacts, null, false, lease.parentAttempt(), null));
            return true;
        }
        @Override public boolean fail(FileParseUnitSnapshot lease, io.saasforge.fileparsing.core.flow.FileParseUnitFailure failure, Instant now) {
            if (!recordFailures) return false;
            String code = failure.errorCode();
            boolean retryable = failure.retryable();
            values.put(lease.scope() + ":" + lease.plan().unitCode(), new FileParseUnitSnapshot(lease.unitId(), lease.scope(), lease.plan(),
                    FileParseUnitSnapshot.State.FAILED, lease.generation(), lease.attempt(), null, null, null, List.of(), code, retryable, lease.parentAttempt(), failure.evidence() == null ? null : failure));
            return true;
        }
    }
}
