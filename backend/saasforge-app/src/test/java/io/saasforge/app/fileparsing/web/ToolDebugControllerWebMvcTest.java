package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugService;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Run;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.State;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugScope;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.time.Instant;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers=ToolDebugController.class,properties={"saasforge.auth.token-secret=tool-debug-web-test-secret-with-enough-length","saasforge.auth.token-ttl=30m"})
class ToolDebugControllerWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean ToolDebugService service;
    @Test void repeatedAdmissionDoesNotExposeStoredErrorOrResultToExecuteCaller()throws Exception{
        var now=Instant.parse("2026-11-06T00:00:00Z");var run=new Run(9007199254740999L,new ToolDebugScope(1L,1L,1001L),44L,"fixture","2","a".repeat(64),"same",objectMapper.createObjectNode(),"b".repeat(64),43L,State.FAILED,now,now.plusSeconds(300),now,now.plusSeconds(1),"PRIVATE_FAILURE",null,1,2,now.plusSeconds(86400),null,null);
        when(authorizationPort.authorize(any(),any())).thenAnswer(call->{io.saasforge.security.AuthorizationRequest request=call.getArgument(1);return request.permissionCode().equals("file-parsing:tool-debug:read")?io.saasforge.security.PermissionDecision.denied("DENIED","Denied"):io.saasforge.security.PermissionDecision.allowed();});
        when(service.submit(any(),eq(44L),any())).thenReturn(run);
        mockMvc.perform(post("/api/v1/file-parsing/tool-debug/sessions/44/runs").header(HttpHeaders.AUTHORIZATION,bearer()).contentType(MediaType.APPLICATION_JSON).content("{\"idempotencyKey\":\"same\",\"fileCode\":null,\"input\":{},\"parameters\":{},\"execution\":{}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.runId").value("9007199254740999")).andExpect(jsonPath("$.data.asyncJobId").value("43"))
                .andExpect(jsonPath("$.data.state").value("FAILED")).andExpect(jsonPath("$.data.resultAvailable").value(false)).andExpect(jsonPath("$.data.errorCode").isEmpty()).andExpect(jsonPath("$.data.errorMessage").isEmpty())
                .andExpect(jsonPath("$.data.startedAt").isEmpty()).andExpect(jsonPath("$.data.finishedAt").isEmpty()).andExpect(jsonPath("$.data.elapsedMillis").isEmpty()).andExpect(jsonPath("$.data.artifacts").isEmpty());
    }
    @Test void invalidExpressionReturnsBadRequestInsteadOfUncertainServerError() throws Exception {
        when(service.submit(any(),eq(44L),any())).thenThrow(new IllegalArgumentException("TOOL_DEBUG_EXPRESSION_DEFINITION_INVALID"));
        mockMvc.perform(post("/api/v1/file-parsing/tool-debug/sessions/44/runs").header(HttpHeaders.AUTHORIZATION,bearer()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"idempotencyKey\":\"bad\",\"input\":{\"n\":12},\"parameters\":{},\"execution\":{}}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("TOOL_DEBUG_EXPRESSION_DEFINITION_INVALID"));
    }
    @Test void unknownSecurityFieldsAndNonStringIdsAreRejectedBeforeService()throws Exception{
        mockMvc.perform(post("/api/v1/file-parsing/tool-debug/sessions").header(HttpHeaders.AUTHORIZATION,bearer()).contentType(MediaType.APPLICATION_JSON).content("{\"toolCode\":\"x\",\"toolVersion\":\"2\",\"implementationDigest\":\"x\",\"requestedBy\":\"999\"}"))
                .andExpect(status().isBadRequest());verifyNoInteractions(service);
    }
    @Test void rawTransportAndExpandedNumberBudgetsRejectBeforeApplicationService()throws Exception{
        for(String body:java.util.List.of("{\"idempotencyKey\":\"x\",\"input\":{\"n\":1e999999999},\"parameters\":{},\"execution\":{}}","{\"idempotencyKey\":\"x\",\"input\":{\"n\":1e-999999999},\"parameters\":{},\"execution\":{}}"," ".repeat(262145))){
            mockMvc.perform(post("/api/v1/file-parsing/tool-debug/sessions/44/runs").header(HttpHeaders.AUTHORIZATION,bearer()).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }
    @Test void capabilityAndTargetPaginationUseStrictStringLongs()throws Exception{
        when(service.capability(any(),eq("fixture"),eq("2"))).thenReturn(new io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.Capability("fixture","2","a".repeat(64),true,null,"FILE",java.util.Set.of("text/plain"),1024,objectMapper.createObjectNode(),objectMapper.createObjectNode(),false,java.util.Set.of("OCR")));
        when(service.targets(any(),eq("OCR"))).thenReturn(java.util.List.of(new io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.Target("OCR","one","One",objectMapper.createObjectNode()),new io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.Target("OCR","two","Two",objectMapper.createObjectNode()),new io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation.Target("OCR","three","Three",objectMapper.createObjectNode())));
        mockMvc.perform(get("/api/v1/file-parsing/tool-debug/capabilities").param("toolCode","fixture").param("toolVersion","2").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isOk()).andExpect(jsonPath("$.data.maximumInputBytes").value("1024"));
        mockMvc.perform(get("/api/v1/file-parsing/tool-debug/targets").param("kind","OCR").param("pageNo","2").param("pageSize","2").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value("3")).andExpect(jsonPath("$.data.items[0].targetId").value("three"));
    }
    @Test void ownerDenialIsForbiddenAndDoesNotExposeInternalFailure()throws Exception{
        when(service.query(any(),eq(44L))).thenThrow(new SecurityException("private source secret"));
        mockMvc.perform(get("/api/v1/file-parsing/tool-debug/runs/44").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("TOOL_DEBUG_ACCESS_DENIED"));
    }
    @Test void publicCustomerAndApiKeyCannotUseDebugRoutes()throws Exception{
        mockMvc.perform(get("/api/v1/file-parsing/tool-debug/runs/44")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/file-parsing/tool-debug/runs/44").header(HttpHeaders.AUTHORIZATION,bearer(customerContext()))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/file-parsing/tool-debug/runs/44").header("X-Api-Key","controlled-test-key")).andExpect(status().isForbidden());verifyNoInteractions(service);
    }
}
