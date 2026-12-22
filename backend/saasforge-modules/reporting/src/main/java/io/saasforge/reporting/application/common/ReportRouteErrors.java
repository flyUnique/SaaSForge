package io.saasforge.reporting.application.common;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

import java.util.Set;
import java.util.function.Supplier;

/** The report product classifies missing executable selections without changing route authority. */
public final class ReportRouteErrors {
    private static final Set<String> MISSING_SELECTION = Set.of(
            "METADATA_ROUTE_STABLE_VERSION_MISSING", "METADATA_ROUTE_BASELINE_MISSING");

    private ReportRouteErrors() {
    }

    public static <T> T selection(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (ApplicationException failure) {
            if (failure.errorType() == ErrorType.BUSINESS && MISSING_SELECTION.contains(failure.errorCode())) {
                throw new ReportingRuntimeException(ReportingErrorCode.RELEASE_UNAVAILABLE,
                        ReportingErrorCode.RELEASE_UNAVAILABLE.externalCode(), failure);
            }
            throw failure;
        }
    }
}
