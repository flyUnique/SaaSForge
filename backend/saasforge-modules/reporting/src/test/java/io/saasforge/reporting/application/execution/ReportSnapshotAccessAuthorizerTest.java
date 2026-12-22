package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReportSnapshotAccessAuthorizerTest {

    private final ReportExecutionRepository executions = mock(ReportExecutionRepository.class);
    private final ReportResultSnapshotRepository snapshots = mock(ReportResultSnapshotRepository.class);
    private final ReportSecurityDigests digests = new ReportSecurityDigests(new ReportCanonicalJson());
    private final SecurityContext original = context(17L, Set.of(100L), permissions());
    private final ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
    private final ReportExecution execution = mock(ReportExecution.class);
    private final ReportSnapshotAccessAuthorizer authorizer = new ReportSnapshotAccessAuthorizer(
            new ReportAccessPolicy(), executions, snapshots, digests);

    @BeforeEach
    void setUp() {
        when(snapshot.id()).thenReturn(700L);
        when(snapshot.executionId()).thenReturn(500L);
        when(execution.snapshotId()).thenReturn(700L);
        when(execution.executionPrincipalId()).thenReturn(17L);
        when(execution.dataScopeDigest()).thenReturn(digests.dataScope(original));
        when(execution.securityDigest()).thenReturn(digests.securityContext(original));
        when(snapshots.findById(1L, 10L, 700L)).thenReturn(Optional.of(snapshot));
        when(executions.findById(1L, 10L, 500L)).thenReturn(Optional.of(execution));
    }

    @Test
    void exportAuthorizationReturnsTheSnapshotAndExecutionForTheOriginalPrincipal() {
        ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorized = authorizer.authorizeExport(original, 700L);

        assertThat(authorized.snapshot()).isSameAs(snapshot);
        assertThat(authorized.execution()).isSameAs(execution);
    }

    @Test
    void backgroundExportAuthorizationAllowsTrustedContextWithoutBearerSession() {
        SecurityContext background = original.withSessionId(null);

        ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorized =
                authorizer.authorizeBackgroundExport(background, 700L);

        assertThat(authorized.snapshot()).isSameAs(snapshot);
        assertThat(authorized.execution()).isSameAs(execution);
    }

    @Test
    void exportAuthorizationRequiresExportViewAndDefinitionReadPermissions() {
        assertThatThrownBy(() -> authorizer.authorizeExport(
                context(17L, Set.of(100L), Set.of("report:snapshot:view", "report:definition:read")), 700L))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_FORBIDDEN");
        assertThatThrownBy(() -> authorizer.authorizeExport(
                context(17L, Set.of(100L), Set.of("report:snapshot:export", "report:definition:read")), 700L))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_FORBIDDEN");
        assertThatThrownBy(() -> authorizer.authorizeExport(
                context(17L, Set.of(100L), Set.of("report:snapshot:export", "report:snapshot:view")), 700L))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_FORBIDDEN");
    }

    @Test
    void backgroundExportAuthorizationRequiresExportViewAndDefinitionReadPermissions() {
        assertThatThrownBy(() -> authorizer.authorizeBackgroundExport(
                context(17L, Set.of(100L), Set.of("report:snapshot:view", "report:definition:read"))
                        .withSessionId(null), 700L))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_FORBIDDEN");
        assertThatThrownBy(() -> authorizer.authorizeBackgroundExport(
                context(17L, Set.of(100L), Set.of("report:snapshot:export", "report:definition:read"))
                        .withSessionId(null), 700L))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_FORBIDDEN");
        assertThatThrownBy(() -> authorizer.authorizeBackgroundExport(
                context(17L, Set.of(100L), Set.of("report:snapshot:export", "report:snapshot:view"))
                        .withSessionId(null), 700L))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_FORBIDDEN");
    }

    @Test
    void webExportAuthorizationStillRequiresBearerSession() {
        assertThatThrownBy(() -> authorizer.authorizeExport(original.withSessionId(null), 700L))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_FORBIDDEN");
    }

    @Test
    void exportAuthorizationRejectsAnotherPrincipal() {
        assertThatThrownBy(() -> authorizer.authorizeExport(
                context(18L, Set.of(100L), permissions()), 700L))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_FORBIDDEN");
    }

    @Test
    void exportAuthorizationRejectsChangedDataScope() {
        assertThatThrownBy(() -> authorizer.authorizeExport(
                context(17L, Set.of(101L), permissions()), 700L))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_SECURITY_CONTEXT_CHANGED");
    }

    @Test
    void exportAuthorizationRejectsChangedSecurityDigest() {
        Set<String> changedPermissions = Set.of(
                "report:snapshot:export", "report:snapshot:view", "report:definition:read",
                "report:execution:read");

        assertThatThrownBy(() -> authorizer.authorizeExport(
                context(17L, Set.of(100L), changedPermissions), 700L))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_SECURITY_CONTEXT_CHANGED");
    }

    private static Set<String> permissions() {
        return Set.of("report:snapshot:export", "report:snapshot:view", "report:definition:read");
    }

    private static SecurityContext context(Long principalId, Set<Long> orgIds, Set<String> permissionCodes) {
        return new SecurityContext(
                new TenantContext(10L, "tenant-10", "ADMIN", "Tenant 10", 1),
                new AppContext(1L, "platform", "Platform Console", 1), Set.of(10L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, principalId, "User", "INTERNAL"),
                Set.of("REPORT_VIEWER"), permissionCodes, List.of(),
                100L, orgIds, Set.of(), "trace", AuthenticationMethod.BEARER, 99L);
    }
}
