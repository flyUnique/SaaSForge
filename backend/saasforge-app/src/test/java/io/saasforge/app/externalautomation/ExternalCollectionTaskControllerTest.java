package io.saasforge.app.externalautomation;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.externalautomation.web.ExternalCollectionTaskController;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ExternalCollectionTaskControllerTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();

    @Test
    void requestDefaultsOperationVersionAndEmptyOptions() throws Exception {
        String json = """
                {
                  "siteCode": "sample-site",
                  "operationCode": "catalog.lookup",
                  "parameters": {"searchText": "apple"},
                  "bizType": "sample-catalog-check",
                  "bizId": "draft-1"
                }
                """;

        ExternalCollectionTaskController.ExternalCollectionTaskRequest request =
                objectMapper.readValue(json, ExternalCollectionTaskController.ExternalCollectionTaskRequest.class);

        assertThat(request.operationVersion()).isEqualTo("v1");
        assertThat(request.executionOptions()).isEqualTo(Map.of());
    }

    @Test
    void requestAcceptsExternalSiteAccountIdForCredentialBackedCollection() throws Exception {
        String json = """
                {
                  "siteCode": "hk-cr",
                  "operationCode": "company-name.search",
                  "operationVersion": "v1",
                  "externalSiteAccountId": "2001",
                  "parameters": {"companyName": "apple"},
                  "executionOptions": {"captchaMode": "AUTO_SOLVE"},
                  "bizType": "hk-cr-company-name-search",
                  "bizId": "draft-1"
                }
                """;

        ExternalCollectionTaskController.ExternalCollectionTaskRequest request =
                objectMapper.readValue(json, ExternalCollectionTaskController.ExternalCollectionTaskRequest.class);

        assertThat(request.externalSiteAccountId()).isEqualTo(2001L);
    }
}
