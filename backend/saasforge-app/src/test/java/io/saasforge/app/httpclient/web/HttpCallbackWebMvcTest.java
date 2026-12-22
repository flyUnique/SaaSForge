package io.saasforge.app.httpclient.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.httpclient.core.service.HttpCallbackService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(HttpCallbackController.class)
class HttpCallbackWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean HttpCallbackService callbacks;
    private static final String BODY = "{\"path\":\"/resource\",\"method\":\"POST\",\"headers\":{},\"body\":\"payload\",\"idempotencyKey\":\"callback-request-1\"}";

    @Test void submitsUsingTrustedScopeAndReturnsStringJobReference() throws Exception {
        var job = mock(AsyncJob.class);
        when(job.jobId()).thenReturn(9007199254740993L);
        when(callbacks.submit(any(),any(),any())).thenReturn(job);
        mockMvc.perform(post("/api/v1/http-endpoint-profiles/301/async-invocations").header("Authorization",bearer())
                .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.jobId").value("9007199254740993"));
        verify(callbacks).submit(argThat(context -> context.appId().equals(1L) && context.tenantId().equals(1L)
                && context.actor().actorId().equals(1001L)), argThat(request -> request.profileId().equals(301L)
                && new String(request.body(),java.nio.charset.StandardCharsets.UTF_8).equals("payload")),eq("callback-request-1"));
    }

    @Test void rejectsClientExecutionIdentityAndRequiresAuthentication() throws Exception {
        for (var field : java.util.List.of("appId","tenantId","requestedBy","actorId","requesterSessionId","executionReference","triggerMode")) {
            mockMvc.perform(post("/api/v1/http-endpoint-profiles/301/async-invocations").header("Authorization",bearer())
                    .contentType(MediaType.APPLICATION_JSON).content(BODY.substring(0,BODY.length()-1)+",\""+field+"\":\"999\"}"))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(post("/api/v1/http-endpoint-profiles/301/async-invocations")
                .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isUnauthorized());
    }
}
