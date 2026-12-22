package io.saasforge.externalautomation.application;

import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.externalautomation.core.ExternalAuthChallenge;
import io.saasforge.externalautomation.core.ExternalAuthChallengeType;
import io.saasforge.externalautomation.core.ExternalAuthChallengeStatus;
import io.saasforge.externalautomation.port.ExternalAuthChallengeRepository;
import io.saasforge.externalautomation.port.ExternalCredentialCipher;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalAuthChallengeServiceTest {

    @Test
    void registeredSystemUserAnswersItsOwnedChallenge() {
        InMemoryChallengeRepository repository = new InMemoryChallengeRepository();
        AsyncJobControlService jobs = mock(AsyncJobControlService.class);
        when(jobs.isWaitingInput(1L, 1L, 9001L)).thenReturn(true);
        ExternalAuthChallengeService service = new ExternalAuthChallengeService(repository, accountFixture(repository), jobFixture(), io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), new PrefixCipher(), () -> 7001L, jobs, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC), Duration.ofMinutes(5), 3, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accountFixture(repository), Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC)));
        service.createPendingChallenge(fixtureJob(repository, new io.saasforge.externalautomation.core.ExternalAccountOwner("SYS_USER", 1001L)), 2001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(1L), ExternalAuthChallengeType.SMS, "checkpoint");
        SecurityContext user = new SecurityContext(new TenantContext(1L, "platform", "PLATFORM", "Platform", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Account Owner", "INTERNAL"),
                java.util.Set.of(), java.util.Set.of("external-automation:account:read", "external-automation:account:update"), java.util.List.of(), "trace-test");

        assertThatThrownBy(() -> service.answer(customerContext(1001L), 7001L, "123456", true))
                .isInstanceOf(ExternalAutomationAccessDeniedException.class);
        assertThat(service.answer(user, 7001L, "123456", true).status()).isEqualTo(ExternalAuthChallengeStatus.ANSWERED);
    }

    @Test
    void systemUserNeedsRbacBeforeReadingOrAnsweringItsOwnChallenge() {
        InMemoryChallengeRepository repository = new InMemoryChallengeRepository();
        AsyncJobControlService jobs = mock(AsyncJobControlService.class);
        ExternalAuthChallengeService service = new ExternalAuthChallengeService(repository, accountFixture(repository), jobFixture(), io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), new PrefixCipher(), () -> 7001L, jobs, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC), Duration.ofMinutes(5), 3, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accountFixture(repository), Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC)));
        service.createPendingChallenge(fixtureJob(repository, new io.saasforge.externalautomation.core.ExternalAccountOwner("SYS_USER", 1001L)), 2001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(1L), ExternalAuthChallengeType.SMS, "checkpoint");
        SecurityContext noPermissions = new SecurityContext(
                new TenantContext(1L, "platform", "PLATFORM", "Platform", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Owner", "INTERNAL"),
                java.util.Set.of(), java.util.Set.of(), java.util.List.of(), "trace-test");

        assertThatThrownBy(() -> service.get(noPermissions, 7001L))
                .isInstanceOf(ExternalAutomationAccessDeniedException.class);
        assertThatThrownBy(() -> service.answer(noPermissions, 7001L, "123456", true))
                .isInstanceOf(ExternalAutomationAccessDeniedException.class);
        assertThat(repository.values.get(7001L).status()).isEqualTo(ExternalAuthChallengeStatus.PENDING);
        org.mockito.Mockito.verifyNoInteractions(jobs);
    }

    @Test
    void consumesAnsweredChallengeAfterKeyRotationUsingPersistedVersions() {
        InMemoryChallengeRepository repository = new InMemoryChallengeRepository();
        AsyncJobControlService jobs = mock(AsyncJobControlService.class);
        when(jobs.isWaitingInput(1L, 1L, 9001L)).thenReturn(true);
        String firstKey = java.util.Base64.getEncoder().encodeToString(new byte[32]);
        byte[] nextBytes = new byte[32];
        java.util.Arrays.fill(nextBytes, (byte) 7);
        String nextKey = java.util.Base64.getEncoder().encodeToString(nextBytes);
        Clock clock = Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC);
        ExternalAuthChallengeService first = new ExternalAuthChallengeService(repository, accountFixture(repository), jobFixture(), io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), new io.saasforge.externalautomation.adapter.crypto.KeyringExternalCredentialCipher(
                        "first", firstKey, Map.of()), () -> 7001L, jobs, clock, Duration.ofMinutes(5), 3, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accountFixture(repository), clock));
        first.createPendingChallenge(fixtureJob(repository, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L)), 2001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(1L), ExternalAuthChallengeType.SMS, "checkpoint");
        first.answer(customerContext(5001L), 7001L, "123456", true);
        ExternalAuthChallengeService rotated = new ExternalAuthChallengeService(repository, accountFixture(repository), jobFixture(), io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), new io.saasforge.externalautomation.adapter.crypto.KeyringExternalCredentialCipher(
                        "next", nextKey, Map.of("first", firstKey)), () -> 7002L, jobs, clock, Duration.ofMinutes(5), 3, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accountFixture(repository), clock));

        ExternalAuthChallengeService.ExternalAuthResponse response = rotated.consumeAnsweredResponse(fixtureJob()).orElseThrow();

        assertThat(response.checkpoint()).isEqualTo("checkpoint");
        assertThat(response.code()).isEqualTo("123456");
        assertThat(repository.values.get(7001L).status()).isEqualTo(ExternalAuthChallengeStatus.CONSUMED);
    }

    @Test
    void customerAnswersOwnPendingChallengeOnceAndResumesWaitingJob() {
        InMemoryChallengeRepository repository = new InMemoryChallengeRepository();
        AsyncJobControlService jobControlService = mock(AsyncJobControlService.class);
        when(jobControlService.isWaitingInput(1L, 1L, 9001L)).thenReturn(true);
        ExternalAuthChallengeService service = new ExternalAuthChallengeService(repository, accountFixture(repository), jobFixture(), io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), new PrefixCipher(), () -> 7001L, jobControlService, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC), Duration.ofMinutes(5), 3, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accountFixture(repository), Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC)));
        service.createPendingChallenge(fixtureJob(repository, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L)), 2001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(1L), ExternalAuthChallengeType.SMS, "checkpoint");

        ExternalAuthChallengeView view = service.answer(customerContext(5001L), 7001L, "123456", true);

        assertThat(view.status().name()).isEqualTo("ANSWERED");
        assertThat(ExternalAuthChallengeView.class.getRecordComponents()).extracting(component -> component.getName())
                .doesNotContain("checkpointCiphertext", "responseCiphertext");
        assertThat(repository.values.get(7001L).responseCiphertext()).doesNotContain("123456");
        verify(jobControlService).resumeWaitingInput(1L, 1L, 9001L);
    }

    @Test
    void rejectsChallengeAnswerFromAnotherCustomerWithoutResumingJob() {
        InMemoryChallengeRepository repository = new InMemoryChallengeRepository();
        ExternalAuthChallenge challenge = ExternalAuthChallenge.create(1L, 1L, 7001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), 2001L, 9001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), ExternalAuthChallengeType.SMS, null, null, Instant.parse("2026-07-12T00:05:00Z"), Instant.parse("2026-07-12T00:00:00Z"));
        repository.save(challenge);
        ExternalAuthChallengeService service = new ExternalAuthChallengeService(repository, accountFixture(repository), jobFixture(), io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), new PrefixCipher(), () -> 7001L, mock(AsyncJobControlService.class), Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC), Duration.ofMinutes(5), 3, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accountFixture(repository), Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC)));

        assertThatThrownBy(() -> service.answer(customerContext(5002L), 7001L, "123456", true))
                .isInstanceOf(ExternalAutomationAccessDeniedException.class);
    }

    @Test
    void expiresAnsweredResponseBeforeItCanBeConsumed() {
        InMemoryChallengeRepository repository = new InMemoryChallengeRepository();
        AsyncJobControlService jobControlService = mock(AsyncJobControlService.class);
        Instant createdAt = Instant.parse("2026-07-12T00:00:00Z");
        ExternalAuthChallenge answered = ExternalAuthChallenge.create(1L, 1L, 7001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), 2001L, 9001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), ExternalAuthChallengeType.SMS, "cipher:checkpoint", "v1", createdAt.plusSeconds(30), createdAt).answer("cipher:response", "v1", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.CUSTOMER, 5001L, "Owner", null), createdAt.plusSeconds(1));
        repository.save(answered);
        ExternalAuthChallengeService service = new ExternalAuthChallengeService(repository, accountFixture(repository), jobFixture(), io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), new PrefixCipher(), () -> 7002L, jobControlService, Clock.fixed(createdAt.plusSeconds(31), ZoneOffset.UTC), Duration.ofMinutes(5), 3, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accountFixture(repository), Clock.fixed(createdAt.plusSeconds(31), ZoneOffset.UTC)));

        assertThat(service.consumeAnsweredResponse(fixtureJob())).isEmpty();
        assertThat(repository.values.get(7001L).status()).isEqualTo(ExternalAuthChallengeStatus.EXPIRED);
        assertThat(repository.values.get(7001L).responseCiphertext()).isNull();
        verify(jobControlService).timeoutWaitingInput(1L, 1L, 9001L, "EXTERNAL_AUTH_CHALLENGE_EXPIRED");
    }

    @Test
    void rejectsAnotherMfaRoundWhenCumulativeJobAttemptsReachLimit() {
        InMemoryChallengeRepository repository = new InMemoryChallengeRepository();
        Instant now = Instant.parse("2026-07-12T00:00:00Z");
        ExternalAuthChallenge consumed = ExternalAuthChallenge.create(1L, 1L, 7001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), 2001L, 9001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), ExternalAuthChallengeType.SMS, null, null, now.plusSeconds(60), now).answer("cipher:response", "v1", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.CUSTOMER, 5001L, "Owner", null), now.plusSeconds(1)).consume(now.plusSeconds(2));
        repository.save(consumed);
        ExternalAuthChallengeService service = new ExternalAuthChallengeService(repository, accountFixture(repository), jobFixture(), io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), new PrefixCipher(), () -> 7002L, mock(AsyncJobControlService.class), Clock.fixed(now.plusSeconds(3), ZoneOffset.UTC), Duration.ofMinutes(5), 1, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accountFixture(repository), Clock.fixed(now.plusSeconds(3), ZoneOffset.UTC)));

        assertThatThrownBy(() -> service.createPendingChallenge(fixtureJob(repository, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L)), 2001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(1L), ExternalAuthChallengeType.SMS, "checkpoint"))
                .isInstanceOf(ExternalAutomationException.class)
                .hasMessage("maximum MFA attempts reached");
    }

    @Test
    void expireDueChallengesClaimsExpiredActiveRowsAndTimeoutsWaitingJobs() {
        InMemoryChallengeRepository repository = new InMemoryChallengeRepository();
        AsyncJobControlService jobControlService = mock(AsyncJobControlService.class);
        Instant now = Instant.parse("2026-07-12T00:00:00Z");
        repository.save(ExternalAuthChallenge.create(1L, 1L, 7001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), 2001L, 9001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), ExternalAuthChallengeType.SMS, null, null, now.minusSeconds(1), now.minusSeconds(60)));
        repository.save(ExternalAuthChallenge.create(1L, 1L, 7002L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), 2001L, 9002L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), ExternalAuthChallengeType.SMS, null, null, now.plusSeconds(60), now));
        repository.save(ExternalAuthChallenge.create(12L, 1L, 7004L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), 2004L, 9004L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), ExternalAuthChallengeType.SMS, null, null, now.minusSeconds(1), now.minusSeconds(60)));
        repository.save(ExternalAuthChallenge.create(2L, 2L, 7005L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), 2005L, 9005L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), ExternalAuthChallengeType.SMS, "cipher:checkpoint", "v1", now.minusSeconds(1), now.minusSeconds(60))
                .answer("cipher:response", "v1", customerContext(5001L).actor(), now.minusSeconds(30)));
        ExternalAuthChallengeService service = new ExternalAuthChallengeService(repository, accountFixture(repository), jobFixture(), io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), new PrefixCipher(), () -> 7003L, jobControlService, Clock.fixed(now, ZoneOffset.UTC), Duration.ofMinutes(5), 3, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accountFixture(repository), Clock.fixed(now, ZoneOffset.UTC)));

        io.saasforge.asynctask.port.AsyncJobReconciliationContributor reconciler =
                new io.saasforge.externalautomation.autoconfigure.ExternalAutomationRuntimeAutoConfiguration()
                        .externalAuthChallengeExpiryReconciliationContributor(service);
        reconciler.reconcile(10);
        assertThat(repository.values.get(7001L).status()).isEqualTo(ExternalAuthChallengeStatus.EXPIRED);
        assertThat(repository.values.get(7001L).checkpointCiphertext()).isNull();
        assertThat(repository.values.get(7002L).status()).isEqualTo(ExternalAuthChallengeStatus.PENDING);
        verify(jobControlService).timeoutWaitingInput(1L, 1L, 9001L, "EXTERNAL_AUTH_CHALLENGE_EXPIRED");
        verify(jobControlService).timeoutWaitingInput(1L, 12L, 9004L, "EXTERNAL_AUTH_CHALLENGE_EXPIRED");
        verify(jobControlService).timeoutWaitingInput(2L, 2L, 9005L, "EXTERNAL_AUTH_CHALLENGE_EXPIRED");
        assertThat(repository.values.get(7005L).status()).isEqualTo(ExternalAuthChallengeStatus.EXPIRED);
        assertThat(repository.values.get(7005L).checkpointCiphertext()).isNull();
        assertThat(repository.values.get(7005L).responseCiphertext()).isNull();
        assertThat(service.expireDueChallenges(10)).isZero();
    }

    @Test
    void sameTenantAndOwnerFromAnotherAppCannotReadOrAnswerChallenge() {
        var repository = new InMemoryChallengeRepository();
        var control = mock(AsyncJobControlService.class);
        var cipher = org.mockito.Mockito.spy(new PrefixCipher());
        var service = new ExternalAuthChallengeService(repository, accountFixture(repository), jobFixture(), io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), cipher, () -> 7001L, control, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC), Duration.ofMinutes(5), 3, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accountFixture(repository), Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC)));
        service.createPendingChallenge(fixtureJob(), 2001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(1L), ExternalAuthChallengeType.SMS, "checkpoint");
        org.mockito.Mockito.clearInvocations(cipher);
        var original = customerContext(5001L);
        var wrongApp = new SecurityContext(original.tenantContext(),
                new io.saasforge.security.AppContext(12L, "app-twelve", "App Twelve", 0L),
                original.actor(), java.util.Set.of(), java.util.Set.of(), java.util.List.of(), "scope-test");
        assertThatThrownBy(() -> service.get(wrongApp, 7001L)).isInstanceOf(ExternalAutomationException.class);
        assertThatThrownBy(() -> service.answer(wrongApp, 7001L, "123456", true)).isInstanceOf(ExternalAutomationException.class);
        org.mockito.Mockito.verifyNoInteractions(cipher, control);
    }

    @Test
    void challengeCreationRequiresPersistedAccountAndAcceptedCredentialVersionBeforeEncryption() {
        var repository = new InMemoryChallengeRepository();
        var accounts = accountFixture(repository);
        var jobs = jobFixture();
        var cipher = mock(ExternalCredentialCipher.class);
        var service = new ExternalAuthChallengeService(repository, accounts, jobs, io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), cipher, () -> 7001L, mock(AsyncJobControlService.class), Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC), Duration.ofMinutes(5), 3, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accounts, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC)));
        assertThatThrownBy(() -> service.createPendingChallenge(fixtureJob(), 2002L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(1L), ExternalAuthChallengeType.SMS, "checkpoint"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.createPendingChallenge(fixtureJob(), 2001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(2L), ExternalAuthChallengeType.SMS, "checkpoint"))
                .isInstanceOf(IllegalArgumentException.class);
        when(accounts.findById(1L, 1L, 2001L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.createPendingChallenge(fixtureJob(), 2001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(1L), ExternalAuthChallengeType.SMS, "checkpoint"))
                .isInstanceOf(ExternalAutomationException.class);
        when(jobs.findById(1L, 1L, 9001L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.createPendingChallenge(fixtureJob(), 2001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(1L), ExternalAuthChallengeType.SMS, "checkpoint"))
                .isInstanceOf(ExternalAutomationException.class);
        org.mockito.Mockito.verifyNoInteractions(cipher);
        assertThat(repository.values).isEmpty();
    }

    @Test
    void deletedLiveLinksPreventAnswerAndDecryptionButDoNotPreventExpiry() {
        var repository = new InMemoryChallengeRepository();
        var accounts = accountFixture(repository);
        var jobs = jobFixture();
        var cipher = org.mockito.Mockito.spy(new PrefixCipher());
        var control = mock(AsyncJobControlService.class);
        Instant now = Instant.parse("2026-07-12T00:00:00Z");
        var service = new ExternalAuthChallengeService(repository, accounts, jobs, io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), cipher, () -> 7001L, control, Clock.fixed(now, ZoneOffset.UTC), Duration.ofMinutes(5), 3, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accounts, Clock.fixed(now, ZoneOffset.UTC)));
        repository.save(ExternalAuthChallenge.create(1L, 1L, 7001L, repository.fixtureOwner, 2001L, 9001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), ExternalAuthChallengeType.SMS, "checkpoint", "v1", now.plusSeconds(60), now)
                .answer("response", "v1", customerContext(5001L).actor(), now));
        when(accounts.findById(1L, 1L, 2001L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.consumeAnsweredResponse(fixtureJob())).isInstanceOf(ExternalAutomationException.class);
        assertThatThrownBy(() -> service.answer(customerContext(5001L), 7001L, "code", true)).isInstanceOf(ExternalAutomationException.class);
        org.mockito.Mockito.verifyNoInteractions(cipher, control);
        var expiry = new ExternalAuthChallengeService(repository, accounts, jobs, io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), cipher, () -> 7002L, control, Clock.fixed(now.plusSeconds(61), ZoneOffset.UTC), Duration.ofMinutes(5), 3, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accounts, Clock.fixed(now.plusSeconds(61), ZoneOffset.UTC)));
        org.mockito.Mockito.doThrow(new io.saasforge.asynctask.core.AsyncJobNotFoundException(9001L))
                .when(control).timeoutWaitingInput(1L, 1L, 9001L, "EXTERNAL_AUTH_CHALLENGE_EXPIRED");
        assertThat(expiry.expireDueChallenges(10)).isEqualTo(1);
        assertThat(repository.values.get(7001L).checkpointCiphertext()).isNull();
        assertThat(repository.values.get(7001L).responseCiphertext()).isNull();
    }

    @Test
    void aStaleWorkerAttemptCannotConsumeOrDecryptTheCurrentMfaResponse() {
        var repository = new InMemoryChallengeRepository(); var accounts = accountFixture(repository); var jobs = jobFixture();
        var stale = fixtureJob(); var current = fixtureJob(); current.markRunning(Instant.parse("2026-07-12T00:00:01Z"));
        when(jobs.findById(1L,1L,9001L)).thenReturn(Optional.of(current));
        var cipher = mock(ExternalCredentialCipher.class); var clock = Clock.fixed(Instant.parse("2026-07-12T00:00:02Z"),ZoneOffset.UTC);
        repository.save(ExternalAuthChallenge.create(1L,1L,7001L,repository.fixtureOwner,2001L,9001L,
                io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(),ExternalAuthChallengeType.SMS,
                "checkpoint","v1",clock.instant().plusSeconds(60),clock.instant()).answer("encrypted-response","v1",customerContext(5001L).actor(),clock.instant()));
        var service = new ExternalAuthChallengeService(repository,accounts,jobs,io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(),cipher,
                ()->7002L,mock(AsyncJobControlService.class),clock,Duration.ofMinutes(5),3,new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accounts,clock));
        assertThatThrownBy(()->service.consumeAnsweredResponse(stale)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("attempt");
        org.mockito.Mockito.verifyNoInteractions(cipher);
        assertThat(repository.values.get(7001L).status()).isEqualTo(ExternalAuthChallengeStatus.ANSWERED);
    }

    @Test
    void expiryLocksTheActualJobBeforeMutatingItsChallenge() {
        var repository = new InMemoryChallengeRepository();
        var accounts = accountFixture(repository);
        var jobs = jobFixture();
        var events = new java.util.ArrayList<String>();
        Instant created = Instant.parse("2026-07-12T00:00:00Z");
        repository.save(ExternalAuthChallenge.create(1L,1L,7001L,repository.fixtureOwner,2001L,9001L,
                io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(),ExternalAuthChallengeType.SMS,
                "checkpoint","v1",created.plusSeconds(30),created));
        repository.beforeSave = () -> events.add("challenge");
        repository.beforeClaim = () -> events.add("reverse-claim");
        when(jobs.findByIdForUpdate(1L,1L,9001L)).thenAnswer(call -> { events.add("job"); return Optional.of(fixtureJob()); });
        var clock = Clock.fixed(created.plusSeconds(31),ZoneOffset.UTC);
        var service = new ExternalAuthChallengeService(repository,accounts,jobs,io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(),
                new PrefixCipher(),()->7002L,mock(AsyncJobControlService.class),clock,Duration.ofMinutes(5),3,
                new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accounts,clock));
        assertThat(service.expireDueChallenges(10)).isOne();
        assertThat(events).containsExactly("job","challenge");
        assertThat(repository.values.get(7001L).checkpointCiphertext()).isNull();
    }

    private static io.saasforge.asynctask.core.AsyncJob fixtureJob(InMemoryChallengeRepository repository,
            io.saasforge.externalautomation.core.ExternalAccountOwner owner) {
        repository.fixtureOwner = owner;
        return fixtureJob();
    }

    private static io.saasforge.asynctask.core.AsyncJob fixtureJob() {
        var job = io.saasforge.asynctask.core.AsyncJob.create(1L, 1L, 9001L,
                ExternalSiteAccountService.VERIFY_JOB_TYPE, "external-site-account", "2001",
                new ExternalAccountVerificationJobPayload(2001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(1L)).toMap(), 3,
                Instant.parse("2026-07-12T00:00:00Z"));
        job.markRunning(Instant.parse("2026-07-12T00:00:00Z"));
        return job;
    }

    private static io.saasforge.asynctask.port.AsyncJobRepository jobFixture() {
        var jobs = mock(io.saasforge.asynctask.port.AsyncJobRepository.class);
        when(jobs.findById(1L, 1L, 9001L)).thenAnswer(invocation -> Optional.of(fixtureJob()));
        return jobs;
    }

    private static io.saasforge.externalautomation.port.ExternalSiteAccountRepository accountFixture(InMemoryChallengeRepository repository) {
        var accounts = mock(io.saasforge.externalautomation.port.ExternalSiteAccountRepository.class);
        when(accounts.findById(1L, 1L, 2001L)).thenAnswer(invocation -> {
            var account = mock(io.saasforge.externalautomation.core.ExternalSiteAccount.class);
            when(account.appId()).thenReturn(1L);
            when(account.tenantId()).thenReturn(1L);
            when(account.credentialAssociation()).thenReturn(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null));
            when(account.owner()).thenReturn(repository.fixtureOwner);
            when(account.status()).thenReturn(io.saasforge.externalautomation.core.ExternalSiteAccountStatus.ACTIVE);
            return Optional.of(account);
        });
        return accounts;
    }

    private static SecurityContext customerContext(Long customerId) {
        return new SecurityContext(
                new TenantContext(1L, "platform-default", "PLATFORM", "Default Platform Tenant", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, customerId, "Customer", null),
                java.util.Set.of(), java.util.Set.of(), java.util.List.of(), "trace-test"
        );
    }

    private static final class PrefixCipher implements ExternalCredentialCipher {
        @Override public String activeKeyVersion() { return "v1"; }
        @Override public String encrypt(String plaintext) { return "cipher:" + Integer.toHexString(plaintext.hashCode()); }
        @Override public String decrypt(String ciphertext, String keyVersion) { return ciphertext; }
    }

    private static final class InMemoryChallengeRepository implements ExternalAuthChallengeRepository {
        @Override public Optional<ExternalAuthChallenge> findByIdForUpdate(Long app,Long tenant,Long id) {return findById(app,tenant,id);}
        private io.saasforge.externalautomation.core.ExternalAccountOwner fixtureOwner = new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L);
        private final Map<Long, ExternalAuthChallenge> values = new LinkedHashMap<>();
        private Runnable beforeSave = () -> { };
        private Runnable beforeClaim = () -> { };
        @Override public void save(ExternalAuthChallenge challenge) { beforeSave.run(); values.put(challenge.challengeId(), challenge); }
        @Override public Optional<ExternalAuthChallenge> findById(Long sourceAppId, Long tenantId, Long challengeId) {
            return Optional.ofNullable(values.get(challengeId)).filter(value -> value.sourceAppId().equals(sourceAppId) && value.tenantId().equals(tenantId));
        }
        @Override public Optional<ExternalAuthChallenge> findActiveByJobId(Long sourceAppId, Long tenantId, Long jobId) {
            return values.values().stream().filter(value -> value.sourceAppId().equals(sourceAppId) && value.tenantId().equals(tenantId) && value.jobId().equals(jobId))
                    .filter(value -> value.status().name().equals("PENDING") || value.status().name().equals("ANSWERED")).findFirst();
        }
        @Override public int countAttemptsByJobId(Long sourceAppId, Long tenantId, Long jobId) {
            return values.values().stream().filter(value -> value.sourceAppId().equals(sourceAppId) && value.tenantId().equals(tenantId) && value.jobId().equals(jobId))
                    .mapToInt(ExternalAuthChallenge::attemptCount).sum();
        }
        @Override
        public List<ExternalAuthChallenge> claimExpiredActive(Instant now, int limit) {
            beforeClaim.run();
            if (limit < 1) {
                return List.of();
            }
            List<ExternalAuthChallenge> claimed = new ArrayList<>();
            for (ExternalAuthChallenge candidate : values.values().stream()
                    .filter(value -> value.status() == ExternalAuthChallengeStatus.PENDING
                            || value.status() == ExternalAuthChallengeStatus.ANSWERED)
                    .filter(value -> !value.expiresAt().isAfter(now))
                    .sorted(Comparator.comparing(ExternalAuthChallenge::expiresAt)
                            .thenComparing(ExternalAuthChallenge::challengeId))
                    .toList()) {
                if (claimed.size() >= limit) {
                    break;
                }
                ExternalAuthChallenge expired = candidate.expire(now);
                values.put(expired.challengeId(), expired);
                claimed.add(expired);
            }
            return List.copyOf(claimed);
        }

        @Override
        public List<ExternalAuthChallenge> findExpiredActive(Instant now, int limit) {
            return values.values().stream().filter(value -> value.status()==ExternalAuthChallengeStatus.PENDING || value.status()==ExternalAuthChallengeStatus.ANSWERED).filter(value -> value.isExpiredAt(now)).limit(limit).toList();
        }
    }
}
