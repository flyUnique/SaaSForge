package io.saasforge.externalautomation.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.externalautomation.application.ExternalAuthChallengeService;
import io.saasforge.externalautomation.application.ExternalAuthChallengeView;
import io.saasforge.externalautomation.core.ExternalAuthChallengeStatus;
import io.saasforge.externalautomation.core.ExternalAuthChallengeType;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.core.ExternalSiteAccountStatus;
import io.saasforge.externalautomation.port.ExternalAccountLockRegistry;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionOutcome;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionResult;
import io.saasforge.externalautomation.application.ExternalAutomationInvocationOrchestrator;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationOutcome;
import io.saasforge.externalautomation.port.ExternalAutomationCredentialLeaseCodec;
import io.saasforge.externalautomation.port.ExternalAutomationManualReviewQueue;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionRequest;
import io.saasforge.externalautomation.port.ExternalCredentialCipher;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalAccountVerifyJobHandlerTest {

    @Test
    void verificationHandlerSuspendsJobAndCreatesChallengeForMfaOutcome() {
        ExternalSiteAccountRepository accountRepository = mock(ExternalSiteAccountRepository.class);
        ExternalAutomationInvocationOrchestrator orchestrator = mock(ExternalAutomationInvocationOrchestrator.class);
        ExternalAuthChallengeService challengeService = mock(ExternalAuthChallengeService.class);
        ExternalAccountLockRegistry lockRegistry = mock(ExternalAccountLockRegistry.class);
        ExternalAutomationManualReviewQueue manualReviewQueue = mock(ExternalAutomationManualReviewQueue.class);
        when(lockRegistry.tryLock(2001L)).thenReturn(true);
        when(accountRepository.findById(1L, 1L, 2001L)).thenReturn(Optional.of(account()));
        when(orchestrator.invoke(any(), any())).thenReturn(new ExternalAutomationInvocationOutcome.Completed(io.saasforge.externalautomation.testsupport.TestManagedCredentials.echo(ExternalAutomationExecutionResult.mfaRequired("checkpoint"))));
        when(challengeService.createPendingChallenge(any(AsyncJob.class), eq(2001L), eq(io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity()), eq(ExternalAuthChallengeType.SMS), eq("checkpoint")))
                .thenReturn(challengeView());
        ExternalCredentialCipher cipher = new PrefixCipher();
        ExternalAccountVerifyJobHandler handler = new ExternalAccountVerifyJobHandler(accountRepository, orchestrator, challengeService, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accountRepository, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC)), plaintext -> "opaque-encrypted-lease", new tools.jackson.databind.json.JsonMapper(), manualReviewQueue, lockRegistry, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC), 65_536);

        AsyncJobResult result = handler.handle(job());

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.WAITING_INPUT);
        assertThat(result.resultPayload()).containsEntry("challengeId", "7001").doesNotContainKey("credential");
        ArgumentCaptor<ExternalAutomationExecutionRequest> requestCaptor = ArgumentCaptor.forClass(ExternalAutomationExecutionRequest.class);
        verify(orchestrator).invoke(any(), requestCaptor.capture());
        assertThat(requestCaptor.getValue().credentialBinding().credentialLease()).isEqualTo("opaque-encrypted-lease");
        verify(challengeService).createPendingChallenge(any(AsyncJob.class), eq(2001L), eq(io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity()), eq(ExternalAuthChallengeType.SMS), eq("checkpoint"));
        verify(lockRegistry).unlock(2001L);
    }

    @Test
    void verificationHandlerReturnsSafePayloadForAuthenticationFailure() {
        ExternalSiteAccountRepository accountRepository = mock(ExternalSiteAccountRepository.class);
        ExternalAutomationInvocationOrchestrator orchestrator = mock(ExternalAutomationInvocationOrchestrator.class);
        ExternalAuthChallengeService challengeService = mock(ExternalAuthChallengeService.class);
        ExternalAccountLockRegistry lockRegistry = mock(ExternalAccountLockRegistry.class);
        ExternalAutomationManualReviewQueue manualReviewQueue = mock(ExternalAutomationManualReviewQueue.class);
        when(lockRegistry.tryLock(2001L)).thenReturn(true);
        when(accountRepository.findById(1L, 1L, 2001L)).thenReturn(Optional.of(account()));
        when(orchestrator.invoke(any(), any())).thenReturn(new ExternalAutomationInvocationOutcome.Completed(
                new ExternalAutomationExecutionResult(ExternalAutomationExecutionOutcome.AUTHENTICATION_FAILED, "HK CR authentication failed", "hk-cr", "account.verify", "v1", null, Map.of(), List.of(), List.of(), null, "HK_CR_AUTHENTICATION_FAILED", io.saasforge.externalautomation.core.CredentialIdentityClaim.from(2001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity()))
        ));
        ExternalAccountVerifyJobHandler handler = new ExternalAccountVerifyJobHandler(accountRepository, orchestrator, challengeService, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accountRepository, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC)), plaintext -> "opaque-encrypted-lease", new tools.jackson.databind.json.JsonMapper(), manualReviewQueue, lockRegistry, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC), 65_536);

        AsyncJobResult result = handler.handle(job());

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("EXTERNAL_AUTHENTICATION_FAILED");
        assertThat(result.resultPayload())
                .containsEntry("outcome", ExternalAutomationExecutionOutcome.AUTHENTICATION_FAILED.name())
                .containsEntry("summary", "HK CR authentication failed")
                .containsEntry("message", "HK_CR_AUTHENTICATION_FAILED")
                .containsEntry("externalSiteAccountId", "2001")
                .containsEntry("accountStatus", ExternalSiteAccountStatus.REAUTH_REQUIRED.name());
        ArgumentCaptor<ExternalSiteAccount> accountCaptor = ArgumentCaptor.forClass(ExternalSiteAccount.class);
        verify(accountRepository).save(accountCaptor.capture());
        assertThat(accountCaptor.getValue().status()).isEqualTo(ExternalSiteAccountStatus.REAUTH_REQUIRED);
        verify(lockRegistry).unlock(2001L);
    }

    private static AsyncJob job() {
        return AsyncJob.create(1L, 1L, 9001L, ExternalAccountVerifyJobHandler.JOB_TYPE, "external-site-account", "2001", Map.of("acceptanceVersion", 3, "externalSiteAccountId", "2001", "credentialId", "41", "materialVersion", "1", "accountBindingGeneration", "1"), 3, null, AsyncJobTriggerMode.SCHEDULED, 0, null, "trace", Instant.parse("2026-07-12T00:00:00Z"));
    }

    private static ExternalSiteAccount account() {
        return ExternalSiteAccount.create(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "主账号", "a***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z"));
    }

    private static ExternalAuthChallengeView challengeView() {
        return new ExternalAuthChallengeView(7001L, 2001L, 9001L, ExternalAuthChallengeType.SMS, ExternalAuthChallengeStatus.PENDING,
                Instant.parse("2026-07-12T00:05:00Z"), 0, Instant.parse("2026-07-12T00:00:00Z"), Instant.parse("2026-07-12T00:00:00Z"));
    }

    private static final class PrefixCipher implements ExternalCredentialCipher {
        @Override public String activeKeyVersion() { return "v1"; }
        @Override public String encrypt(String plaintext) { return "cipher:" + plaintext; }
        @Override public String decrypt(String ciphertext, String keyVersion) { return ciphertext.replaceFirst("^cipher:", ""); }
    }
}
