package io.saasforge.fileparsing.core.stage;

import java.util.Map;

public record FileParseProcessorContext(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        FileParseStageCode stageCode,
        Map<String, Object> safeInputs,
        Map<String, Object> safeParameters,
        FileParseStageWorkspaceView workspace,
        FileParseWorkspaceWriter workspaceWriter,
        Long stageReceiptId,
        FileParseStorageProof storageProof
) {

    public FileParseProcessorContext(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            FileParseStageCode stageCode,
            Map<String, Object> safeInputs
    ) {
        this(tenantId, sourceAppId, requestId, stageCode, safeInputs, Map.of(), null, null, null);
    }

    public FileParseProcessorContext(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            FileParseStageCode stageCode,
            Map<String, Object> safeInputs,
            Map<String, Object> safeParameters
    ) {
        this(tenantId, sourceAppId, requestId, stageCode, safeInputs, safeParameters, null, null, null);
    }

    public FileParseProcessorContext(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            FileParseStageCode stageCode,
            Map<String, Object> safeInputs,
            FileParseStageWorkspaceView workspace,
            FileParseWorkspaceWriter workspaceWriter
    ) {
        this(tenantId, sourceAppId, requestId, stageCode, safeInputs, Map.of(), workspace, workspaceWriter, null);
    }

    public FileParseProcessorContext(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            FileParseStageCode stageCode,
            Map<String, Object> safeInputs,
            Map<String, Object> safeParameters,
            FileParseStageWorkspaceView workspace,
            FileParseWorkspaceWriter workspaceWriter
    ) {
        this(tenantId, sourceAppId, requestId, stageCode, safeInputs, safeParameters, workspace, workspaceWriter, null);
    }

    public FileParseProcessorContext(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            FileParseStageCode stageCode,
            Map<String, Object> safeInputs,
            FileParseStageWorkspaceView workspace,
            FileParseWorkspaceWriter workspaceWriter,
            Long stageReceiptId
    ) {
        this(tenantId, sourceAppId, requestId, stageCode, safeInputs, Map.of(), workspace, workspaceWriter, stageReceiptId);
    }

    public FileParseProcessorContext(Long tenantId, Long sourceAppId, Long requestId, FileParseStageCode stageCode,
            Map<String, Object> safeInputs, Map<String, Object> safeParameters, FileParseStageWorkspaceView workspace,
            FileParseWorkspaceWriter workspaceWriter, Long stageReceiptId) {
        this(tenantId, sourceAppId, requestId, stageCode, safeInputs, safeParameters, workspace, workspaceWriter, stageReceiptId, null);
    }

    public FileParseProcessorContext {
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
        if (sourceAppId == null || sourceAppId <= 0) {
            throw new IllegalArgumentException("sourceAppId must be positive");
        }
        if (requestId == null || requestId <= 0) {
            throw new IllegalArgumentException("requestId must be positive");
        }
        if (stageCode == null) {
            throw new IllegalArgumentException("stageCode must not be null");
        }
        if (stageReceiptId != null && stageReceiptId < 1) {
            throw new IllegalArgumentException("stageReceiptId must be positive when present");
        }
        safeInputs = safeInputs == null ? Map.of() : Map.copyOf(safeInputs);
        safeParameters = io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.processorParameters(stageCode,safeParameters);
        safeParameters = FileParseStageContractValidation.copySafeObjectMap(
                safeParameters,
                "safeParameters",
                false
        );
    }

    public boolean hasWorkspace() {
        return workspace != null && workspaceWriter != null;
    }

    public FileParseStageWorkspaceView requireWorkspace() {
        if (workspace == null) {
            throw new IllegalStateException("file parse stage workspace is unavailable");
        }
        return workspace;
    }

    public FileParseWorkspaceWriter requireWorkspaceWriter() {
        if (workspaceWriter == null) {
            throw new IllegalStateException("file parse stage workspace writer is unavailable");
        }
        return workspaceWriter;
    }
}
