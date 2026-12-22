package io.saasforge.event.model;

import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StandardEventContextTest {

    private static final AppContext APP = new AppContext(42L, "app-b", "Secondary App", 7L);
    private static final AppContextResolver RESOLVER = appId -> {
        if (APP.appId().equals(appId)) {
            return APP;
        }
        throw new IllegalArgumentException("app not found: " + appId);
    };

    @ParameterizedTest
    @CsvSource({"tenantId,+9001", "tenantId,09001", "sourceAppId,+42", "sourceAppId,042",
            "sourceAppVersion,+7", "sourceAppVersion,07"})
    void rejectsNoncanonicalEventIdentityAndAppRevisionStrings(String field, String value) {
        var values = new LinkedHashMap<>(new StandardEventContext(9001L, APP, "current-event")
                .toEventContext().values());
        values.put(field, value);
        assertThatThrownBy(() -> StandardEventContext.from(values, RESOLVER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(field);
    }

    @Test
    void parsesTenantAndSourceAppFromEventContextValues() {
        StandardEventContext context = StandardEventContext.from(Map.of(
                "executionScope", "APP",
                "tenantId", "9001",
                "sourceAppId", "42",
                "sourceAppCode", "app-b",
                "sourceAppName", "Secondary App",
                "sourceAppVersion", "7",
                "traceId", "trace-event"
        ), RESOLVER);

        assertThat(context.tenantId()).isEqualTo(9001L);
        assertThat(context.sourceAppId()).isEqualTo(42L);
        assertThat(context.sourceAppCode()).isEqualTo("app-b");
        assertThat(context.sourceAppName()).isEqualTo("Secondary App");
        assertThat(context.sourceAppVersion()).isEqualTo(7L);
        assertThat(context.traceId()).isEqualTo("trace-event");
    }

    @Test
    void restoresTrustedSourceAppContextWhenSourceAppNameSnapshotDiffers() {
        StandardEventContext context = StandardEventContext.from(Map.of(
                "executionScope", "APP",
                "tenantId", "9001",
                "sourceAppId", "42",
                "sourceAppCode", "app-b",
                "sourceAppName", "Old Secondary App",
                "sourceAppVersion", "7"
        ), RESOLVER);

        assertThat(context.sourceAppContext()).isEqualTo(APP);
    }

    @Test
    void rejectsMissingSourceAppId() {
        assertThatThrownBy(() -> StandardEventContext.from(Map.of(
                "executionScope", "APP",
                "tenantId", "9001",
                "traceId", "trace-event"
        ), RESOLVER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sourceAppId");
    }

    @Test
    void restoresTrustedAppContextBySourceAppIdAndIgnoresMutableSourceAppNameSnapshot() {
        StandardEventContext context = StandardEventContext.from(Map.of(
                "executionScope", "APP",
                "tenantId", "9001",
                "sourceAppId", "42",
                "sourceAppCode", "app-b",
                "sourceAppName", "Old App Name",
                "sourceAppVersion", "7",
                "traceId", "trace-event"
        ), RESOLVER);

        assertThat(context.tenantId()).isEqualTo(9001L);
        assertThat(context.sourceAppId()).isEqualTo(42L);
        assertThat(context.sourceAppCode()).isEqualTo("app-b");
        assertThat(context.sourceAppName()).isEqualTo("Secondary App");
        assertThat(context.sourceAppVersion()).isEqualTo(7L);
        assertThat(context.traceId()).isEqualTo("trace-event");
    }

    @Test
    void rejectsMismatchedSourceAppCode() {
        assertThatThrownBy(() -> StandardEventContext.from(Map.of(
                "executionScope", "APP",
                "tenantId", "9001",
                "sourceAppId", "42",
                "sourceAppCode", "old-code",
                "sourceAppName", "Secondary App",
                "sourceAppVersion", "7"
        ), RESOLVER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sourceAppCode");
    }

    @Test
    void rejectsMismatchedSourceAppVersion() {
        assertThatThrownBy(() -> StandardEventContext.from(Map.of(
                "executionScope", "APP",
                "tenantId", "9001",
                "sourceAppId", "42",
                "sourceAppCode", "app-b",
                "sourceAppName", "Secondary App",
                "sourceAppVersion", "3"
        ), RESOLVER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sourceAppVersion");
    }

    @Test
    void rejectsUnscopedAndPlatformEvents() {
        for (Map<String, String> values : List.of(
                Map.of("tenantId", "9001", "sourceAppId", "42"),
                Map.of("executionScope", "PLATFORM", "tenantId", "9001", "sourceAppId", "42"))) {
            assertThatThrownBy(() -> StandardEventContext.from(values, RESOLVER))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("executionScope");
        }
    }

    @Test
    void buildsEventContextFromSecurityContext() {
        SecurityContext securityContext = new SecurityContext(
                new TenantContext(9001L, "tenant-9001", "PLATFORM", "Tenant 9001", 0L),
                APP,
                Set.of(9001L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Operator", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-security"
        );

        EventContext eventContext = StandardEventContext.from(securityContext).toEventContext();

        assertThat(eventContext.values()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "executionScope", "APP",
                "tenantId", "9001",
                "sourceAppId", "42",
                "sourceAppCode", "app-b",
                "sourceAppName", "Secondary App",
                "sourceAppVersion", "7",
                "traceId", "trace-security"
        ));
    }
}
