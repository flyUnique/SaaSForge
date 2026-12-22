package io.saasforge.esign.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EsignFlowDomainTest {

    @Test
    void flowStoresSignModeAndNoLongerRequiresFlowLevelSignUrl() {
        Instant now = Instant.parse("2026-07-30T10:00:00Z");

        EsignFlow flow = EsignFlow.create(
                1L,
                "ES1",
                10L,
                1L,
                EsignProvider.ESIGNBAO,
                "order",
                "123",
                "F1",
                EsignSignMode.SEQUENTIAL,
                now.plusSeconds(3600),
                "idem-1",
                now
        );

        assertThat(flow.signMode()).isEqualTo(EsignSignMode.SEQUENTIAL);
        assertThat(flow.status()).isEqualTo(EsignFlowStatus.PREPARING);
    }

    @Test
    void signerReceivesIndependentSignUrlAndCompletionState() {
        Instant now = Instant.parse("2026-07-30T10:00:00Z");

        EsignSigner signer = EsignSigner.create(
                11L,
                10L,
                1L,
                1L,
                "customer_1001",
                EsignSignerType.PERSON,
                "CUSTOMER",
                "张三",
                "13800000000",
                null,
                null,
                null,
                null,
                null,
                null,
                "customer",
                "1001",
                1,
                true,
                null,
                null,
                null,
                now
        );

        EsignSigner ready = signer.markSignUrlReady(
                "provider-signer-1",
                "provider-account-1",
                null,
                "https://esign.example/sign/customer",
                now.plusSeconds(1800),
                now.plusSeconds(1)
        );
        EsignSigner signed = ready.markSigned(Map.of("providerStatus", "SIGNED"), now.plusSeconds(60), now.plusSeconds(61));

        assertThat(signed.status()).isEqualTo(EsignSignerStatus.SIGNED);
        assertThat(signed.signUrl()).isEqualTo("https://esign.example/sign/customer");
        assertThat(signed.signedAt()).isEqualTo(now.plusSeconds(60));
    }

    @Test
    void signerRejectsInvalidCompletionTransitionAndRecordsRejection() {
        Instant now = Instant.parse("2026-07-30T10:00:00Z");
        EsignSigner signer = newSigner(now);

        assertThatThrownBy(() -> signer.markSigned(Map.of(), now.plusSeconds(1), now.plusSeconds(1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot mark signed signer in status PENDING");

        EsignSigner rejected = signer.markSignUrlReady(
                "provider-signer-1", "provider-account-1", null, "https://esign.example/sign/customer",
                now.plusSeconds(1800), now.plusSeconds(1)
        ).markRejected(Map.of("providerStatus", "REJECTED"), now.plusSeconds(2), "refused", now.plusSeconds(3));

        assertThat(rejected.status()).isEqualTo(EsignSignerStatus.REJECTED);
        assertThat(rejected.rejectedAt()).isEqualTo(now.plusSeconds(2));
        assertThat(rejected.rejectReason()).isEqualTo("refused");
        assertThatThrownBy(() -> rejected.markRejected(Map.of(), now.plusSeconds(4), "again", now.plusSeconds(5)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot mark rejected signer in status REJECTED");
    }

    @Test
    void coordinateSignFieldRequiresGeometry() {
        Instant now = Instant.parse("2026-07-30T10:00:00Z");

        assertThatThrownBy(() -> EsignSignField.create(
                21L,
                10L,
                1L,
                1L,
                11L,
                "field-1",
                EsignSignAction.PERSON_SIGNATURE,
                EsignSignFieldPositionType.COORDINATE,
                1,
                null,
                "650.0000",
                "120.0000",
                "50.0000",
                null,
                null,
                null,
                now
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("x must not be blank");
    }

    @Test
    void completedPendingArchiveCanBeArchivedOnce() {
        Instant now = Instant.parse("2026-07-27T10:00:00Z");
        EsignFlow flow = readyFlow(now)
                .markCompletedPendingArchive(Map.of("eventType", "FLOW_FINISHED"), now.plusSeconds(10), now.plusSeconds(10));

        EsignFlow archived = flow.markCompleted("F_SIGNED", now.plusSeconds(20), now.plusSeconds(20));

        assertThat(archived.status()).isEqualTo(EsignFlowStatus.COMPLETED);
        assertThat(archived.signedFileCode()).isEqualTo("F_SIGNED");
        assertThatThrownBy(() -> archived.markCompleted("F_AGAIN", now.plusSeconds(30), now.plusSeconds(30)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void readyFlowCanMoveToSigningWithoutChangingCallbackPayload() {
        Instant now = Instant.parse("2026-07-30T10:00:00Z");
        EsignFlow ready = readyFlow(now);

        EsignFlow signing = ready.markSigning(now.plusSeconds(1));

        assertThat(signing.status()).isEqualTo(EsignFlowStatus.SIGNING);
        assertThat(signing.lastCallbackPayload()).isEqualTo(ready.lastCallbackPayload());
        assertThatThrownBy(() -> signing.markSigning(now.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot mark signing flow in status SIGNING");
    }

    @Test
    void rejectedFlowCannotBeArchived() {
        Instant now = Instant.parse("2026-07-27T10:00:00Z");
        EsignFlow rejected = readyFlow(now)
                .markRejected(Map.of("eventType", "SIGNER_REJECTED"), now.plusSeconds(5), "客户拒签", now.plusSeconds(5));

        assertThatThrownBy(() -> rejected.markCompleted("F_SIGNED", now.plusSeconds(6), now.plusSeconds(6)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void expiredCancelledAndFailedFlowsCannotBeArchived() {
        Instant now = Instant.parse("2026-07-27T10:00:00Z");

        EsignFlow expired = readyFlow(now).markExpired(Map.of("eventType", "FLOW_EXPIRED"), now.plusSeconds(1));
        EsignFlow cancelled = readyFlow(now).markCancelled(
                Map.of("eventType", "FLOW_CANCELLED"), now.plusSeconds(2), now.plusSeconds(2));
        EsignFlow failed = EsignFlow.create(
                100L, "ES202607270002", 1L, 1L, EsignProvider.ESIGNBAO, "order", "123", "F202607270001",
                EsignSignMode.PARALLEL, now.plusSeconds(3600), "idem-failed", now
        ).markFailed("provider unavailable", now.plusSeconds(3));

        assertThat(expired.status()).isEqualTo(EsignFlowStatus.EXPIRED);
        assertThat(cancelled.status()).isEqualTo(EsignFlowStatus.CANCELLED);
        assertThat(failed.status()).isEqualTo(EsignFlowStatus.FAILED);
        assertThatThrownBy(() -> expired.markCompleted("F_SIGNED", now.plusSeconds(4), now.plusSeconds(4)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cancelled.markCompleted("F_SIGNED", now.plusSeconds(4), now.plusSeconds(4)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> failed.markCompleted("F_SIGNED", now.plusSeconds(4), now.plusSeconds(4)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void preparingFlowCanBeCancelledBeforeProviderCreation() {
        Instant now = Instant.parse("2026-07-27T10:00:00Z");
        EsignFlow preparing = EsignFlow.create(
                100L, "ES100", 1L, 1L, EsignProvider.ESIGNBAO, "order", "123", "F_SOURCE",
                EsignSignMode.PARALLEL, now.plusSeconds(3600), "idem-cancel", now
        );

        EsignFlow cancelled = preparing.cancelBeforeProvider(now.plusSeconds(1));

        assertThat(cancelled.status()).isEqualTo(EsignFlowStatus.CANCELLED);
        assertThat(cancelled.providerFlowId()).isNull();
        assertThat(cancelled.cancelledAt()).isEqualTo(now.plusSeconds(1));
    }

    private EsignFlow readyFlow(Instant now) {
        return EsignFlow.create(
                100L,
                "ES202607270001",
                1L,
                1L,
                EsignProvider.ESIGNBAO,
                "order",
                "123",
                "F202607270001",
                EsignSignMode.PARALLEL,
                Instant.parse("2026-08-03T10:00:00Z"),
                "order:123:service-agreement:v1",
                now
        ).markSignUrlReady("provider-flow-1", "provider-file-1", now);
    }

    private EsignSigner newSigner(Instant now) {
        return EsignSigner.create(
                11L, 10L, 1L, 1L, "customer_1001", EsignSignerType.PERSON, "CUSTOMER", "张三",
                "13800000000", null, null, null, null, null, null, "customer", "1001", 1, true,
                null, null, null, now
        );
    }
}
