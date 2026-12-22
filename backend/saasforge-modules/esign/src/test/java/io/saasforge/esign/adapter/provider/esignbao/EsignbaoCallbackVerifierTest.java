package io.saasforge.esign.adapter.provider.esignbao;

import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.domain.EsignCallbackEventType;
import io.saasforge.esign.domain.EsignSignerStatus;
import io.saasforge.esign.port.EsignProviderCallback;
import io.saasforge.esign.port.EsignProviderCallbackRequest;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EsignbaoCallbackVerifierTest {

    @Test
    void rejectsCallbackWithInvalidSignature() {
        EsignbaoCallbackVerifier verifier = new EsignbaoCallbackVerifier("callback-secret", Clock.fixed(
                Instant.ofEpochMilli(1764516000000L), ZoneOffset.UTC));

        EsignProviderCallbackRequest request = new EsignProviderCallbackRequest(
                headers("1764516000000", "bad"),
                "{\"eventId\":\"evt-1\"}".getBytes(StandardCharsets.UTF_8)
        );

        assertThatThrownBy(() -> verifier.verify(request)).isInstanceOf(EsignException.class);
    }

    @Test
    void verifiesAndNormalizesCompletedCallbackWithSortedQueryValues() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1764516000000L), ZoneOffset.UTC);
        EsignbaoCallbackVerifier verifier = new EsignbaoCallbackVerifier("callback-secret", clock);
        byte[] body = ("{\"notifyId\":\"evt-1\",\"action\":\"SIGN_FLOW_COMPLETE\","
                + "\"signFlowId\":\"provider-flow-1\",\"signFlowStatus\":2}")
                .getBytes(StandardCharsets.UTF_8);
        String signature = verifier.sign("1764516000000", "firstsecondthird", body);

        EsignProviderCallback callback = verifier.verify(new EsignProviderCallbackRequest(
                headers("1764516000000", signature), Map.of(
                        "z", List.of("third"), "a", List.of("first"), "b", List.of("second")), body));

        assertThat(callback.providerEventId()).isEqualTo("evt-1");
        assertThat(callback.providerFlowId()).isEqualTo("provider-flow-1");
        assertThat(callback.eventType()).isEqualTo(EsignCallbackEventType.FLOW_COMPLETED);
    }

    @Test
    void extractsSignerIdentityAndStatusFromCompletedCallback() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1764516000000L), ZoneOffset.UTC);
        EsignbaoCallbackVerifier verifier = new EsignbaoCallbackVerifier("callback-secret", clock);
        byte[] body = ("{\"notifyId\":\"evt-signer-1\",\"action\":\"SIGN_FLOW_COMPLETE\","
                + "\"signFlowId\":\"provider-flow-1\",\"signFlowStatus\":2,"
                + "\"signerId\":\"provider-signer-1\",\"signerKey\":\"customer_1001\"}")
                .getBytes(StandardCharsets.UTF_8);
        String signature = verifier.sign("1764516000000", "", body);

        EsignProviderCallback callback = verifier.verify(new EsignProviderCallbackRequest(
                headers("1764516000000", signature), body));

        assertThat(callback.providerSignerId()).isEqualTo("provider-signer-1");
        assertThat(callback.signerKey()).isEqualTo("customer_1001");
        assertThat(callback.signerStatus()).isEqualTo(EsignSignerStatus.SIGNED);
    }

    @Test
    void extractsRejectedSignerStatusFromCallback() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1764516000000L), ZoneOffset.UTC);
        EsignbaoCallbackVerifier verifier = new EsignbaoCallbackVerifier("callback-secret", clock);
        byte[] body = ("{\"notifyId\":\"evt-signer-rejected\",\"action\":\"SIGN_FLOW_COMPLETE\","
                + "\"signFlowId\":\"provider-flow-1\",\"signFlowStatus\":7,"
                + "\"signerAccountId\":\"provider-signer-1\"}")
                .getBytes(StandardCharsets.UTF_8);
        String signature = verifier.sign("1764516000000", "", body);

        EsignProviderCallback callback = verifier.verify(new EsignProviderCallbackRequest(
                headers("1764516000000", signature), body));

        assertThat(callback.eventType()).isEqualTo(EsignCallbackEventType.FLOW_REJECTED);
        assertThat(callback.providerSignerId()).isEqualTo("provider-signer-1");
        assertThat(callback.signerStatus()).isEqualTo(EsignSignerStatus.REJECTED);
    }

    @Test
    void mapsSignFlowCompleteStatusToTerminalOutcome() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1764516000000L), ZoneOffset.UTC);
        EsignbaoCallbackVerifier verifier = new EsignbaoCallbackVerifier("callback-secret", clock);

        assertThat(callbackEventType(verifier, 3)).isEqualTo(EsignCallbackEventType.FLOW_CANCELLED);
        assertThat(callbackEventType(verifier, 5)).isEqualTo(EsignCallbackEventType.FLOW_EXPIRED);
        assertThat(callbackEventType(verifier, 7)).isEqualTo(EsignCallbackEventType.FLOW_REJECTED);
        assertThat(callbackEventType(verifier, 99)).isEqualTo(EsignCallbackEventType.IGNORED);
    }

    @Test
    void normalizesUnknownActionAsIgnored() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1764516000000L), ZoneOffset.UTC);
        EsignbaoCallbackVerifier verifier = new EsignbaoCallbackVerifier("callback-secret", clock);
        byte[] body = "{\"notifyId\":\"evt-2\",\"action\":\"NEW_ACTION\",\"signFlowId\":\"provider-flow-2\"}"
                .getBytes(StandardCharsets.UTF_8);
        String signature = verifier.sign("1764516000000", "", body);

        EsignProviderCallback callback = verifier.verify(new EsignProviderCallbackRequest(
                headers("1764516000000", signature), body));

        assertThat(callback.eventType()).isEqualTo(EsignCallbackEventType.IGNORED);
    }

    @Test
    void rejectsCallbackForAnotherAppId() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1764516000000L), ZoneOffset.UTC);
        EsignbaoCallbackVerifier verifier = new EsignbaoCallbackVerifier("callback-secret", "test-app", clock);
        byte[] body = "{\"signFlowId\":\"provider-flow-1\",\"action\":\"SIGN_FLOW_COMPLETE\"}"
                .getBytes(StandardCharsets.UTF_8);
        String signature = verifier.sign("1764516000000", "", body);

        assertThatThrownBy(() -> verifier.verify(new EsignProviderCallbackRequest(
                headers("1764516000000", signature, "other-app"), body)))
                .isInstanceOf(EsignException.class)
                .extracting(exception -> ((EsignException) exception).errorCode())
                .isEqualTo("ESIGN_CALLBACK_INVALID");
    }

    @Test
    void mapsOfficialSignMissionCompletedResultToSignedSigner() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1764516000000L), ZoneOffset.UTC);
        EsignbaoCallbackVerifier verifier = new EsignbaoCallbackVerifier("callback-secret", "test-app", clock);
        byte[] body = ("{\"action\":\"SIGN_MISSON_COMPLETE\",\"timestamp\":1764516000000,"
                + "\"signFlowId\":\"provider-flow-1\","
                + "\"customBizNum\":\"lpx-esign-v1.Y3VzdG9tZXJfMTAwMQ.Y3VzdG9tZXJfc2lnbmF0dXJl,"
                + "lpx-esign-v1.Y3VzdG9tZXJfMTAwMQ.Y3VzdG9tZXJfc2lnbmF0dXJlXzI\","
                + "\"operateTime\":1764516000000,\"signOrder\":1,"
                + "\"signResult\":2,\"resultDescription\":\"签署完成\","
                + "\"operator\":{\"psnId\":\"provider-person-1\"}}")
                .getBytes(StandardCharsets.UTF_8);
        String signature = verifier.sign("1764516000000", "", body);

        EsignProviderCallback callback = verifier.verify(new EsignProviderCallbackRequest(
                headers("1764516000000", signature), body));

        assertThat(callback.providerEventId()).startsWith("esignbao:SIGN_MISSON_COMPLETE:provider-flow-1:1764516000000:");
        assertThat(callback.eventType()).isEqualTo(EsignCallbackEventType.FLOW_COMPLETED);
        assertThat(callback.providerSignerId()).isEqualTo("provider-person-1");
        assertThat(callback.signerKey()).isEqualTo("customer_1001");
        assertThat(callback.signerStatus()).isEqualTo(EsignSignerStatus.SIGNED);
    }

    @Test
    void mapsOfficialSignMissionRejectedResultToRejectedSigner() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1764516000000L), ZoneOffset.UTC);
        EsignbaoCallbackVerifier verifier = new EsignbaoCallbackVerifier("callback-secret", "test-app", clock);
        byte[] body = ("{\"action\":\"SIGN_MISSON_COMPLETE\",\"timestamp\":1764516000000,"
                + "\"signFlowId\":\"provider-flow-1\","
                + "\"customBizNum\":\"lpx-esign-v1.Y3VzdG9tZXJfMTAwMQ.Y3VzdG9tZXJfc2lnbmF0dXJl\","
                + "\"operateTime\":1764516000000,\"signOrder\":1,"
                + "\"signResult\":4,\"resultDescription\":\"签署方拒绝签署\","
                + "\"operator\":{\"psnId\":\"provider-person-1\"}}")
                .getBytes(StandardCharsets.UTF_8);
        String signature = verifier.sign("1764516000000", "", body);

        EsignProviderCallback callback = verifier.verify(new EsignProviderCallbackRequest(
                headers("1764516000000", signature), body));

        assertThat(callback.eventType()).isEqualTo(EsignCallbackEventType.FLOW_REJECTED);
        assertThat(callback.providerSignerId()).isEqualTo("provider-person-1");
        assertThat(callback.signerKey()).isEqualTo("customer_1001");
        assertThat(callback.signerStatus()).isEqualTo(EsignSignerStatus.REJECTED);
        assertThat(callback.payloadSnapshot()).containsEntry("resultDescription", "签署方拒绝签署");
    }

    @Test
    void doesNotTreatSignMissionWithoutKnownResultAsSuccessful() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1764516000000L), ZoneOffset.UTC);
        EsignbaoCallbackVerifier verifier = new EsignbaoCallbackVerifier("callback-secret", "test-app", clock);
        byte[] body = ("{\"action\":\"SIGN_MISSON_COMPLETE\",\"timestamp\":1764516000000,"
                + "\"signFlowId\":\"provider-flow-1\","
                + "\"customBizNum\":\"lpx-esign-v1.Y3VzdG9tZXJfMTAwMQ.Y3VzdG9tZXJfc2lnbmF0dXJl\","
                + "\"operateTime\":1764516000000,\"signOrder\":1,"
                + "\"operator\":{\"psnId\":\"provider-person-1\"}}")
                .getBytes(StandardCharsets.UTF_8);
        String signature = verifier.sign("1764516000000", "", body);

        EsignProviderCallback callback = verifier.verify(new EsignProviderCallbackRequest(
                headers("1764516000000", signature), body));

        assertThat(callback.eventType()).isEqualTo(EsignCallbackEventType.IGNORED);
        assertThat(callback.signerStatus()).isNull();
    }

    private Map<String, String> headers(String timestamp, String signature) {
        return headers(timestamp, signature, "test-app");
    }

    private Map<String, String> headers(String timestamp, String signature, String appId) {
        return Map.of(
                "X-Tsign-Open-TIMESTAMP", timestamp,
                "X-Tsign-Open-SIGNATURE-ALGORITHM", "hmac-sha256",
                "X-Tsign-Open-App-Id", appId,
                "X-Tsign-Open-SIGNATURE", signature
        );
    }

    private EsignCallbackEventType callbackEventType(EsignbaoCallbackVerifier verifier, int status) {
        byte[] body = ("{\"notifyId\":\"evt-" + status + "\",\"action\":\"SIGN_FLOW_COMPLETE\","
                + "\"signFlowId\":\"provider-flow-1\",\"signFlowStatus\":" + status + "}")
                .getBytes(StandardCharsets.UTF_8);
        String signature = verifier.sign("1764516000000", "", body);
        return verifier.verify(new EsignProviderCallbackRequest(headers("1764516000000", signature), body)).eventType();
    }
}
