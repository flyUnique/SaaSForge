package io.saasforge.app.metadatarelease.web;

import io.saasforge.app.metadatarelease.query.InstalledResourceQueryService;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = InstalledResourceController.class, properties = {
        "saasforge.auth.token-secret=installed-resource-test-secret-with-enough-length",
        "saasforge.auth.token-ttl=30m"
})
class InstalledResourceWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean
    private InstalledResourceQueryService queries;

    @Test
    void acceptsOneBatchAndReturnsLongIdsAsStrings() throws Exception {
        when(queries.find(any(), eq("REPORT_VERSION"), eq(List.of(2102946655291572226L, 2102946655291572227L))))
                .thenReturn(List.of(new InstalledResourceQueryService.Status(
                        "2102946655291572226", "2102946655291572228", "READY", true, "ACTIVE", "APPLIED", "2102946655291572229")));
        mockMvc.perform(get("/api/v1/installed-resources").header("Authorization", bearer())
                        .param("resourceType", "REPORT_VERSION")
                        .param("resourceIds", "2102946655291572226,2102946655291572227"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].resourceId").value("2102946655291572226"))
                .andExpect(jsonPath("$.data[0].installationId").value("2102946655291572228"))
                .andExpect(jsonPath("$.data[0].managed").value(true))
                .andExpect(jsonPath("$.data[0].routeStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data[0].applicationStatus").value("APPLIED"))
                .andExpect(jsonPath("$.data[0].applicationId").value("2102946655291572229"));
        verify(queries).find(any(), eq("REPORT_VERSION"), eq(List.of(2102946655291572226L, 2102946655291572227L)));
    }

    @Test
    void rejectsAnonymousAndCustomerAccessBeforeReadingInstallationFacts() throws Exception {
        mockMvc.perform(get("/api/v1/installed-resources").param("resourceType", "REPORT_VERSION").param("resourceIds", "101"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/installed-resources").header("Authorization", bearer(customerContext()))
                        .param("resourceType", "REPORT_VERSION").param("resourceIds", "101"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(queries);
    }

    @Test
    void rejectsApiKeyEvenForSysUser() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(get("/api/v1/installed-resources")
                        .header("Authorization", "ApiKey reader-key")
                        .param("resourceType", "REPORT_VERSION").param("resourceIds", "101"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(queries);
    }

    @Test
    void rejectsMalformedOrOverflowingIds() throws Exception {
        for (String id : List.of("not-an-id", "9223372036854775808")) {
            mockMvc.perform(get("/api/v1/installed-resources").header("Authorization", bearer())
                            .param("resourceType", "REPORT_VERSION").param("resourceIds", id))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(queries);
    }
}
