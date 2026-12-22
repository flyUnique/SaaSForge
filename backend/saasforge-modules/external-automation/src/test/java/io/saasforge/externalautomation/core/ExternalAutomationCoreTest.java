package io.saasforge.externalautomation.core;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExternalAutomationCoreTest {

    private static final Instant NOW = Instant.parse("2026-07-12T00:00:00Z");

    @Test
    void workerUpdatesRetainOwnerAndRecordJobExecutionSeparately() {
        ExternalSiteAccount account = ExternalSiteAccount.create(1L, 1L, 2001L, new ExternalAccountOwner("CUSTOMER", 5001L), "mock", "Account", "a***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Manager", "INTERNAL"), null, NOW).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Manager", "INTERNAL"), null, NOW);
        ExternalSiteAccount verified = account.markVerified(io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), io.saasforge.security.SecurityActor.system(), "async-job:9001", NOW.plusSeconds(1));
        assertThat(verified.owner()).isEqualTo(account.owner());
        assertThat(verified.createdById()).isEqualTo(1001L);
        assertThat(verified.updatedByType()).isEqualTo("SYSTEM");
        assertThat(verified.updatedById()).isNull();
        assertThat(verified.updatedExecutionReference()).isEqualTo("async-job:9001");
        assertThatThrownBy(() -> account.markVerified(io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), io.saasforge.security.SecurityActor.system(), null, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void replacingCredentialInvalidatesVerificationAndIncrementsVersion() {
        ExternalSiteAccount account = ExternalSiteAccount.create(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "主账号", "a***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).markVerified(io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW);

        ExternalSiteAccount replaced = account.associate(account.credentialAssociation().bind(io.saasforge.externalautomation.testsupport.TestManagedCredentials.B, 302L), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW.plusSeconds(1));

        assertThat(replaced.status()).isEqualTo(ExternalSiteAccountStatus.ACTIVE);
        assertThat(replaced.credentialAssociation().bindingGeneration()).isEqualTo(2L);
        assertThat(replaced.credentialAssociation().verifiedIdentity()).isNull();
    }

    @Test
    void siteAccountRequiresExplicitRegisteredOwner() {
        ExternalSiteAccount account = ExternalSiteAccount.create(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("SYS_USER", 1001L), "mock", "公共账号", "a***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW);

        assertThat(account.owner().ownerId()).isEqualTo(1001L);
        assertThat(account.requireActive()).isEqualTo(account);
    }

    @Test
    void challengeConsumesResponseOnlyOnce() {
        ExternalAuthChallenge challenge = ExternalAuthChallenge.create(1L, 1L, 7001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), 2001L, 9001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), ExternalAuthChallengeType.SMS, null, null, NOW.plusSeconds(300), NOW).answer("cipher-code", "v1", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.CUSTOMER, 5001L, "Owner", null), NOW.plusSeconds(1)).consume(NOW.plusSeconds(2));

        assertThat(challenge.status()).isEqualTo(ExternalAuthChallengeStatus.CONSUMED);
        assertThatThrownBy(() -> challenge.answer("another", "v1", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.CUSTOMER, 5001L, "Owner", null), NOW.plusSeconds(3)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("external auth challenge is not pending");
    }

    @Test
    void expiredChallengeCannotBeAnsweredAndDropsItsSensitiveCheckpoint() {
        ExternalAuthChallenge challenge = ExternalAuthChallenge.create(1L, 1L, 7001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), 2001L, 9001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), ExternalAuthChallengeType.SMS, "checkpoint-ciphertext", "v1", NOW.plusSeconds(300), NOW);

        ExternalAuthChallenge expired = challenge.expire(NOW.plusSeconds(301));

        assertThat(expired.status()).isEqualTo(ExternalAuthChallengeStatus.EXPIRED);
        assertThat(expired.checkpointCiphertext()).isNull();
        assertThatThrownBy(() -> expired.answer("cipher-code", "v1", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.CUSTOMER, 5001L, "Owner", null), NOW.plusSeconds(302)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("external auth challenge is not pending");
    }

    @Test
    void accountCanBeUsedBeforeExplicitVerificationUnlessReauthIsRequired() {
        ExternalSiteAccount account = ExternalSiteAccount.create(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "主账号", "a***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW);

        assertThat(account.requireActive()).isEqualTo(account);
        assertThat(account.markVerified(io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).requireActive()).isEqualTo(account.markVerified(io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW));
        assertThatThrownBy(() -> account.markReauthRequired(new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).requireActive())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("external site account is not active");
    }

    @Test
    void revokedSiteAccountCanBeActivatedManuallyWithoutChangingCredentialVersions() {
        ExternalSiteAccount account = ExternalSiteAccount.create(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "主账号", "a***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).markVerified(io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW.plusSeconds(1)).revoke(new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW.plusSeconds(2));

        ExternalSiteAccount activated = account.activate(new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW.plusSeconds(3));

        assertThat(activated.status()).isEqualTo(ExternalSiteAccountStatus.ACTIVE);
        assertThat(activated.credentialAssociation().bindingGeneration()).isEqualTo(account.credentialAssociation().bindingGeneration());
        assertThat(activated.credentialAssociation().verifiedIdentity()).isEqualTo(account.credentialAssociation().verifiedIdentity());
        assertThat(activated.updatedAt()).isEqualTo(NOW.plusSeconds(3));
    }

    @Test
    void siteAccountTransitionsRetainTheCurrentPersistedVersion() {
        ExternalSiteAccount account = ExternalSiteAccount.create(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "主账号", "a***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW);

        assertThat(account.markVerified(io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).versionNo()).isEqualTo(account.versionNo() + 1);
        assertThat(account.associate(account.credentialAssociation().bind(io.saasforge.externalautomation.testsupport.TestManagedCredentials.B, 302L), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).versionNo()).isEqualTo(account.versionNo() + 1);
        assertThat(account.markReauthRequired(new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).versionNo()).isEqualTo(account.versionNo() + 1);
        assertThat(account.revoke(new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).versionNo()).isEqualTo(account.versionNo() + 1);
        assertThat(account.revoke(new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).activate(new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).versionNo()).isEqualTo(account.versionNo() + 2);
        assertThat(account.updateMetadata("备用账号", "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, NOW).versionNo()).isEqualTo(account.versionNo() + 1);
    }
    @Test
    void authChallengeTransitionsRetainTheCurrentPersistedVersion() {
        ExternalAuthChallenge challenge = ExternalAuthChallenge.create(1L, 1L, 7001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), 2001L, 9001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), ExternalAuthChallengeType.SMS, null, null, NOW.plusSeconds(300), NOW);

        assertThat(challenge.answer("cipher-code", "v1", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.CUSTOMER, 5001L, "Owner", null), NOW).versionNo()).isZero();
        assertThat(challenge.answer("cipher-code", "v1", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.CUSTOMER, 5001L, "Owner", null), NOW).consume(NOW).versionNo()).isZero();
        assertThat(challenge.expire(NOW).versionNo()).isZero();
        assertThat(challenge.cancel(NOW).versionNo()).isZero();
    }
}
