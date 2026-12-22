package io.saasforge.externalautomation.adapter.asynctask;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.externalautomation.application.ExternalAuthChallengeService;
import io.saasforge.externalautomation.core.ExternalAccountOwner;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.core.ExternalSiteAccountStatus;
import io.saasforge.externalautomation.port.ExternalAccountLockRegistry;
import io.saasforge.externalautomation.port.ExternalAutomationCredentialLease;
import io.saasforge.externalautomation.port.ExternalAutomationCredentialLeaseCodec;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionOutcome;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionRequest;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionResult;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationOutcome;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationPort;
import io.saasforge.externalautomation.port.ExternalAutomationManualReviewQueue;
import io.saasforge.externalautomation.port.ExternalCredentialCipher;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ExternalAutomationJobPayloadContractTest {

    private static final Instant NOW = Instant.parse("2026-07-12T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ExternalSiteAccountRepository accounts = mock(ExternalSiteAccountRepository.class);
    private final ExternalAutomationInvocationPort invocations = mock(ExternalAutomationInvocationPort.class);
    private final ExternalAuthChallengeService challenges = mock(ExternalAuthChallengeService.class);
    private final ExternalAutomationManualReviewQueue manualReview = mock(ExternalAutomationManualReviewQueue.class);
    private final ExternalAccountLockRegistry locks = mock(ExternalAccountLockRegistry.class);
    private final io.saasforge.externalautomation.testsupport.TestManagedCredentials credentials = new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accounts, CLOCK);
    private final ExternalCredentialCipher cipher = mock(ExternalCredentialCipher.class);
    private final ExternalAutomationCredentialLeaseCodec leases = mock(ExternalAutomationCredentialLeaseCodec.class);

    @ParameterizedTest
    @MethodSource("invalidVerificationPayloads")
    void verificationHandlerRejectsMalformedPayloadBeforeAnySideEffect(Map<String, Object> payload) {
        readyAccount();

        assertThatThrownBy(() -> verificationHandler().handle(verifyJob(payload, "external-site-account", "2001")))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(accounts, invocations, challenges, manualReview, locks, cipher, leases);
    }

    @ParameterizedTest
    @MethodSource("invalidVerificationPayloads")
    void verificationResultRejectsTheSameMalformedPayloadBeforeWritingAccount(Map<String, Object> payload) {
        readyAccount();

        assertThatThrownBy(() -> verificationProcessor().process(
                verifyJob(payload, "external-site-account", "2001"), verified()))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(accounts, challenges, manualReview);
    }

    @ParameterizedTest
    @MethodSource("invalidCollectionPayloads")
    void collectionHandlerRejectsMalformedPayloadBeforeAnySideEffect(Map<String, Object> payload) {
        readyAccount();

        assertThatThrownBy(() -> collectionHandler().handle(collectionJob(payload)))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(accounts, invocations, locks, cipher, leases);
    }

    @ParameterizedTest
    @MethodSource("invalidCollectionPayloads")
    void collectionResultRejectsTheSameMalformedPayload(Map<String, Object> payload) {
        assertThatThrownBy(() -> new ExternalCollectionJobResultProcessor(org.mockito.Mockito.mock(io.saasforge.externalautomation.port.ExternalAccountCredentialPort.class)).process(collectionJob(payload), verified()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void wrongAppAccountIsRejectedBeforeCredentialsOrExternalInvocation() {
        readyAccount();
        var wrongApp = org.mockito.Mockito.spy(account(1L));
        when(wrongApp.appId()).thenReturn(12L);
        when(accounts.findById(1L, 1L, 2001L)).thenReturn(Optional.of(wrongApp));
        assertThatThrownBy(() -> verificationHandler().handle(verifyJob(verifyPayload(), "external-site-account", "2001")))
                .isInstanceOf(io.saasforge.externalautomation.application.ExternalAutomationException.class);
        verifyNoInteractions(cipher, leases, invocations, challenges);
    }

    @Test
    void verificationRequiresItsRealBusinessReferenceBeforeExecutionAndWriteback() {
        readyAccount();
        for (AsyncJob job : List.of(
                verifyJob(verifyPayload(), "arbitrary-object", "2001"),
                verifyJob(verifyPayload(), "external-site-account", "2002"),
                verifyJob(verifyPayload(), "external-site-account", "02001"))) {
            assertThatThrownBy(() -> verificationHandler().handle(job)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> verificationProcessor().process(job, verified())).isInstanceOf(IllegalArgumentException.class);
        }
        verifyNoInteractions(accounts, invocations, challenges, manualReview, locks, cipher, leases);
    }

    @Test
    void delayedVerificationCannotVerifyAReplacementCredentialVersion() {
        when(accounts.findById(1L, 1L, 2001L)).thenReturn(Optional.of(account(1L)));
        credentials.rotate(41L, "{}");

        var result = verificationProcessor().process(verifyJob(verifyPayload(), "external-site-account", "2001"), verified());

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.errorMessage()).isEqualTo("EXTERNAL_CREDENTIAL_VERSION_SUPERSEDED");
        verify(accounts).findById(1L, 1L, 2001L);
        org.mockito.Mockito.verify(accounts, org.mockito.Mockito.never()).save(any());
        verifyNoInteractions(challenges, manualReview);
    }

    @Test
    void delayedVerificationCannotMarkADisabledSharedCredentialVerified() {
        readyAccount();
        credentials.disable(41L);
        var result = verificationProcessor().process(verifyJob(verifyPayload(), "external-site-account", "2001"), verified());
        assertThat(result.errorMessage()).isEqualTo("EXTERNAL_CREDENTIAL_UNAVAILABLE");
        org.mockito.Mockito.verify(accounts, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void credentialFreeCollectionKeepsItsIndependentBusinessReferenceAndNoAccountAccess() {
        var publicResult = new ExternalAutomationExecutionResult(ExternalAutomationExecutionOutcome.SUCCEEDED, "public", "mock", "catalog.lookup", "v1", null, Map.of(), List.of(), List.of(), null, null, null);
        when(invocations.invoke(any(), any())).thenReturn(new ExternalAutomationInvocationOutcome.Completed(publicResult));

        var result = collectionHandler().handle(collectionJob(collectionPayload()));

        assertThat(result.succeeded()).isTrue();
        var request = ArgumentCaptor.forClass(ExternalAutomationExecutionRequest.class);
        verify(invocations).invoke(any(), request.capture());
        assertThat(request.getValue().credentialBinding()).isNull();
        verifyNoInteractions(accounts, locks, cipher, leases);
    }

    @Test
    void answeredMfaContinuesWithTheCurrentCredentialAndEncryptedCheckpoint() {
        readyAccount();
        when(challenges.consumeAnsweredResponse(any(AsyncJob.class)))
                .thenReturn(Optional.of(new ExternalAuthChallengeService.ExternalAuthResponse("saved-checkpoint", "123456")));
        when(cipher.decrypt("ciphertext", "v1")).thenReturn("credential");
        when(leases.encode(any())).thenReturn("opaque-lease");

        var result = verificationHandler().handle(verifyJob(verifyPayload(), "external-site-account", "2001"));

        assertThat(result.succeeded()).isTrue();
        var lease = ArgumentCaptor.forClass(ExternalAutomationCredentialLease.class);
        verify(leases).encode(lease.capture());
        assertThat(lease.getValue().checkpoint()).isEqualTo("saved-checkpoint");
        assertThat(lease.getValue().mfaCode()).isEqualTo("123456");
        assertThat(lease.getValue().credentialIdentity().materialVersion()).isEqualTo(1L);
        verify(locks).unlock(2001L);
    }

    @ParameterizedTest
    @MethodSource("currentNumericVersions")
    void verificationRejectsNumericVersionsAcrossPersistenceReads(Object version) {
        readyAccount();
        when(cipher.decrypt("ciphertext", "v1")).thenReturn("{}");
        when(leases.encode(any())).thenReturn("opaque-lease");

        assertThatThrownBy(() -> verificationHandler().handle(verifyJob(
                changed(verifyPayload(), "materialVersion", version), "external-site-account", "2001")))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(accounts, invocations, leases);
    }

    private static Stream<Object> currentNumericVersions() {
        return Stream.of(1, 1L, BigInteger.ONE);
    }

    private void readyAccount() {
        when(locks.tryLock(any())).thenReturn(true);
        when(accounts.findById(1L, 1L, 2001L)).thenReturn(Optional.of(account(1L)));
        when(invocations.invoke(any(), any())).thenReturn(new ExternalAutomationInvocationOutcome.Completed(verified()));
    }

    private ExternalAccountVerifyJobHandler verificationHandler() {
        return new ExternalAccountVerifyJobHandler(accounts, invocations, challenges, credentials, leases, new tools.jackson.databind.json.JsonMapper(), manualReview, locks, CLOCK, 65_536);
    }

    private ExternalAccountVerifyJobResultProcessor verificationProcessor() {
        return new ExternalAccountVerifyJobResultProcessor(accounts, challenges, manualReview, CLOCK, 65_536, credentials);
    }

    private ExternalCollectionJobHandler collectionHandler() {
        return new ExternalCollectionJobHandler(invocations, new tools.jackson.databind.json.JsonMapper(), accounts, credentials, leases, locks, CLOCK);
    }

    private static Stream<Map<String, Object>> invalidVerificationPayloads() {
        return Stream.of(
                changed(verifyPayload(), "acceptanceVersion", null),
                changed(verifyPayload(), "acceptanceVersion", 1),
                changed(verifyPayload(), "acceptanceVersion", "2"),
                changed(verifyPayload(), "externalSiteAccountId", 2001L),
                changed(verifyPayload(), "externalSiteAccountId", "02001"),
                changed(verifyPayload(), "externalSiteAccountId", "+2001"),
                changed(verifyPayload(), "externalSiteAccountId", "0"),
                changed(verifyPayload(), "externalSiteAccountId", "-1"),
                changed(verifyPayload(), "externalSiteAccountId", "9223372036854775808"),
                changed(verifyPayload(), "externalSiteAccountId", null),
                changed(verifyPayload(), "materialVersion", null),
                changed(verifyPayload(), "materialVersion", 1L),
                changed(verifyPayload(), "materialVersion", 1.0),
                changed(verifyPayload(), "materialVersion", 0L),
                changed(verifyPayload(), "materialVersion", -1L),
                changed(verifyPayload(), "materialVersion", new BigInteger("9223372036854775808")));
    }

    private static Stream<Map<String, Object>> invalidCollectionPayloads() {
        Map<String, Object> credentialPayload = changed(collectionPayload(), "credentialRequired", true);
        credentialPayload.putAll(verifyPayload());
        return Stream.of(
                changed(collectionPayload(), "credentialRequired", null),
                changed(collectionPayload(), "credentialRequired", "false"),
                changed(collectionPayload(), "credentialRequired", "invalid"),
                changed(collectionPayload(), "credentialRequired", 0),
                changed(collectionPayload(), "siteCode", 123),
                changed(collectionPayload(), "operationVersion", null),
                changed(collectionPayload(), "operationType", null),
                changed(collectionPayload(), "parameters", null),
                changed(collectionPayload(), "executionOptions", null),
                changed(collectionPayload(), "externalSiteAccountId", "2001"),
                changed(credentialPayload, "externalSiteAccountId", 2001L),
                changed(credentialPayload, "materialVersion", 1L),
                changed(credentialPayload, "materialVersion", null));
    }

    private static Map<String, Object> verifyPayload() {
        return new io.saasforge.externalautomation.application.ExternalAccountVerificationJobPayload(2001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity()).toMap();
    }

    private static Map<String, Object> collectionPayload() {
        return Map.of("acceptanceVersion", 3, "siteCode", "mock", "operationCode", "catalog.lookup", "operationVersion", "v1", "operationType", "READ_COLLECTION", "credentialRequired", false, "parameters", Map.of("searchText", "apple"), "executionOptions", Map.of());
    }

    private static Map<String, Object> changed(Map<String, Object> original, String key, Object value) {
        Map<String, Object> payload = new LinkedHashMap<>(original);
        if (value == null) payload.remove(key); else payload.put(key, value);
        return payload;
    }

    private static AsyncJob verifyJob(Map<String, Object> payload, String bizType, String bizId) {
        return AsyncJob.create(1L, 1L, 9001L, ExternalAccountVerifyJobHandler.JOB_TYPE, bizType, bizId, payload, 3, NOW);
    }

    private static AsyncJob collectionJob(Map<String, Object> payload) {
        return AsyncJob.create(1L, 1L, 9002L, ExternalCollectionJobHandler.JOB_TYPE, "catalog-check", "draft-1", payload, 3, NOW);
    }

    private static ExternalSiteAccount account(long credentialVersion) {
        return new ExternalSiteAccount(1L, 1L, 2001L, new ExternalAccountOwner("CUSTOMER", 5001L), "mock", "Account", "a***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), ExternalSiteAccountStatus.ACTIVE, 0L, NOW, NOW, "SYS_USER", 1001L, "SYS_USER", 1001L, null);
    }

    private static ExternalAutomationExecutionResult verified() {
        return new ExternalAutomationExecutionResult(ExternalAutomationExecutionOutcome.VERIFIED, "Verified", "mock", "account.verify", "v1", null, Map.of(), List.of(), List.of(), null, null, io.saasforge.externalautomation.core.CredentialIdentityClaim.from(2001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity()));
    }
}
