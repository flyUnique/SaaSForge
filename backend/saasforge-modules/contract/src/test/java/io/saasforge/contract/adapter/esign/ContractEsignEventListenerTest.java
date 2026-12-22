package io.saasforge.contract.adapter.esign;

import io.saasforge.contract.application.ContractSigningApplicationService;
import io.saasforge.event.model.EventEnvelope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ContractEsignEventListenerTest {

    @ParameterizedTest
    @MethodSource("invalidReferences")
    void rejectsInvalidReferencesBeforeDispatchingContractChanges(String field, Object value) {
        ContractSigningApplicationService service = mock(ContractSigningApplicationService.class);
        ContractEsignEventListener listener = new ContractEsignEventListener(
                service, appId -> new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L));
        Map<String, Object> payload = with(Map.of("flowId", 8001L, "bizType", "CONTRACT_INSTANCE",
                "bizId", "5001", "lastError", "provider unavailable"), Map.of(field, value));

        assertThatThrownBy(() -> listener.onEvent(envelope("esign.flow.failed", payload)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(field);

        verifyNoInteractions(service);
    }

    @Test
    void rejectsPayloadFlowThatDoesNotMatchTheEventAggregate() {
        ContractSigningApplicationService service = mock(ContractSigningApplicationService.class);
        ContractEsignEventListener listener = new ContractEsignEventListener(
                service, appId -> new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L));

        assertThatThrownBy(() -> listener.onEvent(envelope("esign.flow.failed", Map.of(
                "flowId", 8002L, "bizType", "CONTRACT_INSTANCE", "bizId", "5001"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("aggregate");

        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @MethodSource("exactFlowFacts")
    void preservesExactNumericFlowFactsFromInMemoryAndDecodedDomainEvents(Object flowId) {
        ContractSigningApplicationService service = mock(ContractSigningApplicationService.class);
        ContractEsignEventListener listener = new ContractEsignEventListener(
                service, appId -> new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L));

        listener.onEvent(envelope("esign.flow.failed", Map.of("flowId", flowId,
                "bizType", "CONTRACT_INSTANCE", "bizId", "5001", "lastError", "provider unavailable")));

        verify(service).markSigningAttemptFailed(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(5001L), org.mockito.ArgumentMatchers.eq(8001L),
                org.mockito.ArgumentMatchers.eq("provider unavailable"));
    }

    private static Stream<Arguments> invalidReferences() {
        return Stream.concat(
                Stream.of(5001L, new BigDecimal("5001.7"), "05001", "+5001", "0", "9223372036854775808")
                        .map(value -> Arguments.of("bizId", value)),
                Stream.of("8001", new BigDecimal("8001"), 8001.7d,
                                new BigInteger("18446744073709559617"), 0L, -8001L)
                        .map(value -> Arguments.of("flowId", value)));
    }

    private static Stream<Object> exactFlowFacts() {
        return Stream.of(8001L, 8001, BigInteger.valueOf(8001L));
    }

    @Test
    void translatesFailedAttemptOnlyForContractInstanceFlows() {
        ContractSigningApplicationService service = mock(ContractSigningApplicationService.class);
        ContractEsignEventListener listener = new ContractEsignEventListener(
                service, appId -> new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L));

        listener.onEvent(envelope("esign.flow.failed", Map.of(
                "tenantId", 101L, "sourceAppId", 1L, "flowId", 8001L,
                "bizType", "CONTRACT_INSTANCE", "bizId", "5001", "lastError", "provider unavailable"
        )));

        verify(service).markSigningAttemptFailed(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(8001L), org.mockito.ArgumentMatchers.eq("provider unavailable")
        );
    }

    @Test
    void ignoresWrongBusinessType() {
        ContractSigningApplicationService service = mock(ContractSigningApplicationService.class);
        ContractEsignEventListener listener = new ContractEsignEventListener(
                service, appId -> new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L));

        listener.onEvent(envelope("esign.flow.failed", Map.of(
                "tenantId", 101L, "sourceAppId", 1L, "flowId", 8001L,
                "bizType", "ORDER", "bizId", "5001", "lastError", "provider unavailable"
        )));

        verifyNoInteractions(service);
    }

    @Test
    void translatesSignerAndTerminalEventsWithoutPersistingProviderDataInContract() {
        ContractSigningApplicationService service = mock(ContractSigningApplicationService.class);
        ContractEsignEventListener listener = new ContractEsignEventListener(
                service, appId -> new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L));
        Instant now = Instant.parse("2026-08-09T08:00:00Z");
        Map<String, Object> base = Map.of(
                "tenantId", 101L,
                "sourceAppId", 1L,
                "flowId", 8001L,
                "bizType", "CONTRACT_INSTANCE",
                "bizId", "5001"
        );

        listener.onEvent(envelope("esign.signer.sign-url-ready", with(base, Map.of(
                "signerKey", "OUR_COMPANY",
                "signUrl", "https://esign.example/sign/our-company",
                "signUrlExpiresAt", now.plusSeconds(1800)
        ))));
        listener.onEvent(envelope("esign.signer.signed", with(base, Map.of(
                "signerKey", "OUR_COMPANY",
                "signedAt", now
        ))));
        listener.onEvent(envelope("esign.flow.completed", with(base, Map.of(
                "completedAt", now,
                "archivedAt", now.plusSeconds(1)
        ))));
        listener.onEvent(envelope("esign.flow.archived", with(base, Map.of(
                "signedFileCode", "FILE-SIGNED",
                "archivedAt", now.plusSeconds(2)
        ))));
        listener.onEvent(envelope("esign.flow.rejected", with(base, Map.of(
                "rejectedSignerKey", "CUSTOMER",
                "rejectReason", "declined",
                "rejectedAt", now
        ))));
        listener.onEvent(envelope("esign.flow.expired", with(base, Map.of("expiresAt", now))));
        listener.onEvent(envelope("esign.flow.cancelled", with(base, Map.of("cancelledAt", now))));

        verify(service).markSignerSignUrlReady(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(8001L), org.mockito.ArgumentMatchers.eq("OUR_COMPANY"),
                org.mockito.ArgumentMatchers.eq("https://esign.example/sign/our-company"),
                org.mockito.ArgumentMatchers.eq(now.plusSeconds(1800))
        );
        verify(service).markSignerSigned(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(8001L), org.mockito.ArgumentMatchers.eq("OUR_COMPANY"),
                org.mockito.ArgumentMatchers.eq(now)
        );
        verify(service).markSigned(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(8001L), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq(now)
        );
        verify(service).markSigned(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(8001L), org.mockito.ArgumentMatchers.eq("FILE-SIGNED"),
                org.mockito.ArgumentMatchers.eq(now.plusSeconds(2))
        );
        verify(service).markSignRejected(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(8001L), org.mockito.ArgumentMatchers.eq("CUSTOMER"),
                org.mockito.ArgumentMatchers.eq("declined"), org.mockito.ArgumentMatchers.eq(now)
        );
        verify(service).markSignExpired(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(8001L), org.mockito.ArgumentMatchers.eq(now)
        );
        verify(service).markCancelled(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(8001L), org.mockito.ArgumentMatchers.eq(now)
        );
    }

    @Test
    void completedEventOnlyRecordsCompletionAndLeavesArchivalToArchivedEvent() {
        ContractSigningApplicationService service = mock(ContractSigningApplicationService.class);
        ContractEsignEventListener listener = new ContractEsignEventListener(
                service, appId -> new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L));
        Instant completedAt = Instant.parse("2026-08-09T08:00:00Z");
        Instant archivedAt = completedAt.plusSeconds(30);

        listener.onEvent(envelope("esign.flow.completed", Map.of(
                "tenantId", 101L,
                "sourceAppId", 1L,
                "flowId", 8001L,
                "bizType", "CONTRACT_INSTANCE",
                "bizId", "5001",
                "signedFileCode", "FILE-SIGNED",
                "completedAt", completedAt,
                "archivedAt", archivedAt
        )));

        verify(service).markSigned(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(5001L),
                org.mockito.ArgumentMatchers.eq(8001L), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq(completedAt)
        );
    }

    private static Map<String, Object> with(Map<String, Object> base, Map<String, Object> additions) {
        Map<String, Object> result = new java.util.LinkedHashMap<>(base);
        result.putAll(additions);
        return Map.copyOf(result);
    }

    private static EventEnvelope envelope(String eventType, Map<String, Object> payload) {
        return new EventEnvelope(
                "event-1", eventType, 1, "esign_flow", "8001",
                Instant.parse("2026-08-09T08:00:00Z"), payload, io.saasforge.security.SecurityContext.systemExecution(
                        new io.saasforge.security.TenantContext(101L, "tenant-101", "INTERNAL", "Tenant", 0L),
                        new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                        "trace-contract", "esign-provider-event:event-1").actorEventAttributes()

        );
    }
}
