package io.saasforge.app.externalautomation.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = ExternalSiteAccountController.class,
        properties = {
                "saasforge.auth.token-secret=external-automation-unavailable-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class ExternalAutomationUnavailableWebMvcTest extends AbstractWebMvcSliceTest {

    @Test
    void externalAutomationApiRemainsRegisteredWhenRuntimeIsUnavailable() throws Exception {
        mockMvc.perform(get("/api/v1/external-site-accounts")
                        .header("Authorization", bearer()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("EXTERNAL_AUTOMATION_FEATURE_UNAVAILABLE"));
    }
}
