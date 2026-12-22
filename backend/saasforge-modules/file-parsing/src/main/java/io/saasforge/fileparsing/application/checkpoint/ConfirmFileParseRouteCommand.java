package io.saasforge.fileparsing.application.checkpoint;

import io.saasforge.fileparsing.core.workspace.FileParseRouteConfirmation;
import io.saasforge.security.SecurityContext;

import java.util.Map;
import java.util.Objects;

public record ConfirmFileParseRouteCommand(
        SecurityContext context,
        Long requestId,
        Long checkpointId,
        long checkpointVersionNo,
        Map<Long, String> selectedRoutes,
        String reason
) {
    public ConfirmFileParseRouteCommand {
        Objects.requireNonNull(context, "context must not be null");
        if (requestId == null || requestId < 1 || checkpointId == null || checkpointId < 1 || checkpointVersionNo < 0) {
            throw new IllegalArgumentException("request, checkpoint and checkpoint version must be valid");
        }
        if (selectedRoutes == null || selectedRoutes.isEmpty() || selectedRoutes.entrySet().stream().anyMatch(entry ->
                entry.getKey() == null || entry.getKey() < 1 || !FileParseRouteConfirmation.validRouteCode(entry.getValue()))) {
            throw new IllegalArgumentException("selectedRoutes must contain valid group ids and route codes");
        }
        selectedRoutes = Map.copyOf(selectedRoutes);
        if (reason == null || reason.isBlank() || reason.strip().length() > 1000) {
            throw new IllegalArgumentException("route confirmation reason must contain 1 to 1000 characters");
        }
        reason = reason.strip();
    }
}
