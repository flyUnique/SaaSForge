package io.saasforge.externalautomation.port;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ExternalAutomationExecutionProtocolTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();

    @Test
    void serializesCollectionRequestWithParametersAndOptions() throws Exception {
        ExternalAutomationExecutionRequest request = ExternalAutomationExecutionRequest.collection(
                "9001",
                "sample-site",
                "catalog.lookup",
                "v1",
                null,
                "nonce-123456789012",
                Map.of("searchText", "sample", "pageNo", 1, "pageSize", 10),
                Map.of("captchaMode", "AUTO_SOLVE", "timeoutSeconds", 90, "returnMode", "INLINE")
        );

        String json = objectMapper.writeValueAsString(request);

        assertThat(json).contains("\"operation_code\":\"catalog.lookup\"");
        assertThat(json).contains("\"searchText\":\"sample\"");
        assertThat(json).doesNotContain("credentialJson");
    }

    @Test
    void deserializesStructuredCollectionResult() throws Exception {
        String json = """
                {
                  "outcome": "SUCCEEDED",
                  "summary": "1 catalog item found",
                  "site_code": "sample-site",
                  "operation_code": "catalog.lookup",
                  "operation_version": "v1",
                  "schema_version": "sample.catalog.lookup.v1",
                  "data": {
                    "pagination": {"pageNo": 1, "pageSize": 10, "total": 1, "hasNext": false},
                    "items": [{"itemCode": "item-001", "label": "Sample"}]
                  },
                  "artifacts": [],
                  "warnings": []
                }
                """;

        ExternalAutomationExecutionResult result = objectMapper.readValue(json, ExternalAutomationExecutionResult.class);

        assertThat(result.outcome()).isEqualTo(ExternalAutomationExecutionOutcome.SUCCEEDED);
        assertThat(result.data()).containsKey("items");
        assertThat(result.schemaVersion()).isEqualTo("sample.catalog.lookup.v1");
    }    @Test
    void returnedCredentialIdentityRejectsEveryNumericCoordinateBeforeJacksonCanCoerceIt() {
        var valid = Map.<String,Object>of("account_id","31","credential_id","41","material_version","1","account_binding_generation","2");
        for (String field : valid.keySet()) {
            var malformed = new java.util.LinkedHashMap<>(valid);
            malformed.put(field,Long.valueOf(valid.get(field).toString()));
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> objectMapper.convertValue(Map.of("outcome","VERIFIED","summary","fixture",
                    "credential_identity",malformed),ExternalAutomationExecutionResult.class)).isInstanceOf(RuntimeException.class);
        }
        assertThat(objectMapper.convertValue(Map.of("outcome","VERIFIED","summary","fixture","credential_identity",valid),
                ExternalAutomationExecutionResult.class).credentialIdentity().credentialId()).isEqualTo("41");
    }

}
