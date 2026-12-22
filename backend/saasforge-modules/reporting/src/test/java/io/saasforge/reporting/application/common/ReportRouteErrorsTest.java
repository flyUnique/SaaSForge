package io.saasforge.reporting.application.common;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatarelease.core.routing.RouteChecks;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportRouteErrorsTest {
    @Test
    void missingStableAndPausedBaselineAreReportReleaseUnavailability() {
        for (String code : new String[] {"STABLE_VERSION_MISSING", "BASELINE_MISSING"}) {
            var failure = RouteChecks.unavailable(code);
            assertThatThrownBy(() -> ReportRouteErrors.selection(() -> {throw failure;}))
                    .isInstanceOfSatisfying(ReportingRuntimeException.class, translated -> {
                        assertThat(translated.getExternalCode()).isEqualTo("REPORT_RELEASE_UNAVAILABLE");
                        assertThat(translated.getCause()).isSameAs(failure);
                    });
        }
    }

    @Test
    void authorizationConflictsInvalidReferencesAndOtherBusinessFailuresKeepTheirOriginalContract() {
        for (ApplicationException failure : new ApplicationException[] {
                RouteChecks.forbidden("EXECUTION_DENIED"), RouteChecks.conflict(), RouteChecks.bad("reference"),
                RouteChecks.unavailable("POLICY_CONTENT_CHANGED"), RouteChecks.unavailable("NATIVE_CURRENT_MISSING"),
                new ApplicationException(ErrorType.FORBIDDEN, "METADATA_ROUTE_BASELINE_MISSING", "denied")}) {
            assertThatThrownBy(() -> ReportRouteErrors.selection(() -> {throw failure;})).isSameAs(failure);
        }
    }

    @Test
    void successfulSelectionRemainsTheSameValue() {
        Object selected = new Object();
        assertThat(ReportRouteErrors.selection(() -> selected)).isSameAs(selected);
    }
}
