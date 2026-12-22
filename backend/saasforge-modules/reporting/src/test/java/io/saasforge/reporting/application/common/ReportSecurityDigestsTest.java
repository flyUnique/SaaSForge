package io.saasforge.reporting.application.common;

import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ReportSecurityDigestsTest {

    private final ReportSecurityDigests digests = new ReportSecurityDigests(new ReportCanonicalJson());

    @Test
    void securityDigestIsCanonicalAndIgnoresTraceAndSession() {
        SecurityContext first = context(
                new LinkedHashSet<>(List.of(2L, 1L)),
                new LinkedHashSet<>(List.of("report:execution:run", "report:definition:read")),
                List.of(
                        new SecurityDataScope("orders", DataScopeType.DEPARTMENT, "2"),
                        new SecurityDataScope("orders", DataScopeType.SELF, "1")),
                "trace-a", 10L);
        SecurityContext second = context(
                new LinkedHashSet<>(List.of(1L, 2L)),
                new LinkedHashSet<>(List.of("report:definition:read", "report:execution:run")),
                List.of(
                        new SecurityDataScope("orders", DataScopeType.SELF, "1"),
                        new SecurityDataScope("orders", DataScopeType.DEPARTMENT, "2")),
                "trace-b", 11L);

        assertThat(digests.dataScope(first)).isEqualTo(digests.dataScope(second));
        assertThat(digests.securityContext(first)).isEqualTo(digests.securityContext(second));
    }

    @Test
    void parameterDigestIsIndependentOfMapInsertionOrder() {
        Map<String, ReportScalar> first = new java.util.LinkedHashMap<>();
        first.put("year", ReportScalar.number("2026.00"));
        first.put("region", ReportScalar.text("HK"));
        Map<String, ReportScalar> second = new java.util.LinkedHashMap<>();
        second.put("region", ReportScalar.text("HK"));
        second.put("year", ReportScalar.number("2026"));

        assertThat(digests.parameters(first)).isEqualTo(digests.parameters(second));
    }

    private static SecurityContext context(Set<Long> orgIds, Set<String> permissions,
                                           List<SecurityDataScope> scopes, String traceId, Long sessionId) {
        return new SecurityContext(
                new TenantContext(10L, "tenant-10", "ADMIN", "Tenant 10", 1),
                new AppContext(1L, "platform", "Platform Console", 1),
                new LinkedHashSet<>(List.of(11L, 10L)),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 17L, "User 17", "INTERNAL"),
                new LinkedHashSet<>(List.of("REPORT_VIEWER", "REPORT_RUNNER")),
                permissions,
                scopes,
                100L,
                orgIds,
                new LinkedHashSet<>(List.of(202L, 201L)),
                traceId,
                AuthenticationMethod.BEARER,
                sessionId);
    }
}
