package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier;
import io.saasforge.fileparsing.core.flow.FileParseUnitFailureException;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureException;
import io.saasforge.fileparsing.core.quality.ExtractionStrategyResults;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Draft202012;
import io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration;
import io.saasforge.fileparsing.core.quality.ExtractionUnitTrust;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** The durable unit executor owns lifecycle and retries; this wrapper owns only delegation and quality evidence. */
public final class DocumentExtractionAttemptProcessor implements FileParseStageProcessor {
    private final Supplier<FileParseProcessorRegistry> processors;
    private final FileParseExecutionUnitRepository units;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final FileParseStrategyProofVerifier proofs;
    private final SchemaRegistry schemas = SchemaRegistry.withDialect(Draft202012.getInstance());

    public DocumentExtractionAttemptProcessor(Supplier<FileParseProcessorRegistry> processors,
            FileParseExecutionUnitRepository units, ObjectMapper mapper, Clock clock, FileParseStrategyProofVerifier proofs) {
        this.processors = Objects.requireNonNull(processors);
        this.units = Objects.requireNonNull(units);
        this.mapper = Objects.requireNonNull(mapper);
        this.clock = Objects.requireNonNull(clock);
        this.proofs = Objects.requireNonNull(proofs);
    }

    @Override public FileParseProcessorDescriptor descriptor() {
        var schema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        schema.putArray("required").add("parentUnitCode").add("strategyCode").add("delegate").add("quality");
        var fields = schema.putObject("properties");
        fields.putObject("parentUnitCode").put("type", "string").put("maxLength", 160);
        fields.putObject("strategyCode").put("type", "string").put("maxLength", 64);
        fields.putObject("delegate").put("type", "object");
        fields.putObject("quality").put("type", "object");
        fields.set("onContentFailure", ExtractionStrategyConfiguration.contentPolicySchema(mapper));
        return FileParseProcessorDescriptor.builder(ExtractionStrategyConfiguration.ATTEMPT_PROCESSOR, "1", FileParseStageCode.EXTRACT)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(FileParseArtifactRole.INPUT, FileParseArtifactRole.PREPROCESS_PAGE, FileParseArtifactRole.NATIVE_TEXT))
                .outputRoles(Set.of(FileParseArtifactRole.OCR_RAW, FileParseArtifactRole.AI_RAW, FileParseArtifactRole.EVIDENCE,
                        FileParseArtifactRole.EXTRACTED_JSON)).safeParameters(schema).build();
    }
    @Override public long maximumInputBytes() { return 20L * 1024 * 1024; }
    @Override public long maximumOutputBytes() { return 20L * 1024 * 1024; }

    @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
        Object parentValue = context.safeParameters().get("parentUnitCode");
        if (!(parentValue instanceof String parentCode)) throw new IllegalArgumentException("extraction attempt requires its persisted parent");
        var root = ExtractionUnitTrust.root(context, units, parentCode, clock);
        String childCode = ExtractionUnitTrust.currentCode(context);
        var matches = units.findAttempts(ExtractionUnitTrust.scope(context), parentCode).stream()
                .filter(unit -> childCode.equals(unit.plan().unitCode())).toList();
        if (matches.size() != 1) throw new IllegalArgumentException("extraction attempt is not persisted under its root");
        var child = matches.getFirst();
        ExtractionUnitTrust.active(context, child, clock);
        ExtractionUnitTrust.contextMatches(context, child, mapper);
        if (!Objects.equals(child.parentAttempt(), root.attempt())) throw new IllegalArgumentException("extraction attempt parent lease fence mismatch");
        var strategies = ExtractionStrategyConfiguration.parseFrozenRoot(root.plan(), mapper);
        var strategy = strategies.stream().filter(value -> value.code().equals(context.safeParameters().get("strategyCode")))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("attempt strategy differs from frozen root"));
        var expected = proofs.expectedStrategy(root, strategy, null);
        if (!io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(mapper.valueToTree(expected)).equals(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(mapper.valueToTree(child.plan())))) throw new IllegalArgumentException("attempt plan differs from frozen root strategy");
        var delegate = processors.get().require(strategy.processorCode(), strategy.processorVersion(), FileParseExecutionTarget.IN_PROCESS);
        if (delegate.stageCode() != FileParseStageCode.EXTRACT || ExtractionStrategyConfiguration.recursive(delegate.processorCode())
                || !delegate.processorCode().equals(strategy.processorCode()) || !delegate.processorVersion().equals(strategy.processorVersion())) {
            throw new IllegalArgumentException("strategy delegate must be a registered concrete extraction processor with exact version");
        }
        if (!schemas.getSchema(delegate.descriptor().safeParameterSchema()).validate(mapper.valueToTree(strategy.parameters())).isEmpty()) {
            throw new IllegalArgumentException("strategy delegate parameters violate its registered schema");
        }
        if (!delegate.descriptor().contentFailureReasons().containsAll(strategy.onContentFailure()))
            throw new IllegalArgumentException("strategy content policy exceeds the registered delegate capability");
        Map<String, Object> inputs = new LinkedHashMap<>(context.safeInputs());
        inputs.remove(ExtractionStrategyConfiguration.DECISION_KEY);
        inputs.remove("_fileParseUnitIssues");
        FileParseProcessorResult result;
        try {
            result = delegate.execute(new FileParseProcessorContext(context.tenantId(), context.sourceAppId(), context.requestId(),
                    FileParseStageCode.EXTRACT, inputs, strategy.parameters(), context.workspace(), context.workspaceWriter(), context.stageReceiptId(),
                        context.storageProof() != null && context.storageProof().unit() != null ? context.storageProof() : null));
        } catch (FileParseContentFailureException failure) {
            boolean contentPolicy = !strategy.onContentFailure().isEmpty() && strategy.onContentFailure().containsAll(failure.reasons())
                    && delegate.descriptor().contentFailureReasons().containsAll(failure.reasons());
            var currentRoot = ExtractionUnitTrust.root(context, units, parentCode, clock);
            if (currentRoot.attempt() != root.attempt() || currentRoot.generation() != root.generation())
                throw new IllegalArgumentException("content failure root lease changed");
            requireDiagnosticChild(context,child);
            List<Long> diagnosticIds = List.of();
            if (!failure.diagnostics().isEmpty()) {
                if (!(delegate instanceof io.saasforge.fileparsing.port.FileParseDiagnosticPublisher publisher))
                    throw new IllegalArgumentException("diagnostic publication capability missing");
                diagnosticIds = publisher.publishDiagnostics(context, failure.diagnostics());
                failure = failure.withPublishedDiagnostics(diagnosticIds);
            }
            if (!contentPolicy) {
                if (diagnosticIds.isEmpty()) throw failure;
                throw new io.saasforge.fileparsing.core.flow.FileParseDiagnosticFailureException(failure,diagnosticIds,child.unitId());
            }
            var bound = proofs.captureFailure(currentRoot, child, failure);
            if (!delegate.descriptor().outputArtifactRoles().containsAll(bound.evidence().evidence().stream().map(reference -> reference.role()).toList()))
                throw new IllegalArgumentException("content failure evidence role exceeds the registered delegate contract");
            throw new FileParseUnitFailureException(bound, diagnosticIds);
        } catch (io.saasforge.fileparsing.core.layout.FileParseLayoutDiagnosticException hard) {
            var currentRoot=ExtractionUnitTrust.root(context,units,parentCode,clock);
            if(currentRoot.attempt()!=root.attempt() || currentRoot.generation()!=root.generation()) throw new IllegalArgumentException("diagnostic root lease changed");
            requireDiagnosticChild(context,child);
            if(!(delegate instanceof io.saasforge.fileparsing.port.FileParseDiagnosticPublisher publisher)) throw hard;
            throw new io.saasforge.fileparsing.core.flow.FileParseDiagnosticFailureException(hard,publisher.publishDiagnostics(context,hard.diagnostics()),child.unitId());
        }
        if (result == null || result.outcome() != FileParseStageOutcome.SUCCEEDED || !result.createdGroupIds().isEmpty()
                || !result.createdCandidateItemIds().isEmpty() || result.checkpointId().isPresent()) {
            throw new FileParseStageExecutionException("FILE_PARSE_EXTRACTION_DELEGATE_INCOMPLETE", false);
        }
        requireIssues(context, root.plan().groupId(), result.issues());
        JsonNode payload = mapper.valueToTree(result.safePayload());
        QualityJsonBounds.requireBounded(payload, 32, 60_000, 2_000_000);
        JsonNode candidate = candidate(payload, root.plan().groupId());
        var decision = strategy.quality().evaluate(candidate);
        Map<String, Object> output = new LinkedHashMap<>(result.safePayload());
        output.remove("_fileParseUnitIssues");
        output.remove(FileParseStrategyProofVerifier.PROOF_KEY);
        output.put(ExtractionStrategyConfiguration.DECISION_KEY, Map.of("accepted", decision.accepted(),
                "reasons", decision.reasons(), "strategyCode", strategy.code()));
        return new FileParseProcessorResult(FileParseStageOutcome.SUCCEEDED, output, result.issues()).withCreatedArtifactIds(result.createdArtifactIds());
    }

    private void requireDiagnosticChild(FileParseProcessorContext context,io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot original) {
        var fresh=units.findAttempts(original.scope(),original.plan().parentUnitCode()).stream().filter(value -> value.unitId().equals(original.unitId())).findFirst().orElseThrow();
        ExtractionUnitTrust.active(context,fresh,clock);
        if(fresh.attempt()!=original.attempt() || fresh.generation()!=original.generation() || !Objects.equals(fresh.parentAttempt(),original.parentAttempt()))
            throw new IllegalArgumentException("diagnostic child lease changed");
    }

    static JsonNode candidate(JsonNode payload, Long groupId) {
        return ExtractionStrategyResults.candidate(payload, groupId);
    }

    static void requireIssues(FileParseProcessorContext context, Long groupId,
            List<io.saasforge.fileparsing.core.workspace.FileParseIssue> issues) {
        for (var issue : issues) if (!context.tenantId().equals(issue.tenantId()) || !context.sourceAppId().equals(issue.sourceAppId())
                || !context.requestId().equals(issue.requestId()) || issue.groupId() != null && !groupId.equals(issue.groupId())) {
            throw new IllegalArgumentException("strategy delegate issue scope mismatch");
        }
    }
}
