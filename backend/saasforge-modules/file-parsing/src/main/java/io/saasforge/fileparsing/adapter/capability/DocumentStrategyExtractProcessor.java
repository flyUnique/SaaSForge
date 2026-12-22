package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService;
import io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.flow.FileParseUnitFailureException;
import io.saasforge.fileparsing.core.quality.ExtractionStrategyResults;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration;
import io.saasforge.fileparsing.core.quality.ExtractionUnitTrust;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class DocumentStrategyExtractProcessor implements FileParseStageProcessor {
    private final FileParseUnitExecutionService execution;
    private final FileParseExecutionUnitRepository units;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final FileParseStrategyProofVerifier proofs;

    public DocumentStrategyExtractProcessor(FileParseUnitExecutionService execution, FileParseExecutionUnitRepository units,
            ObjectMapper mapper, Clock clock, FileParseStrategyProofVerifier proofs) {
        this.execution = Objects.requireNonNull(execution);
        this.units = Objects.requireNonNull(units);
        this.mapper = Objects.requireNonNull(mapper);
        this.clock = Objects.requireNonNull(clock);
        this.proofs = Objects.requireNonNull(proofs);
    }

    @Override public FileParseProcessorDescriptor descriptor() {
        return FileParseProcessorDescriptor.builder(ExtractionStrategyConfiguration.STRATEGY_PROCESSOR, "1", FileParseStageCode.EXTRACT)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(FileParseArtifactRole.INPUT, FileParseArtifactRole.PREPROCESS_PAGE, FileParseArtifactRole.NATIVE_TEXT))
                .outputRoles(Set.of(FileParseArtifactRole.OCR_RAW, FileParseArtifactRole.AI_RAW, FileParseArtifactRole.EVIDENCE, FileParseArtifactRole.EXTRACTED_JSON))
                .safeParameters(ExtractionStrategyConfiguration.schema(mapper)).build();
    }
    @Override public long maximumInputBytes() { return 20L * 1024 * 1024; }
    @Override public long maximumOutputBytes() { return 20L * 1024 * 1024; }

    @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
        var root = ExtractionUnitTrust.root(context, units, ExtractionUnitTrust.currentCode(context), clock);
        ExtractionUnitTrust.contextMatches(context, root, mapper);
        var strategies = ExtractionStrategyConfiguration.parseFrozenRoot(root.plan(), mapper);
        List<Long> artifacts = new ArrayList<>();
        List<FileParseUnitSnapshot> prefix = new ArrayList<>();
        for (var strategy : strategies) {
            // Recheck the active parent before entering every durable child. Remote I/O is outside repository transactions.
            var currentRoot = ExtractionUnitTrust.root(context, units, root.plan().unitCode(), clock);
            if (currentRoot.attempt() != root.attempt() || !currentRoot.plan().equals(root.plan())) {
                throw new IllegalArgumentException("strategy root lease changed during extraction");
            }
            var plan = proofs.expectedStrategy(root, strategy, context);
            var persisted = strategy.onContentFailure().isEmpty() ? java.util.Optional.<FileParseUnitSnapshot>empty()
                    : units.findAttempts(root.scope(), root.plan().unitCode()).stream()
                            .filter(unit -> plan.unitCode().equals(unit.plan().unitCode())).findFirst();
            FileParseUnitSnapshot child;
            if (persisted.isPresent() && persisted.get().contentFailure() != null) {
                child = persisted.get();
            } else {
                try {
                    child = io.saasforge.fileparsing.application.flow.FileParseUnitBatches.requireComplete(execution.execute(context, List.of(plan))).getFirst();
                } catch (FileParseUnitFailureException failure) {
                    // The executor emits this only after its failure write succeeds. Still reload the authoritative row.
                    child = units.findAttempts(root.scope(), root.plan().unitCode()).stream()
                            .filter(unit -> plan.unitCode().equals(unit.plan().unitCode())).findFirst()
                            .orElseThrow(() -> new IllegalArgumentException("content failure was not persisted"));
                }
            }
            prefix.add(child);
            if (child.contentFailure() != null) {
                proofs.verifyFailure(root, child, strategy);
                artifacts.addAll(child.contentFailure().evidence().evidence().stream().map(reference -> reference.artifactId()).toList());
                continue;
            }
            if (!child.scope().equals(root.scope()) || !CanonicalJson.sha256Hex(mapper.valueToTree(child.plan())).equals(CanonicalJson.sha256Hex(mapper.valueToTree(plan)))
                    || !CanonicalJson.sha256Hex(child.result()).equals(child.resultDigest())) {
                throw new IllegalArgumentException("strategy result does not match its frozen attempt identity");
            }
            JsonNode payload = child.result();
            var recomputed = ExtractionStrategyResults.decision(payload, root.plan().groupId(), strategy, mapper);
            artifacts.addAll(child.createdArtifactIds());
            List<FileParseIssue> issues = payload.has("_fileParseUnitIssues")
                    ? mapper.convertValue(payload.get("_fileParseUnitIssues"), new TypeReference<List<FileParseIssue>>() { }) : List.of();
            DocumentExtractionAttemptProcessor.requireIssues(context, root.plan().groupId(), issues);
            if (issues.stream().anyMatch(FileParseIssue::blocking)) {
                throw new FileParseStageExecutionException("FILE_PARSE_EXTRACTION_BLOCKING_ISSUE", false);
            }
            if (!recomputed.accepted()) continue;
            Map<String, Object> output = mapper.convertValue(payload, new TypeReference<Map<String, Object>>() { });
            output = new LinkedHashMap<>(output);
            output.remove(ExtractionStrategyConfiguration.DECISION_KEY);
            output.remove("_fileParseUnitIssues");
            output.remove(FileParseStrategyProofVerifier.PROOF_KEY);
            if (strategies.stream().anyMatch(value -> !value.onContentFailure().isEmpty() || value.inputRecipe() != null))
                output.put(FileParseStrategyProofVerifier.PROOF_KEY, proofs.proof(root, prefix));
            return new FileParseProcessorResult(FileParseStageOutcome.SUCCEEDED, output, issues)
                    .withCreatedArtifactIds(artifacts.stream().distinct().toList());
        }
        throw new FileParseStageExecutionException("FILE_PARSE_EXTRACTION_QUALITY_REJECTED", false);
    }
}
