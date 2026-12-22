package io.saasforge.fileparsing.adapter.toolflow.stage;

import io.saasforge.common.json.JsonValues;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseStageContract;
import java.util.LinkedHashMap;
import java.util.Objects;

abstract class AbstractStageContract implements FileParseStageContract {
    private final FileParseStageCode stage;
    private final FileParseFlowStageAdmissionPort admission;
    AbstractStageContract(FileParseStageCode stage, FileParseFlowStageAdmissionPort admission) {
        this.stage = Objects.requireNonNull(stage); this.admission = Objects.requireNonNull(admission);
    }
    @Override public final FileParseStageCode stageCode() { return stage; }
    @Override public final FileParseFlowAdmission prepare(FileParseProcessorContext context) {
        requireContext(context);
        validateConfiguration(context);
        return admission.prepare(context);
    }
    void validateConfiguration(FileParseProcessorContext context) { nativeContext(context); }
    final void requireContext(FileParseProcessorContext context) {
        if (context.stageCode() != stage) throw new IllegalArgumentException("FLOW_STAGE_MISMATCH");
        var workspace = context.requireWorkspace(); context.requireWorkspaceWriter();
        var request = workspace.request();
        if (context.stageReceiptId() == null || !context.tenantId().equals(request.tenantId())
                || !context.sourceAppId().equals(request.sourceAppId()) || !context.requestId().equals(request.requestId()))
            throw new IllegalArgumentException("Flow workspace scope mismatch");
        for (var artifact : workspace.artifacts()) {
            if (!context.tenantId().equals(artifact.tenantId()) || !context.sourceAppId().equals(artifact.sourceAppId())
                    || !context.requestId().equals(artifact.requestId())) throw new IllegalArgumentException("Flow artifact scope mismatch");
        }
        for (var group : workspace.groups()) {
            if (!context.tenantId().equals(group.tenantId()) || !context.sourceAppId().equals(group.sourceAppId())
                    || !context.requestId().equals(group.requestId())) throw new IllegalArgumentException("Flow group scope mismatch");
        }
        for (var input : workspace.inputItems()) {
            if (!context.tenantId().equals(input.tenantId()) || !context.sourceAppId().equals(input.sourceAppId())
                    || !context.requestId().equals(input.requestId())) throw new IllegalArgumentException("Flow input scope mismatch");
        }
        for (var item : workspace.groupItems()) {
            if (!context.tenantId().equals(item.tenantId()) || !context.sourceAppId().equals(item.sourceAppId())
                    || !context.requestId().equals(item.requestId())) throw new IllegalArgumentException("Flow group item scope mismatch");
        }
    }
    final FileParseProcessorContext auxiliary(FileParseProcessorContext context, FileParseToolResult output) {
        requireContext(context);
        if (output.failure() != null || !output.value().isObject()) throw new IllegalArgumentException("FLOW_STAGE_OUTPUT_INVALID");
        var inputs = new LinkedHashMap<>(context.safeInputs());
        java.util.Map<String, Object> value = io.saasforge.common.json.JsonContractSupport.strictMapper()
                .convertValue(output.value(), new tools.jackson.core.type.TypeReference<java.util.Map<String, Object>>() { });
        inputs.put("flowAuxiliary", JsonValues.immutableJsonMap(value, "Flow auxiliary"));
        return withInputs(nativeContext(context), inputs);
    }
    static FileParseProcessorContext nativeContext(FileParseProcessorContext context) {
        var values = io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.nativeParameters(context.safeParameters());
        return new FileParseProcessorContext(context.tenantId(), context.sourceAppId(), context.requestId(), context.stageCode(),
                context.safeInputs(), values, context.workspace(), context.workspaceWriter(), context.stageReceiptId());
    }
    static FileParseProcessorContext withInputs(FileParseProcessorContext context, java.util.Map<String, Object> inputs) {
        return new FileParseProcessorContext(context.tenantId(), context.sourceAppId(), context.requestId(), context.stageCode(),
                inputs, context.safeParameters(), context.workspace(), context.workspaceWriter(), context.stageReceiptId());
    }
}
