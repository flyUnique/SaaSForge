package io.saasforge.app.fileparsing.web;

import io.saasforge.fileparsing.application.checkpoint.ConfirmFileParseCheckpointCommand;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;

public record ConfirmFileParseCheckpointRequest(
        Long checkpointId,
        Long checkpointVersionNo,
        List<ConfirmedGroupRequest> confirmedGroups,
        List<Long> confirmedArtifactOrder,
        List<String> riskAcknowledgements,
        String comment
) {

    ConfirmFileParseCheckpointCommand toCommand(SecurityContext context, Long requestId) {
        return new ConfirmFileParseCheckpointCommand(
                Objects.requireNonNull(context, "context must not be null"),
                requestId,
                checkpointId,
                requireCheckpointVersionNo(),
                confirmedGroups == null
                        ? List.of()
                        : confirmedGroups.stream().map(ConfirmedGroupRequest::toCommand).toList(),
                confirmedArtifactOrder,
                riskAcknowledgements,
                comment
        );
    }

    private long requireCheckpointVersionNo() {
        if (checkpointVersionNo == null) {
            throw new IllegalArgumentException("checkpointVersionNo must not be null");
        }
        return checkpointVersionNo;
    }

    public record ConfirmedGroupRequest(String groupCode, List<Long> artifactIds) {

        ConfirmFileParseCheckpointCommand.ConfirmedGroup toCommand() {
            return new ConfirmFileParseCheckpointCommand.ConfirmedGroup(groupCode, artifactIds);
        }
    }
}
