package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.application.flow.FileParseDocumentRouter;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.stage.FileParseCheckpointWrite;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class DocumentRouteProcessor implements FileParseStageProcessor {
    private static final JsonMapper JSON = new JsonMapper();
    private final FileParseDocumentRouter router;

    public DocumentRouteProcessor(FileParseDocumentRouter router) {
        this.router = Objects.requireNonNull(router);
    }

    @Override
    public FileParseProcessorDescriptor descriptor() {
        return FileParseProcessorDescriptor.builder("document.route", "1", FileParseStageCode.ROUTE)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(FileParseArtifactRole.INPUT))
                .checkpointTypes(Set.of(FileParseCheckpointType.ROUTE_CONFIRMATION))
                .safeParameters(JSON.readTree("""
                        {"type":"object","oneOf":[
                          {"required":["routes"],"properties":{"routes":{"type":"array","minItems":1}},
                           "not":{"anyOf":[{"required":["providerCode"]},{"required":["providerVersion"]}]}},
                          {"required":["providerCode","providerVersion"],"properties":{
                            "providerCode":{"type":"string","pattern":"^[a-z][a-z0-9_.-]{0,79}$"},
                            "providerVersion":{"type":"string","pattern":"^[A-Za-z0-9][A-Za-z0-9_.-]{0,79}$"}},
                           "additionalProperties":false}
                        ]}
                        """))
                .build();
    }

    @Override public long maximumInputBytes() { return 50L * 1024 * 1024; }
    @Override public long maximumOutputBytes() { return 20L * 1024 * 1024; }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != FileParseStageCode.ROUTE) {
            throw new IllegalArgumentException("routing stage mismatch");
        }
        var result = router.route(context);
        if (result.pending() != null) {
            var pending = result.pending();
            Long jobId = context.requireWorkspace().request().asyncJobId();
            int order = stageNumber(context, "stageOrder");
            int attempt = stageNumber(context, "stageAttempt");
            var summary = pending.safeSummary();
            var checkpoint = context.requireWorkspaceWriter().openCheckpoint(new FileParseCheckpointWrite(
                    context.tenantId(), context.sourceAppId(), context.requestId(), jobId,
                    FileParseStageCode.ROUTE, order, attempt, FileParseCheckpointType.ROUTE_CONFIRMATION,
                    JSON.valueToTree(summary), summary, pending.deadlineAt(), "SYSTEM", null,
                    "async-job:" + jobId + ":route:" + context.stageReceiptId()));
            return new FileParseProcessorResult(FileParseStageOutcome.WAITING_CONFIRMATION,
                    context.safeInputs(), List.of(), List.of(), List.of(), List.of(), Optional.of(checkpoint.checkpointId()));
        }
        var output = new LinkedHashMap<>(context.safeInputs());
        output.put("routedUnitCount", result.plans().size());
        output.put("routedUnitCodes", result.plans().stream().map(FileParseUnitPlan::unitCode).toList());
        return FileParseProcessorResult.success(output);
    }

    private static int stageNumber(FileParseProcessorContext context, String name) {
        if (!(context.safeInputs().get(name) instanceof Integer value) || value < 1) {
            throw new IllegalStateException("routing stage requires its current " + name);
        }
        return value;
    }
}
