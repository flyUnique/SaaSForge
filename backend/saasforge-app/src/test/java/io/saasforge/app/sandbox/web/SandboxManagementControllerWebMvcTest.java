package io.saasforge.app.sandbox.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.sandbox.application.SandboxOperationView;
import io.saasforge.sandbox.application.management.SandboxManagementPage;
import io.saasforge.sandbox.application.management.SandboxManagementQueryService;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationOrigin;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = SandboxManagementController.class, properties = "saasforge.sandbox.enabled=true")
class SandboxManagementControllerWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean
    private SandboxManagementQueryService service;

    @Test
    void operationsExposeTheirVersionAsStringAndUseTrustedScope() throws Exception {
        when(service.operations(any(), eq(101L), eq("400"), eq(20)))
                .thenReturn(new SandboxManagementPage<>(List.of(operation()), "301"));
        mockMvc.perform(get("/api/v1/sandboxes/101/operations").param("cursor", "400")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].operationId").value("301"))
                .andExpect(jsonPath("$.data.items[0].versionNo").value("7"))
                .andExpect(jsonPath("$.data.items[0].origin.actorType").value("SYS_USER"))
                .andExpect(jsonPath("$.data.items[0].origin.actorId").value("99"))
                .andExpect(jsonPath("$.data.items[0].origin.reason").value("任务已取消"))
                .andExpect(jsonPath("$.data.nextCursor").value("301"));
        var scope = ArgumentCaptor.forClass(SandboxRuntimeScope.class);
        verify(service).operations(scope.capture(), eq(101L), eq("400"), eq(20));
        assertThat(scope.getValue().sourceAppId()).isEqualTo(1L);
    }

    @Test
    void reconcilePassesOperationVersionAndRequiresItsOwnPermission() throws Exception {
        when(service.reconcile(any(), any(), eq(101L), eq(301L), eq(7L))).thenReturn(operation());
        mockMvc.perform(post("/api/v1/sandboxes/101/operations/301/reconcile")
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersionNo\":\"7\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.versionNo").value("7"));
        verify(service).reconcile(any(), any(), eq(101L), eq(301L), eq(7L));
    }

    @Test
    void missingInstanceInChildQueriesReturnsNotFoundRatherThanServerError() throws Exception {
        var failure = new io.saasforge.sandbox.core.runtime.SandboxException(new io.saasforge.sandbox.core.runtime.SandboxError(
                "SANDBOX_INSTANCE_NOT_FOUND", io.saasforge.sandbox.core.runtime.SandboxErrorCategory.PERMANENT,
                "Sandbox instance was not found", false));
        when(service.processes(any(), eq(101L), any(), eq(20))).thenThrow(failure);
        when(service.events(any(), eq(101L), any(), eq(20))).thenThrow(failure);
        mockMvc.perform(get("/api/v1/sandboxes/101/processes").header("Authorization", bearer())).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/sandboxes/101/events").header("Authorization", bearer())).andExpect(status().isNotFound());
    }

    @Test
    void deniesOperationListingWithoutReadPermission() throws Exception {
        when(authorizationPort.authorize(any(), any())).thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "denied"));
        mockMvc.perform(get("/api/v1/sandboxes/101/operations").header("Authorization", bearer()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    private static SandboxOperationView operation() {
        return new SandboxOperationView(301L, 101L, SandboxOperationType.PROCESS_WAIT, SandboxOperationStatus.UNKNOWN,
                "wait-301", "sha256:" + "a".repeat(64), Optional.empty(), Instant.EPOCH, Instant.EPOCH, 7L,
                Optional.of(new SandboxOperationOrigin("SYS_USER", 99L, null, "任务已取消")));
    }
}
