package io.saasforge.app.fileparsing.security;

import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RequestedByFileParseAiExecutionContextResolverTest {

    private static final Long TENANT_ID = 10L;
    private static final Long APP_ID = 22L;
    private static final Long REQUEST_ID = 9001L;
    private static final Long USER_ID = 501L;
    private static final Instant NOW = Instant.parse("2026-09-04T07:00:00Z");

    private final FileParseRequestRepository requestRepository = mock(FileParseRequestRepository.class);
    private final AppContextResolver appContextResolver = mock(AppContextResolver.class);
    private final IamAuthenticationService iamAuthenticationService = mock(IamAuthenticationService.class);
    private final RequestedByFileParseAiExecutionContextResolver resolver =
            new RequestedByFileParseAiExecutionContextResolver(
                    requestRepository,
                    appContextResolver,
                    iamAuthenticationService
            );

    @Test
    void reloadsSubmittedSysUserContextForFileParseAiExecution() {
        AppContext appContext = new AppContext(APP_ID, "app-b", "Secondary App", 0L);
        SecurityContext currentContext = securityContext(appContext, "original-trace");
        when(requestRepository.findSnapshotById(TENANT_ID, APP_ID, REQUEST_ID))
                .thenReturn(Optional.of(snapshot(PrincipalType.SYS_USER.name(), USER_ID)));
        when(appContextResolver.requireAppContext(APP_ID)).thenReturn(appContext);
        when(iamAuthenticationService.createSecurityContext(USER_ID, TENANT_ID, appContext)).thenReturn(currentContext);

        SecurityContext resolved = resolver.resolve(context());

        assertThat(resolved.tenantId()).isEqualTo(TENANT_ID);
        assertThat(resolved.appId()).isEqualTo(APP_ID);
        assertThat(resolved.actor().actorType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(resolved.actor().actorId()).isEqualTo(USER_ID);
        assertThat(resolved.permissionCodes()).containsExactly("file-parse:ai:execute");
        assertThat(resolved.traceId()).isEqualTo("file-parse-request:9001");
        assertThat(resolved.authMethod()).isEqualTo(AuthenticationMethod.BEARER);
        verify(iamAuthenticationService).createSecurityContext(USER_ID, TENANT_ID, appContext);
    }

    @Test
    void rejectsNonSysUserRequesterBeforeReloadingSecurityContext() {
        when(requestRepository.findSnapshotById(TENANT_ID, APP_ID, REQUEST_ID))
                .thenReturn(Optional.of(snapshot(PrincipalType.SYSTEM.name(), 99L)));

        assertThatThrownBy(() -> resolver.resolve(context()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SYS_USER requester");
        verifyNoInteractions(appContextResolver, iamAuthenticationService);
    }

    private static FileParseProcessorContext context() {
        return new FileParseProcessorContext(
                TENANT_ID,
                APP_ID,
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                Map.of()
        );
    }

    private static FileParseRequestSnapshot snapshot(String requestedByType, Long requestedById) {
        return new FileParseRequestSnapshot(
                REQUEST_ID,
                TENANT_ID,
                APP_ID,
                100L,
                101L,
                "app-b.bank-statement.v1",
                "app-b-accounting-source",
                "file-bank-1",
                "a".repeat(64),
                "SECONDARY_APP_ACCOUNTING_BOOK",
                "4001",
                8001L,
                "idem-1",
                FileParseSubmissionMode.SINGLE_FILE,
                FileParseStageCode.EXTRACT,
                1,
                0,
                0,
                0,
                0,
                0,
                FileParseRequestStatus.PROCESSING,
                requestedByType,
                requestedById,
                NOW,
                null,
                null,
                null,
                0L
        );
    }

    private static SecurityContext securityContext(AppContext appContext, String traceId) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-10", "CUSTOMER", "Tenant 10", 0L),
                appContext,
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, USER_ID, "User 501", "INTERNAL"),
                Set.of("operator"),
                Set.of("file-parse:ai:execute"),
                List.of(),
                traceId
        );
    }
}
