package io.saasforge.app.workflow.designer;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = WorkflowDesignerCatalogController.class,
        properties = {
                "saasforge.auth.token-secret=workflow-designer-catalog-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class WorkflowDesignerCatalogControllerTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private WorkflowDesignerCatalogService service;

    @Test
    void returnsOnlySafeDesignerReferences() throws Exception {
        when(service.catalog(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(
                new WorkflowDesignerCatalogService.WorkflowDesignerCatalog(
                        List.of(new WorkflowDesignerCatalogService.CatalogReference(
                                "APP", "python", 2, "python · v2 · APP"
                        )),
                        List.of(),
                        List.of(new WorkflowDesignerCatalogService.CatalogReference(
                                "GLOBAL", "default-route", 1, "default-route · v1 · GLOBAL"
                        )),
                        List.of("collect-results")
                )
        );

        mockMvc.perform(get("/api/v1/workflows/designer/catalog?metadataScope=TENANT")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sandboxTemplates[0].metadataScope").value("APP"))
                .andExpect(jsonPath("$.data.sandboxTemplates[0].code").value("python"))
                .andExpect(jsonPath("$.data.sandboxTemplates[0].version").value(2))
                .andExpect(jsonPath("$.data.sandboxTemplates[0].displayName").value("python · v2 · APP"))
                .andExpect(jsonPath("$.data.sandboxProviderRoutes[0].digest").doesNotExist())
                .andExpect(jsonPath("$.data.sandboxProviderRoutes[0].routeSnapshot").doesNotExist())
                .andExpect(jsonPath("$.data.sandboxProviderRoutes[0].providerCode").doesNotExist())
                .andExpect(jsonPath("$.data.loopReducerKeys[0]").value("collect-results"));
    }

    @Test
    void rejectsRequestsWithoutTrustedSecurityContext() throws Exception {
        mockMvc.perform(get("/api/v1/workflows/designer/catalog?metadataScope=TENANT"))
                .andExpect(status().isUnauthorized());
    }
}
