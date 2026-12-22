package io.saasforge.reporting.application.common;

import io.saasforge.event.model.StandardEventContext;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ReportingEventContextsTest {

    @ParameterizedTest
    @ValueSource(longs = {2L, 3L})
    void liveWorkerContextIsAcceptedByTheStandardEventConsumer(Long appId) {
        AppContext app = app(appId);
        SecurityContext worker = SecurityContext.systemExecution(
                new TenantContext(10L, "tenant-a", "PLATFORM", "Tenant A", 1L),
                app, "trace-worker", "async-job:71");

        var event = ReportingEventContexts.from(worker);
        var restored = StandardEventContext.from(event.values(), requestedApp -> {
            assertThat(requestedApp).isEqualTo(appId);
            return app;
        });

        assertThat(restored.sourceAppContext()).isEqualTo(app);
        assertThat(restored.tenantId()).isEqualTo(10L);
        assertThat(restored.traceId()).isEqualTo("trace-worker");
        assertThat(event.values()).containsEntry("executionScope", "APP")
                .containsEntry("principalType", "SYSTEM")
                .doesNotContainKey("principalId");
    }

    @ParameterizedTest
    @ValueSource(longs = {2L, 3L})
    void persistedFailureContextUsesRegisteredAppWithoutFabricatingItsVersion(Long appId) {
        AppContext app = app(appId);

        var event = ReportingEventContexts.fallback(
                appId, 10L, app.appCode(), PrincipalType.SYS_USER, 17L, null, "trace-failure");
        var restored = StandardEventContext.from(event.values(), requestedApp -> {
            assertThat(requestedApp).isEqualTo(appId);
            return app;
        });

        assertThat(restored.sourceAppContext()).isEqualTo(app);
        assertThat(restored.tenantId()).isEqualTo(10L);
        assertThat(restored.traceId()).isEqualTo("trace-failure");
        assertThat(event.values()).containsEntry("executionScope", "APP")
                .containsEntry("sourceAppId", appId.toString())
                .containsEntry("principalId", "17")
                .doesNotContainKeys("sourceAppName", "sourceAppVersion");
    }

    private static AppContext app(Long appId) {
        return new AppContext(appId, "app-" + appId, "Registered App " + appId, appId + 5L);
    }
}
