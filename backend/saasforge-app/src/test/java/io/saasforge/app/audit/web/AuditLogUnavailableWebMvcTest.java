package io.saasforge.app.audit.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = AuditLogController.class,
        properties = {
                "saasforge.auth.token-secret=audit-log-unavailable-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class AuditLogUnavailableWebMvcTest extends AbstractWebMvcSliceTest {

    @Test
    void auditLogApiRemainsRegisteredWhenAuditRuntimeIsUnavailable() throws Exception {
        mockMvc.perform(get("/api/v1/audit/logs")
                        .header("Authorization", bearer()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("AUDIT_LOG_FEATURE_UNAVAILABLE"));
    }
}
