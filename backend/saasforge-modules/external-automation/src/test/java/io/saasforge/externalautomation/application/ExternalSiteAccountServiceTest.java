package io.saasforge.externalautomation.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.port.ExternalCredentialCipher;
import io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker;
import io.saasforge.externalautomation.port.ExternalSiteAccountFilter;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalSiteAccountServiceTest {

    @Test
    void createsEncryptedAccountAndReturnsOnlyMaskedCredentialMetadata() {
        InMemoryAccountRepository repository = new InMemoryAccountRepository();
        ExternalCredentialCipher cipher = new PrefixCipher();
        ExternalSiteAccountService service = new ExternalSiteAccountService(repository, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(repository, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC)), new tools.jackson.databind.json.JsonMapper(), () -> 2001L, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC), "fingerprint-secret", allowConfiguredOwner(), mock(AsyncJobService.class), Duration.ofMinutes(10));

        ExternalSiteAccountView view = service.create(new CreateExternalSiteAccountCommand(adminContext(), new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "主账号", "alice", ExternalAuthMode.PASSWORD, io.saasforge.externalautomation.testsupport.TestManagedCredentials.A, null, Map.of("mode", "mfa")));

        assertThat(repository.saved).allSatisfy(row -> assertThat(row.credentialAssociation().credentialId()).isNotNull());
        assertThat(view.accountId()).isEqualTo(2001L);
        assertThat(view.accountDisplayMask()).isEqualTo("a***");
        assertThat(view.status().name()).isEqualTo("ACTIVE");
        assertThat(view.verifiedCredentialIdentity()).isNull();
        assertThat(view.siteProfile()).containsEntry("mode", "mfa");
        assertThat(repository.values.get(2001L).credentialAssociation().credentialId()).isEqualTo(io.saasforge.externalautomation.testsupport.TestManagedCredentials.A);
        assertThat(ExternalSiteAccountView.class.getRecordComponents()).extracting(component -> component.getName())
                .doesNotContain("credential", "credentialCiphertext", "loginIdFingerprint", "siteProfilePayload");
    }

    @Test
    void createsExplicitRegisteredOwnerAndValidatesOwnership() {
        InMemoryAccountRepository repository = new InMemoryAccountRepository();
        ExternalAccountOwnershipChecker ownershipChecker = mock(ExternalAccountOwnershipChecker.class);
        ExternalSiteAccountService service = new ExternalSiteAccountService(repository, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(repository, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC)), new tools.jackson.databind.json.JsonMapper(), () -> 2002L, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC), "fingerprint-secret", ownershipChecker, mock(AsyncJobService.class), Duration.ofMinutes(10));

        ExternalSiteAccountView view = service.create(new CreateExternalSiteAccountCommand(adminContext(), new io.saasforge.externalautomation.core.ExternalAccountOwner("SYS_USER", 1001L), "mock", "公共账号", "alice", ExternalAuthMode.PASSWORD, io.saasforge.externalautomation.testsupport.TestManagedCredentials.A, null, Map.of()));

        assertThat(view.owner().ownerId()).isEqualTo(1001L);
        assertThat(repository.values.get(2002L).owner().ownerId()).isEqualTo(1001L);
        verify(ownershipChecker).requireAccess(any(), any());
    }

    @Test
    void rejectsCustomerOwnershipBeforePersistingOrEncryptingCredentials() {
        InMemoryAccountRepository repository = new InMemoryAccountRepository();
        ExternalCredentialCipher cipher = mock(ExternalCredentialCipher.class);
        when(cipher.activeKeyVersion()).thenReturn("v1");
        ExternalAccountOwnershipChecker ownershipChecker = mock(ExternalAccountOwnershipChecker.class);
        SecurityContext context = adminContext();
        doThrow(new SecurityException("customer is not writable in tenant scope"))
                .when(ownershipChecker).requireAccess(context, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L));
        ExternalSiteAccountService service = new ExternalSiteAccountService(repository, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(repository, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC)), new tools.jackson.databind.json.JsonMapper(), () -> 2001L, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC), "fingerprint-secret", ownershipChecker, mock(AsyncJobService.class), Duration.ofMinutes(10));

        assertThatThrownBy(() -> service.create(new CreateExternalSiteAccountCommand(context, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "Account", "alice", ExternalAuthMode.PASSWORD, io.saasforge.externalautomation.testsupport.TestManagedCredentials.A, null, Map.of()))).isInstanceOf(SecurityException.class)
                .hasMessage("customer is not writable in tenant scope");

        verify(ownershipChecker).requireAccess(context, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L));
        assertThat(repository.values).isEmpty();
        verify(cipher, never()).encrypt(any());
    }

    @Test
    void replacingCredentialsKeepsAccountUsableUntilExplicitVerifyFindsAProblem() {
        InMemoryAccountRepository repository = new InMemoryAccountRepository();
        ExternalSiteAccount account = ExternalSiteAccount.create(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "hk-cr", "HK CR 主账号", "h***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")).markVerified(io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:01:00Z"));
        repository.save(account);
        ExternalSiteAccountService service = new ExternalSiteAccountService(repository, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(repository, Clock.fixed(Instant.parse("2026-07-12T01:00:00Z"), ZoneOffset.UTC)), new tools.jackson.databind.json.JsonMapper(), () -> 3001L, Clock.fixed(Instant.parse("2026-07-12T01:00:00Z"), ZoneOffset.UTC), "fingerprint-secret", allowConfiguredOwner(), mock(AsyncJobService.class), Duration.ofMinutes(10));

        ExternalSiteAccountView view = service.replaceCredentials(new ReplaceExternalCredentialsCommand(adminContext(), 2001L, account.versionNo(), io.saasforge.externalautomation.testsupport.TestManagedCredentials.B, null));

        assertThat(view.status().name()).isEqualTo("ACTIVE");
        assertThat(view.currentCredentialIdentity().materialVersion()).isEqualTo(1L);
        assertThat(view.verifiedCredentialIdentity()).isNull();
        assertThat(repository.values.get(2001L).credentialAssociation().credentialId()).isEqualTo(io.saasforge.externalautomation.testsupport.TestManagedCredentials.B);
    }

    @Test
    void verificationSubmitsOnlyGenericAccountReferenceJob() {
        InMemoryAccountRepository repository = new InMemoryAccountRepository();
        ExternalSiteAccount account = ExternalSiteAccount.create(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "主账号", "a***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z"));
        repository.save(account);
        AsyncJobService jobService = mock(AsyncJobService.class);
        when(jobService.submit(any())).thenReturn(AsyncJob.create(1L, 1L, 9001L, ExternalSiteAccountService.VERIFY_JOB_TYPE, "external-site-account", "2001", Map.of(), 3, Instant.parse("2026-07-12T00:01:00Z")));
        ExternalSiteAccountService service = new ExternalSiteAccountService(repository, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(repository, Clock.systemUTC()), new tools.jackson.databind.json.JsonMapper(), () -> 3001L, Clock.systemUTC(), "fingerprint-secret", allowConfiguredOwner(), jobService, Duration.ofMinutes(10));

        service.verify(adminContext(), 2001L);
        service.verify(adminContext(), 2001L);

        ArgumentCaptor<io.saasforge.asynctask.core.SubmitAsyncJobCommand> commandCaptor =
                ArgumentCaptor.forClass(io.saasforge.asynctask.core.SubmitAsyncJobCommand.class);
        verify(jobService, times(2)).submit(commandCaptor.capture());
        assertThat(commandCaptor.getAllValues()).allSatisfy(command -> {
            assertThat(command.idempotencyKey()).isNull();
            assertThat(command.payload()).containsOnlyKeys("acceptanceVersion", "externalSiteAccountId", "credentialId", "materialVersion", "accountBindingGeneration");
            assertThat(command.timeout()).isEqualTo(java.time.Duration.ofMinutes(10));
        });
    }

    @Test
    void activatesRevokedAccountWithoutSubmittingVerificationJob() {
        InMemoryAccountRepository repository = new InMemoryAccountRepository();
        ExternalSiteAccount account = ExternalSiteAccount.create(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "主账号", "a***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")).markVerified(io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:01:00Z"))
                .revoke(new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:02:00Z"));
        repository.save(account);
        AsyncJobService jobService = mock(AsyncJobService.class);
        ExternalSiteAccountService service = new ExternalSiteAccountService(repository, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(repository, Clock.fixed(Instant.parse("2026-07-12T01:00:00Z"), ZoneOffset.UTC)), new tools.jackson.databind.json.JsonMapper(), () -> 3001L, Clock.fixed(Instant.parse("2026-07-12T01:00:00Z"), ZoneOffset.UTC), "fingerprint-secret", allowConfiguredOwner(), jobService, Duration.ofMinutes(10));

        ExternalSiteAccountView view = service.activate(adminContext(), 2001L);

        assertThat(view.status().name()).isEqualTo("ACTIVE");
        assertThat(view.currentCredentialIdentity().materialVersion()).isEqualTo(1L);
        assertThat(view.verifiedCredentialIdentity()).isEqualTo(io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity());
        assertThat(repository.values.get(2001L).status().name()).isEqualTo("ACTIVE");
        verify(jobService, never()).submit(any());
    }

    @Test
    void deletesAccountWithinCurrentTenant() {
        InMemoryAccountRepository repository = new InMemoryAccountRepository();
        repository.save(ExternalSiteAccount.create(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "主账号", "a***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")));
        repository.save(ExternalSiteAccount.create(1L, 2L, 2002L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 6001L), "mock", "其他租户账号", "b***", "fingerprint-2", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")));
        ExternalSiteAccountService service = new ExternalSiteAccountService(repository, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(repository, Clock.systemUTC()), new tools.jackson.databind.json.JsonMapper(), () -> 3001L, Clock.systemUTC(), "fingerprint-secret", allowConfiguredOwner(), mock(AsyncJobService.class), Duration.ofMinutes(10));

        service.delete(adminContext(), 2001L);

        assertThat(repository.findById(1L, 1L, 2001L)).isEmpty();
        assertThat(repository.findById(1L, 2L, 2002L)).isPresent();
    }

    @Test
    void listsAccountsBySiteCode() {
        InMemoryAccountRepository repository = new InMemoryAccountRepository();
        repository.save(ExternalSiteAccount.create(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "hk-cr", "CR 主账号", "c***", "fingerprint-cr", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")));
        repository.save(ExternalSiteAccount.create(1L, 1L, 2002L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "Mock 账号", "m***", "fingerprint-mock", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")));
        ExternalSiteAccountService service = new ExternalSiteAccountService(repository, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(repository, Clock.systemUTC()), new tools.jackson.databind.json.JsonMapper(), () -> 3001L, Clock.systemUTC(), "fingerprint-secret", allowConfiguredOwner(), mock(AsyncJobService.class), Duration.ofMinutes(10));

        ExternalSiteAccountPage page = service.list(adminContext(), new ExternalSiteAccountFilter(null, "hk-cr"), 0, 20);

        assertThat(page.records()).extracting(ExternalSiteAccountView::accountId).containsExactly(2001L);
        assertThat(page.total()).isEqualTo(1L);
    }

    @Test
    void rejectsSensitiveFieldsInUnencryptedSiteProfile() {
        InMemoryAccountRepository repository = new InMemoryAccountRepository();
        ExternalSiteAccountService service = new ExternalSiteAccountService(repository, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(repository, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC)), new tools.jackson.databind.json.JsonMapper(), () -> 2001L, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC), "fingerprint-secret", allowConfiguredOwner(), mock(AsyncJobService.class), Duration.ofMinutes(10));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.create(new CreateExternalSiteAccountCommand(adminContext(), new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "主账号", "alice", ExternalAuthMode.PASSWORD, io.saasforge.externalautomation.testsupport.TestManagedCredentials.A, null, Map.of("apiToken", "must-not-be-plaintext")))).isInstanceOf(ExternalAutomationException.class)
                .hasMessage("site profile must not contain sensitive fields");

        assertThat(repository.values).isEmpty();
    }

    @Test
    void accountActionsRecheckTheRegisteredOwnerBeforeReadingOrChangingTheAccount() {
        var repository = new InMemoryAccountRepository();
        var ownership = mock(ExternalAccountOwnershipChecker.class);
        var service = new ExternalSiteAccountService(repository,
                new io.saasforge.externalautomation.testsupport.TestManagedCredentials(repository, Clock.systemUTC()),
                new tools.jackson.databind.json.JsonMapper(), () -> 2001L, Clock.systemUTC(), "fingerprint-secret", ownership,
                mock(AsyncJobService.class), Duration.ofMinutes(10));
        var owner = new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L);
        service.create(new CreateExternalSiteAccountCommand(adminContext(), owner, "mock", "account", "alice", ExternalAuthMode.PASSWORD, 41L, null, Map.of()));
        var initial = repository.values.get(2001L);
        doThrow(new SecurityException("owner denied")).when(ownership).requireAccess(any(), org.mockito.ArgumentMatchers.eq(owner));
        assertThatThrownBy(() -> service.get(adminContext(), 2001L)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> service.update(new UpdateExternalSiteAccountCommand(adminContext(), 2001L, "changed", Map.of()))).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> service.disable(adminContext(), 2001L)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> service.activate(adminContext(), 2001L)).isInstanceOf(SecurityException.class);
        assertThat(repository.values.get(2001L)).isEqualTo(initial);
    }

    private static SecurityContext adminContext() {
        return new SecurityContext(
                new TenantContext(1L, "platform-default", "PLATFORM", "Default Platform Tenant", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                java.util.Set.of(), java.util.Set.of(),
                List.of(new SecurityDataScope("external-automation:account", DataScopeType.ALL, null)), "trace-test"
        );
    }

    private static ExternalAccountOwnershipChecker allowConfiguredOwner() {
        return (context, owner) -> { };
    }

    private static final class PrefixCipher implements ExternalCredentialCipher {
        @Override public String activeKeyVersion() { return "v1"; }
        @Override public String encrypt(String plaintext) { return "cipher:" + Integer.toHexString(plaintext.hashCode()); }
        @Override public String decrypt(String ciphertext, String keyVersion) { return ciphertext; }
    }

    private static final class InMemoryAccountRepository implements ExternalSiteAccountRepository {
        @Override public Optional<ExternalSiteAccount> findForUpdate(Long appId,Long tenantId,Long accountId) {return findById(appId,tenantId,accountId);}

        private final Map<Long, ExternalSiteAccount> values = new LinkedHashMap<>();
        private final java.util.List<ExternalSiteAccount> saved = new java.util.ArrayList<>();

        @Override public void save(ExternalSiteAccount account) { saved.add(account); values.put(account.accountId(), account); }
        @Override public Optional<ExternalSiteAccount> findById(Long appId, Long tenantId, Long accountId) {
            return Optional.ofNullable(values.get(accountId)).filter(account -> account.appId().equals(appId) && account.tenantId().equals(tenantId));
        }
        @Override public ExternalSiteAccountPage findPage(Long appId, Long tenantId, ExternalSiteAccountFilter filter, int offset, int limit) {
            List<ExternalSiteAccount> result = values.values().stream()
                    .filter(account -> account.appId().equals(appId) && account.tenantId().equals(tenantId))
                    .filter(account -> filter.owner() == null || filter.owner().equals(account.owner()))
                    .filter(account -> filter.siteCode() == null || filter.siteCode().equals(account.siteCode()))
                    .toList();
            return new ExternalSiteAccountPage(result, result.size());
        }
        @Override public boolean deleteById(Long appId, Long tenantId, Long accountId) {
            return values.values().removeIf(account -> account.appId().equals(appId) && account.tenantId().equals(tenantId) && account.accountId().equals(accountId));
        }
    }
}
