package io.saasforge.app.sandbox.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.sandbox.application.SandboxOperationView;
import io.saasforge.sandbox.application.management.SandboxInteractionRequests;
import io.saasforge.sandbox.application.management.SandboxInteractionService;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = SandboxInteractionController.class, properties = "saasforge.sandbox.enabled=true")
class SandboxInteractionControllerWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean
    private SandboxInteractionService service;

    @Test
    void fileActionsForwardTrustedContextAndStringIdentifiers() throws Exception {
        when(service.file(any(), eq(101L), any())).thenReturn(operation());
        mockMvc.perform(post("/api/v1/sandboxes/101/files/actions").header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"READ\",\"path\":\"result.txt\",\"offset\":\"0\",\"maxBytes\":65536,\"idempotencyKey\":\"read-1\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.operationId").value("301"));
        var context = ArgumentCaptor.forClass(SecurityContext.class);
        var request = ArgumentCaptor.forClass(SandboxInteractionRequests.File.class);
        verify(service).file(context.capture(), eq(101L), request.capture());
        assertThat(context.getValue().appId()).isEqualTo(1L);
        assertThat(context.getValue().actor().actorId()).isEqualTo(1001L);
        assertThat(context.getValue().sessionId()).isPositive();
        assertThat(request.getValue().offset()).isZero();
    }

    @Test
    void pendingResultsAreNoStoreAndDoNotInventPayloads() throws Exception {
        when(service.result(any(), eq(101L), eq(301L))).thenReturn(new SandboxInteractionService.Result(operation(), null));
        mockMvc.perform(get("/api/v1/sandboxes/101/operations/301/result").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.operation.operationId").value("301"))
                .andExpect(jsonPath("$.data.result").doesNotExist());
    }

    @Test
    void deniesUnprivilegedAndCustomerOperationRequests() throws Exception {
        when(authorizationPort.authorize(any(), any())).thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "denied"));
        mockMvc.perform(get("/api/v1/sandboxes/101/operations/301/result").header("Authorization", bearer()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/sandboxes/101/operations/301/result").header("Authorization", bearer(customerContext())))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    private static SandboxOperationView operation() {
        return new SandboxOperationView(301L, 101L, SandboxOperationType.FILE_READ, SandboxOperationStatus.PENDING,
                "read-1", "sha256:" + "a".repeat(64), Optional.empty(), Instant.EPOCH, Instant.EPOCH, 0L, Optional.empty());
    }
}
