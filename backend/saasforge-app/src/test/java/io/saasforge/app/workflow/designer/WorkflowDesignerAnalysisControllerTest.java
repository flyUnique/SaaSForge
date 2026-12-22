package io.saasforge.app.workflow.designer;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = WorkflowDesignerAnalysisController.class, properties = {
        "saasforge.auth.token-secret=workflow-designer-analysis-test-secret-with-enough-length", "saasforge.auth.token-ttl=30m"
})
class WorkflowDesignerAnalysisControllerTest extends AbstractWebMvcSliceTest {
    @MockitoBean private WorkflowDesignerAnalysisService analysis;
    @MockitoBean private WorkflowDesignerNodeTestService samples;

    @Test
    void exposesStringTemplateIdentityAndExplicitRuntimeAvailability() throws Exception {
        when(analysis.analyze(any(), any())).thenReturn(new WorkflowDesignerAnalysisResponse(9007199254740993L,
                "flow", 1, "sha256:a", "sha256:b", false, "WORKFLOW_NATIVE_CONDITION_UNAVAILABLE", List.of(), List.of(), List.of()));
        mockMvc.perform(post("/api/v1/workflows/designer/analysis").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(body("")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.templateId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.nativeConditionAvailable").value(false));
    }

    @Test
    void exposesSampleResultsWithoutCreatingRuntimeIds() throws Exception {
        when(samples.test(any(), any())).thenReturn(new WorkflowDesignerNodeTestResponse("ARGUMENTS", "SUCCEEDED", 801L,
                "sha256:a", "tool", null, null, Map.of("count", 2), List.of(), List.of(), null));
        mockMvc.perform(post("/api/v1/workflows/designer/node-tests").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(body(",\"mode\":\"ARGUMENTS\",\"nodeKey\":\"tool\",\"sampleInput\":{\"count\":2}")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.output.count").value(2))
                .andExpect(jsonPath("$.data.workflowInstanceId").doesNotExist());
    }

    @Test
    void rejectsAnonymousAnalysisAndSampleRequests() throws Exception {
        mockMvc.perform(post("/api/v1/workflows/designer/analysis").contentType(MediaType.APPLICATION_JSON).content(body("")))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/workflows/designer/node-tests").contentType(MediaType.APPLICATION_JSON)
                        .content(body(",\"mode\":\"ARGUMENTS\",\"sampleInput\":{}")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void readsOnlyTheScopedSampleResultProjection() throws Exception {
        when(samples.get(any(), org.mockito.ArgumentMatchers.eq(701L))).thenReturn(new WorkflowDesignerNodeTestResponse("TOOL", "QUEUED", 801L,
                "sha256:a", "tool", null, 701L, Map.of(), List.of(), List.of(), null));
        mockMvc.perform(get("/api/v1/workflows/designer/node-tests/701").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.jobId").value("701"));
    }

    private static String body(String extra) {
        return "{\"flowCode\":\"flow\",\"version\":1,\"draft\":{\"metadataScope\":\"TENANT\",\"flowName\":\"Flow\",\"flowMode\":\"GRAPH\",\"nodes\":[],\"graphDefinition\":{\"edges\":[],\"limits\":{},\"designerPayload\":{}}}" + extra + "}";
    }
}
