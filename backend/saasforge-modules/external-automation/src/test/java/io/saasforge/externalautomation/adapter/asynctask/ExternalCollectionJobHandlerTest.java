package io.saasforge.externalautomation.adapter.asynctask;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.core.ExternalSiteAccountStatus;
import io.saasforge.externalautomation.port.ExternalAccountLockRegistry;
import io.saasforge.externalautomation.port.ExternalAutomationCredentialLeaseCodec;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionOutcome;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionRequest;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionResult;
import io.saasforge.externalautomation.application.ExternalAutomationInvocationOrchestrator;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationOutcome;
import io.saasforge.externalautomation.port.ExternalCredentialCipher;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalCollectionJobHandlerTest {

    private final ExternalAutomationInvocationOrchestrator orchestrator = mock(ExternalAutomationInvocationOrchestrator.class);
    private final ExternalSiteAccountRepository accountRepository = mock(ExternalSiteAccountRepository.class);
    private final ExternalAccountLockRegistry lockRegistry = mock(ExternalAccountLockRegistry.class);
    private final ExternalCredentialCipher credentialCipher = new StaticCredentialCipher();
    private final ExternalAutomationCredentialLeaseCodec credentialLeaseCodec = plaintext -> "opaque-encrypted-lease";
    private final ExternalCollectionJobHandler handler = new ExternalCollectionJobHandler(orchestrator, new tools.jackson.databind.json.JsonMapper(), accountRepository, new io.saasforge.externalautomation.testsupport.TestManagedCredentials(accountRepository, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC)), credentialLeaseCodec, lockRegistry, Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC));

    @Test
    void mapsSuccessfulCollectionResultToAsyncJobPayload() {
        when(orchestrator.invoke(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(new ExternalAutomationInvocationOutcome.Completed(new ExternalAutomationExecutionResult(ExternalAutomationExecutionOutcome.SUCCEEDED, "1 trade mark record found", "sample-site", "catalog.lookup", "v1", "sample-site.catalog.lookup.v1", Map.of("items", List.of(Map.of("searchText", "APPLE"))), List.of(), List.of(), null, null, null)));

        AsyncJobResult result = handler.handle(collectionJob());

        assertThat(result.succeeded()).isTrue();
        assertThat(result.resultPayload()).containsEntry("schemaVersion", "sample-site.catalog.lookup.v1");
        assertThat(result.resultPayload()).containsKey("data");
    }

    @Test
    void sendsOperationParametersToFunction() {
        when(orchestrator.invoke(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(new ExternalAutomationInvocationOutcome.Completed(new ExternalAutomationExecutionResult(ExternalAutomationExecutionOutcome.SUCCEEDED, "0 trade mark records found", "sample-site", "catalog.lookup", "v1", "sample-site.catalog.lookup.v1", Map.of("items", List.of()), List.of(), List.of(), null, null, null)));

        handler.handle(collectionJob());

        ArgumentCaptor<ExternalAutomationExecutionRequest> captor = ArgumentCaptor.forClass(ExternalAutomationExecutionRequest.class);
        verify(orchestrator).invoke(org.mockito.ArgumentMatchers.any(), captor.capture());
        assertThat(captor.getValue().siteCode()).isEqualTo("sample-site");
        assertThat(captor.getValue().operationCode()).isEqualTo("catalog.lookup");
        assertThat(captor.getValue().parameters()).containsEntry("searchText", "apple");
    }

    @Test
    void sendsCredentialBindingForCredentialRequiredCollection() {
        when(lockRegistry.tryLock(2001L)).thenReturn(true);
        when(accountRepository.findById(1L, 1L, 2001L)).thenReturn(Optional.of(activeHkCrAccount()));
        when(orchestrator.invoke(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(new ExternalAutomationInvocationOutcome.Completed(new ExternalAutomationExecutionResult(ExternalAutomationExecutionOutcome.SUCCEEDED, "1 company name record found", "hk-cr", "company-name.search", "v1", "hk-cr.company-name.search.v1", Map.of("items", List.of(Map.of("companyName", "APPLE44 LIMITED"))), List.of(), List.of(), null, null, io.saasforge.externalautomation.core.CredentialIdentityClaim.from(2001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity()))));

        AsyncJobResult result = handler.handle(credentialRequiredCollectionJob());

        assertThat(result.succeeded()).isTrue();
        ArgumentCaptor<ExternalAutomationExecutionRequest> captor = ArgumentCaptor.forClass(ExternalAutomationExecutionRequest.class);
        verify(orchestrator).invoke(org.mockito.ArgumentMatchers.any(), captor.capture());
        assertThat(captor.getValue().siteCode()).isEqualTo("hk-cr");
        assertThat(captor.getValue().credentialBinding()).isNotNull();
        assertThat(captor.getValue().credentialBinding().accountId()).isEqualTo("2001");
        assertThat(captor.getValue().credentialBinding().materialVersion()).isEqualTo("1");
        assertThat(captor.getValue().credentialBinding().credentialLease()).isEqualTo("opaque-encrypted-lease");
        assertThat(captor.getValue().toString()).doesNotContain("runtime-value", "runtime-user");
        verify(lockRegistry).unlock(2001L);
    }

    private static AsyncJob collectionJob() {
        return AsyncJob.create(1L, 1L, 9001L, "external-collection", "sample-catalog-check", "draft-1", Map.of("acceptanceVersion", 3, "siteCode", "sample-site", "operationCode", "catalog.lookup", "operationVersion", "v1", "operationType", "READ_COLLECTION", "credentialRequired", false, "parameters", Map.of("searchText", "apple", "pageNo", 1, "pageSize", 10), "executionOptions", Map.of("captchaMode", "AUTO_SOLVE", "timeoutSeconds", 90, "returnMode", "INLINE")), 3, Instant.parse("2026-07-12T00:00:00Z"));
    }

    private static AsyncJob credentialRequiredCollectionJob() {
        return AsyncJob.create(1L, 1L, 9002L, "external-collection", "hk-cr-company-name-search", "draft-2", java.util.Map.ofEntries(java.util.Map.entry("acceptanceVersion", 3), java.util.Map.entry("siteCode", "hk-cr"), java.util.Map.entry("operationCode", "company-name.search"), java.util.Map.entry("operationVersion", "v1"), java.util.Map.entry("operationType", "READ_COLLECTION"), java.util.Map.entry("credentialRequired", true), java.util.Map.entry("externalSiteAccountId", "2001"), java.util.Map.entry("credentialId", "41"), java.util.Map.entry("materialVersion", "1"), java.util.Map.entry("accountBindingGeneration", "1"), java.util.Map.entry("parameters", Map.of("companyName", "apple", "pageNo", 1, "pageSize", 50)), java.util.Map.entry("executionOptions", Map.of("captchaMode", "AUTO_SOLVE", "timeoutSeconds", 90, "returnMode", "INLINE"))), 3, Instant.parse("2026-07-12T00:00:00Z"));
    }

    private static ExternalSiteAccount activeHkCrAccount() {
        return new ExternalSiteAccount(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "hk-cr", "HK CR 主账号", "h***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(1L), ExternalSiteAccountStatus.ACTIVE, 0L, Instant.parse("2026-07-12T00:00:00Z"), Instant.parse("2026-07-12T00:00:00Z"), "SYS_USER", 1001L, "SYS_USER", 1001L, null);
    }

    private static final class StaticCredentialCipher implements ExternalCredentialCipher {
        @Override public String activeKeyVersion() { return "v1"; }
        @Override
        public String encrypt(String plaintext) {
            return "cipher:" + plaintext;
        }

        @Override
        public String decrypt(String ciphertext, String keyVersion) {
            return "{\"userId\":\"runtime-user\",\"password\":\"runtime-value\"}";
        }
    }
}
