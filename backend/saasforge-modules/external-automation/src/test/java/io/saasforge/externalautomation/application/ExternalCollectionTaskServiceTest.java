package io.saasforge.externalautomation.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.core.ExternalSiteAccountStatus;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalCollectionTaskServiceTest {

    private final AsyncJobService asyncJobService = mock(AsyncJobService.class);
    private final ExternalSiteAccountRepository accountRepository = mock(ExternalSiteAccountRepository.class);
    private final ExternalOperationRegistry registry = new InMemoryExternalOperationRegistry(List.of(
            new ExternalOperationDefinition("mock", "account.verify", "v1", "VERIFY_ACCOUNT", true, false, 100, 1),
            new ExternalOperationDefinition("mock", "collection.read", "v1", "READ_COLLECTION", false, true, 100, 1)
    ));
    private final ExternalCollectionTaskService service = new ExternalCollectionTaskService(asyncJobService, registry, accountRepository, java.time.Duration.ofMinutes(10), new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accountRepository, java.time.Clock.systemUTC()));

    @Test
    void submitsCollectionJobWithWhitelistedOperation() {
        AsyncJob job = AsyncJob.create(1L, 1L, 9001L, "external-collection", "mock-collection", "draft-1", Map.of(), 3, Instant.parse("2026-07-12T00:00:00Z"));
        when(asyncJobService.submit(org.mockito.ArgumentMatchers.any())).thenReturn(job);

        ExternalCollectionTaskView view = service.submit(new ExternalCollectionTaskCommand(systemContext(), "mock", "collection.read", "v1", null, Map.of("pageNo", 1, "pageSize", 10), Map.of("captchaMode", "AUTO_SOLVE", "timeoutSeconds", 90, "returnMode", "INLINE"), "mock-collection", "draft-1", "mock-page-1"));

        assertThat(view.jobId()).isEqualTo(9001L);
        ArgumentCaptor<SubmitAsyncJobCommand> captor = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        verify(asyncJobService).submit(captor.capture());
        assertThat(captor.getValue().jobType()).isEqualTo("external-collection");
        assertThat(captor.getValue().payload()).containsEntry("siteCode", "mock");
        assertThat(captor.getValue().payload()).containsEntry("operationCode", "collection.read");
    }

    @Test
    void registersMockCollectionReadOperationPolicy() {
        ExternalOperationDefinition definition = registry.find("mock", "collection.read", "v1").orElseThrow();

        assertThat(definition.operationType()).isEqualTo("READ_COLLECTION");
        assertThat(definition.credentialRequired()).isFalse();
        assertThat(definition.captchaAutoSolveAllowed()).isTrue();
        assertThat(definition.maxPageSize()).isEqualTo(100);
        assertThat(definition.maxPages()).isEqualTo(1);
    }

    @Test
    void submitsCredentialBackedCollectionWithSelectedActiveAccount() {
        AsyncJob job = AsyncJob.create(1L, 1L, 9002L, "external-collection", "mock-account-verify", "draft-2", Map.of(), 3, Instant.parse("2026-07-12T00:00:00Z"));
        when(asyncJobService.submit(org.mockito.ArgumentMatchers.any())).thenReturn(job);
        when(accountRepository.findById(1L, 1L, 2001L)).thenReturn(Optional.of(unverifiedActiveAccount()));

        ExternalCollectionTaskView view = service.submit(new ExternalCollectionTaskCommand(
                systemContext(),
                "mock",
                "account.verify",
                "v1",
                2001L,
                Map.of(),
                Map.of("timeoutSeconds", 90, "returnMode", "INLINE"),
                "mock-account-verify",
                "draft-2",
                "mock-account-1"
        ));

        assertThat(view.jobId()).isEqualTo(9002L);
        ArgumentCaptor<SubmitAsyncJobCommand> captor = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        verify(asyncJobService).submit(captor.capture());
        assertThat(captor.getValue().payload())
                .containsEntry("siteCode", "mock")
                .containsEntry("operationCode", "account.verify")
                .containsEntry("externalSiteAccountId", "2001")
                .containsEntry("credentialId", "41").containsEntry("materialVersion", "1").containsEntry("accountBindingGeneration", "1");
    }

    @Test
    void rejectsCredentialRequiredCollectionWithoutAccount() {
        assertThatThrownBy(() -> service.submit(new ExternalCollectionTaskCommand(
                systemContext(),
                "mock",
                "account.verify",
                "v1",
                null,
                Map.of(),
                Map.of(),
                "mock-account-verify",
                "draft-2",
                null
        ))).isInstanceOf(ExternalAutomationException.class)
                .hasMessage("external site account is required for this operation");
    }

    @Test
    void rejectsCredentialRequiredCollectionWhenAccountSiteDoesNotMatchOperation() {
        when(accountRepository.findById(1L, 1L, 2001L)).thenReturn(Optional.of(otherSiteAccount()));

        assertThatThrownBy(() -> service.submit(new ExternalCollectionTaskCommand(
                systemContext(),
                "mock",
                "account.verify",
                "v1",
                2001L,
                Map.of(),
                Map.of(),
                "mock-account-verify",
                "draft-2",
                null
        ))).isInstanceOf(ExternalAutomationException.class)
                .hasMessage("external site account does not match operation site");
    }

    @Test
    void rejectsUnknownOperation() {
        assertThatThrownBy(() -> service.submit(new ExternalCollectionTaskCommand(systemContext(), "mock", "unknown", "v1", null, Map.of(), Map.of(), "mock-collection", "draft-1", null))).isInstanceOf(ExternalAutomationException.class)
                .hasMessage("external collection operation is not supported");
    }

    @Test
    void rejectsAutoSolveWhenOperationDoesNotAllowIt() {
        assertThatThrownBy(() -> service.submit(new ExternalCollectionTaskCommand(systemContext(), "mock", "account.verify", "v1", null, Map.of(), Map.of("captchaMode", "AUTO_SOLVE"), "verify", "account-1", null))).isInstanceOf(ExternalAutomationException.class)
                .hasMessage("captcha auto solve is not allowed for this operation");
    }

    private static SecurityContext systemContext() {
        return new SecurityContext(
                new TenantContext(1L, "tenant-1", "PLATFORM", "Tenant 1", 0L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 100L, "admin", "INTERNAL"),
                Set.of(),
                Set.of("external-automation:collection:create"),
                List.of(),
                "trace-collection"
        );
    }

    private static ExternalSiteAccount unverifiedActiveAccount() {
        return new ExternalSiteAccount(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "Mock 主账号", "m***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(1L), ExternalSiteAccountStatus.ACTIVE, 0L, Instant.parse("2026-07-12T00:00:00Z"), Instant.parse("2026-07-12T00:00:00Z"), "SYS_USER", 1001L, "SYS_USER", 1001L, null);
    }

    private static ExternalSiteAccount otherSiteAccount() {
        return ExternalSiteAccount.create(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "other-site", "其他站点账号", "o***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")).markVerified(io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:01:00Z"));
    }
}
