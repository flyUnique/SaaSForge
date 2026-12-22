package io.saasforge.app.fileparsing.web;

import io.saasforge.fileparsing.application.checkpoint.ConfirmFileParseRouteCommand;
import io.saasforge.security.SecurityContext;

import java.util.Map;

public record ConfirmFileParseRouteRequest(
        Long checkpointId,
        Long checkpointVersionNo,
        Map<Long, String> selectedRoutes,
        String reason
) {
    ConfirmFileParseRouteCommand toCommand(SecurityContext context, Long requestId) {
        if (checkpointVersionNo == null) {
            throw new IllegalArgumentException("checkpointVersionNo must not be null");
        }
        return new ConfirmFileParseRouteCommand(
                context, requestId, checkpointId, checkpointVersionNo, selectedRoutes, reason);
    }
}
