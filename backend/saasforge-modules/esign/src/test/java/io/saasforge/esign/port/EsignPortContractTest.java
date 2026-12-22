package io.saasforge.esign.port;

import io.saasforge.esign.application.command.HandleEsignCallbackCommand;
import io.saasforge.esign.domain.EsignCallbackEventType;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.esign.domain.EsignProvider;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EsignPortContractTest {

    @Test
    void providerCreatedFlowRequiresProviderIdentifiers() {
        assertThatThrownBy(() -> new EsignProviderCreatedFlow("", "provider-file-1"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void providerPreparedSignerRedactsSignUrlFromToString() {
        EsignProviderPreparedSigner signer = new EsignProviderPreparedSigner(
                "customer_1001",
                "provider-signer-1",
                "account-1",
                null,
                URI.create("https://esign.example/customer?token=secret"),
                Instant.parse("2026-07-30T10:30:00Z")
        );

        assertThat(signer.toString()).contains("signUrl=<redacted>");
        assertThat(signer.toString()).doesNotContain("token=secret");
    }

    @Test
    void providerPrepareCommandFreezesSignerAndFieldLists() {
        List<EsignSigner> signers = new ArrayList<>();
        signers.add(personSigner("customer_1001", 1));
        List<EsignSignField> fields = new ArrayList<>();
        fields.add(coordinateField(21L, 11L, "customer_signature"));
        EsignProviderPrepareFlowCommand command = new EsignProviderPrepareFlowCommand(
                10L,
                "ES1",
                "F1",
                "source.pdf",
                "application/pdf",
                new byte[] {1, 2, 3},
                EsignSignMode.PARALLEL,
                signers,
                fields
        );
        signers.clear();
        fields.clear();

        assertThat(command.signers()).hasSize(1);
        assertThat(command.signFields()).hasSize(1);
        assertThat(command.signFields().getFirst().keywordOccurrence()).isNull();
        assertThat(command.toString()).contains("content=<redacted>");
    }

    @Test
    void callbackCommandPreservesExplicitQueryParameters() {
        HandleEsignCallbackCommand command = new HandleEsignCallbackCommand(
                EsignProvider.ESIGNBAO, Map.of("X-Test", "value"), Map.of("a", List.of("1", "2")), new byte[] {1});
        HandleEsignCallbackCommand withoutQueryParameters = new HandleEsignCallbackCommand(
                EsignProvider.ESIGNBAO, Map.of("X-Test", "value"), Map.of(), new byte[] {1});

        assertThat(command.queryParameters()).containsEntry("a", List.of("1", "2"));
        assertThat(withoutQueryParameters.queryParameters()).isEmpty();
    }

    private static EsignSigner personSigner(String signerKey, int signOrder) {
        return EsignSigner.create(
                11L, 10L, 1L, 20L, signerKey, EsignSignerType.PERSON, "CUSTOMER", "Alice", "13800000000",
                null, null, null, null, null, null, "customer", "1001", signOrder, true, null, null, null,
                Instant.parse("2026-07-30T10:00:00Z")
        );
    }

    private static EsignSignField coordinateField(Long id, Long signerId, String fieldKey) {
        return EsignSignField.create(
                id, 10L, 1L, 20L, signerId, fieldKey, EsignSignAction.PERSON_SIGNATURE,
                EsignSignFieldPositionType.COORDINATE, 1, "100", "200", "120", "50", null, null, null,
                null, Instant.parse("2026-07-30T10:00:00Z")
        );
    }
}
