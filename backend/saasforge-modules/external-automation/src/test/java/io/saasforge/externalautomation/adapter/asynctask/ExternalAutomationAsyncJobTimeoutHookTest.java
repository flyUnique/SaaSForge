package io.saasforge.externalautomation.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.externalautomation.application.ExternalAuthChallengeService;
import io.saasforge.externalautomation.core.ExternalAuthChallenge;
import io.saasforge.externalautomation.core.ExternalAuthChallengeStatus;
import io.saasforge.externalautomation.core.ExternalAuthChallengeType;
import io.saasforge.externalautomation.port.ExternalAuthChallengeRepository;
import io.saasforge.externalautomation.port.ExternalCredentialCipher;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class ExternalAutomationAsyncJobTimeoutHookTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-09-03T08:00:00Z"), ZoneOffset.UTC);

    @Test
    void expiresActiveChallengeWhenExternalAutomationJobTimesOut() {
        InMemoryChallengeRepository repository = new InMemoryChallengeRepository();
        AsyncJobControlService jobControlService = mock(AsyncJobControlService.class);
        ExternalAuthChallengeService challengeService = new ExternalAuthChallengeService(repository, mock(io.saasforge.externalautomation.port.ExternalSiteAccountRepository.class), mock(io.saasforge.asynctask.port.AsyncJobRepository.class), io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), new PassThroughCipher(), () -> 7002L, jobControlService, clock, Duration.ofMinutes(5), 3, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(mock(io.saasforge.externalautomation.port.ExternalSiteAccountRepository.class), clock));
        repository.save(ExternalAuthChallenge.create(1L, 1L, 7001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), 2001L, 9001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), ExternalAuthChallengeType.SMS, "cipher:checkpoint", "v1", clock.instant().plusSeconds(60), clock.instant()));
        ExternalAutomationAsyncJobTimeoutHook hook = new ExternalAutomationAsyncJobTimeoutHook(challengeService);

        hook.onFailed(timedOutJob(ExternalAccountVerifyJobHandler.JOB_TYPE));

        assertThat(repository.values.get(7001L).status()).isEqualTo(ExternalAuthChallengeStatus.EXPIRED);
        assertThat(repository.values.get(7001L).checkpointCiphertext()).isNull();
        verifyNoInteractions(jobControlService);
    }

    @Test
    void ignoresSucceededExternalAutomationJobAndUnrelatedTimedOutJob() {
        InMemoryChallengeRepository repository = new InMemoryChallengeRepository();
        ExternalAuthChallengeService challengeService = new ExternalAuthChallengeService(repository, mock(io.saasforge.externalautomation.port.ExternalSiteAccountRepository.class), mock(io.saasforge.asynctask.port.AsyncJobRepository.class), io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker.matchingActor(), new PassThroughCipher(), () -> 7003L, mock(AsyncJobControlService.class), clock, Duration.ofMinutes(5), 3, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(mock(io.saasforge.externalautomation.port.ExternalSiteAccountRepository.class), clock));
        repository.save(ExternalAuthChallenge.create(1L, 1L, 7001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), 2001L, 9001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), ExternalAuthChallengeType.SMS, null, null, clock.instant().plusSeconds(60), clock.instant()));
        ExternalAutomationAsyncJobTimeoutHook hook = new ExternalAutomationAsyncJobTimeoutHook(challengeService);

        hook.onFailed(job(ExternalAccountVerifyJobHandler.JOB_TYPE, AsyncJobStatus.SUCCEEDED));
        hook.onFailed(job("other-job", AsyncJobStatus.TIMEOUT));

        assertThat(repository.values.get(7001L).status()).isEqualTo(ExternalAuthChallengeStatus.PENDING);
    }

    private AsyncJob timedOutJob(String jobType) {
        return job(jobType, AsyncJobStatus.TIMEOUT);
    }

    private AsyncJob job(String jobType, AsyncJobStatus status) {
        return AsyncJob.rehydrate(
                1L,
                1L,
                9001L,
                AsyncJobRequester.system(),
                jobType,
                "external_site_account",
                "2001",
                Map.of(),
                1,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                clock.instant().plusSeconds(60),
                "trace-timeout",
                clock.instant(),
                List.of(),
                status,
                1,
                0,
                "",
                Map.of(),
                status == AsyncJobStatus.TIMEOUT ? "ASYNC_INPUT_TIMEOUT" : null,
                clock.instant(),
                clock.instant(),
                clock.instant(),
                clock.instant(),
                0L
        );
    }

    private static final class PassThroughCipher implements ExternalCredentialCipher {
        @Override public String activeKeyVersion() { return "v1"; }
        @Override
        public String encrypt(String plaintext) {
            return plaintext;
        }

        @Override
        public String decrypt(String ciphertext, String keyVersion) {
            return ciphertext;
        }
    }

    private static final class InMemoryChallengeRepository implements ExternalAuthChallengeRepository {
        @Override public Optional<ExternalAuthChallenge> findByIdForUpdate(Long app,Long tenant,Long id) {return findById(app,tenant,id);}

        private final Map<Long, ExternalAuthChallenge> values = new LinkedHashMap<>();

        @Override
        public void save(ExternalAuthChallenge challenge) {
            values.put(challenge.challengeId(), challenge);
        }

        @Override
        public Optional<ExternalAuthChallenge> findById(Long sourceAppId, Long tenantId, Long challengeId) {
            return Optional.ofNullable(values.get(challengeId))
                    .filter(value -> value.sourceAppId().equals(sourceAppId) && value.tenantId().equals(tenantId));
        }

        @Override
        public Optional<ExternalAuthChallenge> findActiveByJobId(Long sourceAppId, Long tenantId, Long jobId) {
            return values.values().stream()
                    .filter(value -> value.sourceAppId().equals(sourceAppId) && value.tenantId().equals(tenantId))
                    .filter(value -> value.jobId().equals(jobId))
                    .filter(value -> value.status() == ExternalAuthChallengeStatus.PENDING
                            || value.status() == ExternalAuthChallengeStatus.ANSWERED)
                    .findFirst();
        }

        @Override
        public int countAttemptsByJobId(Long sourceAppId, Long tenantId, Long jobId) {
            throw new AssertionError("countAttemptsByJobId is outside this fixture's exercised contract");
        }

        @Override
        public List<ExternalAuthChallenge> findExpiredActive(Instant now, int limit) {
            throw new AssertionError("findExpiredActive is outside this fixture's exercised contract");
        }

        @Override
        public List<ExternalAuthChallenge> claimExpiredActive(Instant now, int limit) {
            throw new AssertionError("claimExpiredActive is outside this fixture's exercised contract");
        }
    }
}
