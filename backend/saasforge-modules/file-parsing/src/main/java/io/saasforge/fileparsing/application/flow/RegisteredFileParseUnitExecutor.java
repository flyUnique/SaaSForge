package io.saasforge.fileparsing.application.flow;

import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.port.FileParseUnitExecutor;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Objects;
import java.util.function.Supplier;

public final class RegisteredFileParseUnitExecutor implements FileParseUnitExecutor {
    private final Supplier<FileParseProcessorRegistry> processors;
    private final FileParseDocumentProfilePort profiles;
    private final FileParseBusinessHandlerRegistry handlers;
    private final FileParseAiExecutionContextResolver contexts;
    private final io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner;
    public RegisteredFileParseUnitExecutor(Supplier<FileParseProcessorRegistry> processors, FileParseDocumentProfilePort profiles,
            FileParseBusinessHandlerRegistry handlers, FileParseAiExecutionContextResolver contexts) {
        this(processors, profiles, handlers, contexts, null);
    }
    public RegisteredFileParseUnitExecutor(Supplier<FileParseProcessorRegistry> processors, FileParseDocumentProfilePort profiles,
            FileParseBusinessHandlerRegistry handlers, FileParseAiExecutionContextResolver contexts, io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner) {
        this.planner = planner;
        this.processors = Objects.requireNonNull(processors); this.profiles = Objects.requireNonNull(profiles);
        this.handlers = Objects.requireNonNull(handlers); this.contexts = Objects.requireNonNull(contexts);
    }
    @Override public io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult execute(FileParseUnitPlan plan, FileParseProcessorContext context) {
        var workspace = context.requireWorkspace();
        var profile = profiles.resolve(new FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId()),
                plan.groupId(), workspace.request().profileVersionId());
        if (!plan.profileVersionId().equals(profile.profileVersionId()) || !context.sourceAppId().equals(profile.appId())
                || !plan.businessHandlerCode().equals(profile.businessHandlerCode())) {
            throw new IllegalArgumentException("unit target Profile binding mismatch");
        }
        handlers.require(plan.businessHandlerCode()).requireAccess(FileParseExecutionBusinessContexts.resolve(context, contexts),
                new FileParseBusinessReference(workspace.request().bizType(), workspace.request().bizId()), FileParseBusinessAction.OPERATE);
        var processor = processors.get().require(plan.processorCode(), plan.processorVersion(), FileParseExecutionTarget.IN_PROCESS);
        if (processor.stageCode() != FileParseStageCode.EXTRACT || processor.processorCode().equals("document.routed-extract")) {
            throw new IllegalArgumentException("unit must use a concrete extraction processor");
        }
        var artifacts = (plan.derivedInputBinding() == null ? workspace.artifacts() : Objects.requireNonNull(planner).inputs(plan, context)).stream().filter(artifact -> plan.artifactIds().contains(artifact.artifactId())).toList();
        if (artifacts.size() != plan.artifactIds().size()) throw new IllegalArgumentException("unit source artifacts are unavailable");
        for (var artifact : artifacts) {
            if (!context.tenantId().equals(artifact.tenantId()) || !context.sourceAppId().equals(artifact.sourceAppId())
                    || !context.requestId().equals(artifact.requestId())) throw new IllegalArgumentException("unit source scope mismatch");
        }
        var groups = workspace.groups().stream().filter(group -> plan.groupId().equals(group.groupId())).toList();
        if (groups.size() != 1) throw new IllegalArgumentException("unit document group is unavailable");
        List<io.saasforge.fileparsing.core.workspace.FileParseArtifact> evidence = workspace.sourceEvidenceArtifacts();
        if (evidence == null) evidence = workspace.artifacts();
        for (var artifact : evidence) {
            if (!context.tenantId().equals(artifact.tenantId()) || !context.sourceAppId().equals(artifact.sourceAppId())
                    || !context.requestId().equals(artifact.requestId())) {
                throw new IllegalArgumentException("unit provenance scope mismatch");
            }
        }
        var mapping = plan.derivedInputBinding() == null ? Map.<Long, Long>of() : plan.derivedInputBinding().sources().stream()
                .collect(java.util.stream.Collectors.toMap(io.saasforge.fileparsing.core.flow.FileParseDerivedInputBinding.Source::originalArtifactId,
                        io.saasforge.fileparsing.core.flow.FileParseDerivedInputBinding.Source::artifactId));
        var filtered = new FileParseStageWorkspace(workspace.request(), workspace.inputItems(), artifacts, groups,
                workspace.groupItems().stream().filter(item -> plan.groupId().equals(item.groupId()) && plan.artifactIds().contains(mapping.getOrDefault(item.artifactId(), item.artifactId()))).toList(),
                List.of(), List.of(), Optional.empty(), evidence, mapping);
        Map<String, Object> inputs = new LinkedHashMap<>(context.safeInputs());
        for (String field : List.of("extractedCandidateGroups", "extractedCandidate", "normalizedCandidateGroups", "normalizedCandidate",
                "extractedUnitCandidates", "cleanedUnitCandidates", "mappedUnitCandidates", "transformationTraces",
                "_fileParseQualityProof", "_fileParsePendingQuality", "_fileParseQualityHistory")) inputs.remove(field);
        inputs.put("businessHandlerCode", plan.businessHandlerCode());
        inputs.put("executionUnitCode", plan.unitCode()); inputs.put("profileVersionId", plan.profileVersionId().toString());
        var executionContext = new FileParseProcessorContext(context.tenantId(), context.sourceAppId(), context.requestId(),
                FileParseStageCode.EXTRACT, inputs, plan.processorParameters(), filtered, context.workspaceWriter(), context.stageReceiptId(),
                        context.storageProof() != null && context.storageProof().unit() != null ? context.storageProof() : null);
        try { return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(processor.execute(executionContext)); }
        catch (io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending pending) {
            if (!plan.usesFlowHost() || plan.kind() == io.saasforge.fileparsing.core.flow.FileParseUnitKind.STRATEGY || pending.flows().size() != 1)
                throw new IllegalArgumentException("unit Flow wait must belong to its concrete ROOT/REPAIR host");
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Pending(pending.flows().getFirst(),pending.nextRunAt(),pending.reason());
        }
        catch (io.saasforge.fileparsing.core.stage.FileParseStageExecutionException failure) {
            if (!(failure instanceof io.saasforge.fileparsing.core.flow.FileParsePendingDiagnosticFailure pending)
                    || pending.diagnostics().isEmpty() || !(processor instanceof io.saasforge.fileparsing.port.FileParseDiagnosticPublisher publisher))
                return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Failure(failure);
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Failure(new io.saasforge.fileparsing.core.flow.FileParseDiagnosticFailureException(failure,
                    publisher.publishDiagnostics(executionContext, pending.diagnostics()),
                    io.saasforge.common.json.LongValueContract.positiveString(Objects.toString(inputs.get("_fileParseUnitId"),null),"unitId")));
        }
    }
}
