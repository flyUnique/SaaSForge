package io.saasforge.app.credential.external;

import io.saasforge.app.credential.oauth.ManagedOAuthExecution;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.externalautomation.application.ExternalAccountVerificationJobPayload;
import io.saasforge.externalautomation.core.CredentialIdentity;
import io.saasforge.externalautomation.core.ExternalAccountOwner;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalCredentialAssociation;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import io.saasforge.externalautomation.port.ExternalSiteCredentialPolicyPort;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExternalCredentialAuthorityTest {
    private static final Instant NOW = Instant.parse("2026-11-06T08:00:00Z");
    private static final CredentialScope SCOPE = new CredentialScope(11L, 21L);
    private static final SecurityActor ACTOR = new SecurityActor(PrincipalType.SYS_USER, 51L, "Owner", "INTERNAL");
    private final ExternalSiteAccountRepository accounts = mock(ExternalSiteAccountRepository.class);
    private final CredentialRepository credentials = mock(CredentialRepository.class);
    private final CredentialBindingRepository bindings = mock(CredentialBindingRepository.class);
    private final AsyncJobRepository jobs = mock(AsyncJobRepository.class);
    private final ExternalCredentialAuthority authority = new ExternalCredentialAuthority(accounts, credentials, bindings, jobs,
            mock(ExternalSiteCredentialPolicyPort.class), mock(CurrentCredentialUser.class), (context, owner) -> { },
            mock(AppContextResolver.class), mock(IamTenantService.class), mock(ManagedOAuthExecution.class), mock(OAuthRepository.class),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test void missingCredentialCannotProduceAnIdentity() {
        when(credentials.find(SCOPE, 41L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> authority.current(account(41L, 1))).hasMessageContaining("CREDENTIAL_NOT_FOUND");
    }

    @Test void aRepositoryResultFromAnotherAppCannotBeTurnedIntoALocalIdentity() {
        when(credentials.find(SCOPE, 41L)).thenReturn(Optional.of(root(new CredentialScope(12L, 21L), 41L, 1)));
        assertThatThrownBy(() -> authority.current(account(41L, 1))).hasMessageContaining("CREDENTIAL_SCOPE_MISMATCH");
    }

    @Test void sharedRotationAndSameNumberedReplacementRemainDifferentIdentities() {
        var account = account(41L, 1);
        when(credentials.find(SCOPE, 41L)).thenReturn(Optional.of(root(SCOPE, 41L, 1)));
        var verified = account.markVerified(authority.current(account), authority.current(account), ACTOR, null, NOW);
        when(credentials.find(SCOPE, 41L)).thenReturn(Optional.of(root(SCOPE, 41L, 2)));
        assertThat(verified.credentialAssociation().isVerifiedFor(authority.current(verified))).isFalse();
        var rebound = verified.associate(verified.credentialAssociation().bind(42L, 62L), ACTOR, null, NOW);
        when(credentials.find(SCOPE, 42L)).thenReturn(Optional.of(root(SCOPE, 42L, 1)));
        assertThat(authority.current(rebound)).isEqualTo(new CredentialIdentity(42L, 1, 2));
        assertThat(rebound.credentialAssociation().isVerifiedFor(authority.current(rebound))).isFalse();
        assertThatThrownBy(() -> ExternalCredentialAuthority.requireAccepted(job(new CredentialIdentity(41L, 1, 1)), rebound, authority.current(rebound)))
                .hasMessageContaining("EXTERNAL_CREDENTIAL_IDENTITY_STALE");
    }

    @Test void oldAttemptAndCancelledOrTimedOutJobsCannotAuthorizeMaterial() {
        var expected = job(new CredentialIdentity(41L, 1, 1));
        var live = job(new CredentialIdentity(41L, 1, 1));
        live.markRunning(NOW);
        when(jobs.findById(21L, 11L, 71L)).thenReturn(Optional.of(live));
        assertThatThrownBy(() -> authority.requireCurrentExecution(expected)).hasMessageContaining("EXTERNAL_JOB_EXECUTION_CHANGED");
        live = job(new CredentialIdentity(41L, 1, 1));
        live.requestCancellation(NOW);
        when(jobs.findById(21L, 11L, 71L)).thenReturn(Optional.of(live));
        assertThatThrownBy(() -> authority.requireCurrentExecution(expected)).hasMessageContaining("EXTERNAL_JOB_EXECUTION_CHANGED");
    }

    @Test void accountLockPlanCannotSilentlyFollowAConcurrentRebinding() {
        when(accounts.findById(11L, 21L, 31L)).thenReturn(Optional.of(account(41L, 1)));
        when(credentials.findForUpdate(SCOPE, 41L)).thenReturn(Optional.of(root(SCOPE, 41L, 1)));
        when(bindings.findForUpdate(SCOPE, 61L)).thenReturn(Optional.of(mock(io.saasforge.credential.core.model.CredentialBinding.class)));
        when(accounts.findForUpdate(11L, 21L, 31L)).thenReturn(Optional.of(account(42L, 2)));
        assertThatThrownBy(() -> authority.lockAccount(11L, 21L, 31L, null)).hasMessageContaining("EXTERNAL_ACCOUNT_BINDING_CHANGED");
    }

    private static AsyncJob job(CredentialIdentity identity) {
        var job = AsyncJob.create(21L, 11L, 71L, "external-account-verify", "external-site-account", "31",
                new ExternalAccountVerificationJobPayload(31L, identity).toMap(), 3, NOW);
        job.markRunning(NOW);
        return job;
    }
    private static ExternalSiteAccount account(Long id, long generation) {
        return new ExternalSiteAccount(11L, 21L, 31L, new ExternalAccountOwner("SYS_USER", 51L), "registered-site", "account", "a***", "fingerprint",
                ExternalAuthMode.PASSWORD, "{}", new ExternalCredentialAssociation(id, 61L, generation, null),
                io.saasforge.externalautomation.core.ExternalSiteAccountStatus.ACTIVE, 1, NOW, NOW, "SYS_USER", 51L, "SYS_USER", 51L, null);
    }
    private static CredentialRecord root(CredentialScope scope, Long id, long version) {
        var actor = new MetadataMaintenanceActor(PrincipalType.SYS_USER, 51L, null);
        return new CredentialRecord(id, scope, "fixture-" + id, "Fixture", io.saasforge.credential.core.model.CredentialKind.USERNAME_PASSWORD,
                CredentialStatus.ACTIVE, version, 1, 0, null, actor, NOW, actor, NOW);
    }
}
