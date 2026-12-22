package io.saasforge.app.reporting.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = {
                ReportDefinitionController.class,
                ReportExecutionController.class
        },
        properties = {
                "saasforge.auth.token-secret=reporting-unavailable-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class ReportingUnavailableWebMvcTest extends AbstractWebMvcSliceTest {

    @Test
    void parserBackedRoutesReturnUnavailableWhenReportingBeansAreAbsent() throws Exception {
        mockMvc.perform(post("/api/v1/reports")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"monthly-sales\",\"name\":\"Monthly Sales\","
                                + "\"definition\":{}}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("REPORT_SERVICE_UNAVAILABLE"));

        mockMvc.perform(post("/api/v1/reports/monthly-sales/executions")
                        .header("Authorization", bearer())
                        .header("Idempotency-Key", "request-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parameters\":{}}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("REPORT_SERVICE_UNAVAILABLE"));
    }
}
