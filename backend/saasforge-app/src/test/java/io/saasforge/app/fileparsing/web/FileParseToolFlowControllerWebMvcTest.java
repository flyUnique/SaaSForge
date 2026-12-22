package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowQueryService;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.AuthorizedFlowBody;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowNodeView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowOwnerQuery;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPage;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.SecurityContext;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {FileParseToolFlowController.class, FileParseDebugToolFlowController.class}, properties = {
        "saasforge.auth.token-secret=flow-read-test-secret-with-at-least-thirty-two-bytes", "saasforge.auth.token-ttl=30m"})
class FileParseToolFlowControllerWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean FileParseFlowQueryService service;
    static final String NODES = "/api/v1/file-parsing/requests/100/flows/200/nodes";

    @Test void frozenShapeAndDecisionEvidenceUseExactOwnerRoutesAndNoStoreForBodies() throws Exception {
        var shape = new io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowStructure("a".repeat(64), List.of(
                new io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowStructureNode("root", "body", null,
                        FileParseFlowNodeDefinition.Kind.TOOL, "test.read", "1")));
        when(service.structure(any(), any())).thenReturn(shape);
        var body = AuthorizedFlowBody.json(io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("{\"evaluated\":true}"));
        when(service.readDecisionEvidence(any(), any(), eq(301L))).thenReturn(body);
        for (String base : List.of("/api/v1/file-parsing/requests/100/flows/200", "/api/v1/file-parsing/debug/runs/700/cases/710/flows/200")) {
            mockMvc.perform(get(base + "/structure").header(HttpHeaders.AUTHORIZATION, bearer()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.nodes[0].logicalId").value("root"));
            mockMvc.perform(get(base + "/decisions/301/evidence").header(HttpHeaders.AUTHORIZATION, bearer()))
                    .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                    .andExpect(jsonPath("$.data.value.evaluated").value(true));
        }
        verify(service).structure(any(), eq(FlowOwnerQuery.production(100L,200L)));
        verify(service).structure(any(), eq(FlowOwnerQuery.debug(700L,710L,200L)));
    }
    @Test void safeNodesUseExistingPagedWrapperAndCanonicalStringIds() throws Exception {
        var now = Instant.parse("2026-10-31T00:00:00Z");
        var node = new FlowNodeView(201L, null, "body", null, FileParseFlowNodeDefinition.Kind.TOOL, FileParseFlowNodeState.READY,
                0, 901L, null, null, null, null, null, null, now, now);
        when(service.pageNodes(any(), any(), any(), any())).thenReturn(new FlowPage<>(List.of(node), 1, 1, 20));
        mockMvc.perform(get(NODES).header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].nodeId").value("201"))
                .andExpect(jsonPath("$.data.items[0].currentJobId").value("901"))
                .andExpect(jsonPath("$.data.pageNo").value(1)).andExpect(jsonPath("$.data.total").value("1"))
                .andExpect(jsonPath("$.data.items[0].leaseToken").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].outputPayload").doesNotExist());
        var authorization = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, org.mockito.Mockito.atLeastOnce()).authorize(any(), authorization.capture());
        assertThat(authorization.getAllValues().getLast().permissionCode()).isEqualTo("file-parsing:request:read");
    }
    @Test void bodyIsSeparatelyAuthorizedAndNeverCached() throws Exception {
        when(service.pageNodes(any(), any(), any(), any())).thenReturn(new FlowPage<>(List.of(), 0, 1, 20));
        mockMvc.perform(get(NODES).header(HttpHeaders.AUTHORIZATION, bearer())).andExpect(status().isOk());
        when(service.readOutput(any(), any(), any())).thenThrow(new ApplicationException(ErrorType.FORBIDDEN, "BODY_DENIED", "BODY_DENIED"));
        mockMvc.perform(get(NODES + "/201/output").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.data").isEmpty());
        org.mockito.Mockito.doReturn(AuthorizedFlowBody.json(objectMapper.readTree("{\"value\":\"controlled body\"}")))
                .when(service).readOutput(any(), any(), any());
        mockMvc.perform(get(NODES + "/201/output").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.value.value").value("controlled body"));
    }
    @Test void badPagingOrNonCanonicalIdsAreRejectedBeforeQuerying() throws Exception {
        mockMvc.perform(get(NODES).param("pageSize", "101").header(HttpHeaders.AUTHORIZATION, bearer())).andExpect(status().isBadRequest());
        for (String invalid : List.of("0", "01", "1e2", "1.5")) {
            mockMvc.perform(get(NODES.replace("/200/", "/" + invalid + "/")).header(HttpHeaders.AUTHORIZATION, bearer()))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }
    @Test void missingOrForeignOwnerReturns404AndNoBody() throws Exception {
        when(service.pageNodes(any(), any(), any(), any())).thenThrow(new ApplicationException(ErrorType.NOT_FOUND,
                "FILE_PARSE_FLOW_NOT_FOUND", "FILE_PARSE_FLOW_NOT_FOUND"));
        mockMvc.perform(get(NODES).header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.data").isEmpty());
    }
    @Test void rbacDenialDoesNotReachTheFlowService() throws Exception {
        when(authorizationPort.authorize(any(), any())).thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(get(NODES).header(HttpHeaders.AUTHORIZATION, bearer())).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }
    @Test void goldenRouteUsesItsActualRunCaseAndOwnReadPermission() throws Exception {
        when(service.pageNodes(any(), any(), any(), any())).thenReturn(new FlowPage<>(List.of(), 0, 1, 20));
        mockMvc.perform(get("/api/v1/file-parsing/debug/runs/700/cases/710/flows/200/nodes")
                        .header(HttpHeaders.AUTHORIZATION, bearer())).andExpect(status().isOk());
        verify(service).pageNodes(any(), eq(FlowOwnerQuery.debug(700L, 710L, 200L)), any(), any());
        var authorization = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, org.mockito.Mockito.atLeastOnce()).authorize(any(), authorization.capture());
        assertThat(authorization.getAllValues().getLast().permissionCode()).isEqualTo("file-parsing:debug-result:read");
    }
    @Test void appComesFromTheAuthenticatedSession() throws Exception {
        var first = adminContext();
        var second = new SecurityContext(first.tenantContext(), new AppContext(2L, "app-two", "App Two", 0L), first.tenantIds(), first.actor(),
                first.roleCodes(), first.permissionCodes(), first.dataScopes(), first.primaryOrgId(), first.orgIds(), first.positionIds(),
                first.traceId(), first.authMethod(), first.sessionId(), first.executionReference());
        when(service.pageNodes(any(), any(), any(), any())).thenReturn(new FlowPage<>(List.of(), 0, 1, 20));
        mockMvc.perform(get(NODES).header(HttpHeaders.AUTHORIZATION, bearer(second))).andExpect(status().isOk());
        var context = ArgumentCaptor.forClass(SecurityContext.class);
        verify(service).pageNodes(context.capture(), any(), any(), any());
        assertThat(context.getValue().appId()).isEqualTo(2L);
    }
}
