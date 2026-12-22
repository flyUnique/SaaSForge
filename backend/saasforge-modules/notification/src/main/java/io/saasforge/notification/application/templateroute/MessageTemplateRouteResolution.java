package io.saasforge.notification.application.templateroute;

import java.util.Objects;

public record MessageTemplateRouteResolution(
        String strategyType,
        String routeKey,
        MessageTemplateRouteResolutionStatus status,
        String errorCode,
        String errorMessage
) {

    public MessageTemplateRouteResolution {
        Objects.requireNonNull(strategyType, "strategyType must not be null");
        Objects.requireNonNull(status, "status must not be null");
    }

    public static MessageTemplateRouteResolution resolved(String strategyType, String routeKey) {
        return new MessageTemplateRouteResolution(
                strategyType,
                Objects.requireNonNull(routeKey, "routeKey must not be null"),
                MessageTemplateRouteResolutionStatus.RESOLVED,
                null,
                null
        );
    }

    public static MessageTemplateRouteResolution unmatched(String strategyType, String errorCode, String errorMessage) {
        return new MessageTemplateRouteResolution(
                strategyType,
                null,
                MessageTemplateRouteResolutionStatus.UNMATCHED,
                errorCode,
                errorMessage
        );
    }

    public static MessageTemplateRouteResolution failed(String strategyType, String errorCode, String errorMessage) {
        return new MessageTemplateRouteResolution(
                strategyType,
                null,
                MessageTemplateRouteResolutionStatus.FAILED,
                errorCode,
                errorMessage
        );
    }
}
