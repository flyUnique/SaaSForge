package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.fileparsing.application.toolflow.query.FileParseProjectionFlowQueryService;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.security.SecurityContext;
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

@WebMvcTest(controllers=FileParseProjectionFlowController.class,properties={"saasforge.auth.token-secret=projection-read-test-secret-with-at-least-thirty-two-bytes","saasforge.auth.token-ttl=30m"})
class FileParseProjectionFlowControllerWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean FileParseProjectionFlowQueryService service;
    static final String BASE="/api/v1/file-parsing/requests/100/stages/400/projections";
    static final FileParseProjectionFlowQueryService.Owner OWNER=new FileParseProjectionFlowQueryService.Owner(100L,400L,41L,FileParseStageCode.CLEAN);
    @Test void metadataUsesActualReceiptAndGroupIdsAndTheExistingPagedContract() throws Exception {
        var row=new FileParseProjectionFlowQueryService.Summary(OWNER,"PURE_REPLAY","second","a".repeat(64),"b".repeat(64),"c".repeat(64),"d".repeat(64),1,0,0,1);
        when(service.production(any(),eq(100L),eq(400L),any())).thenReturn(new FileParseFlowViews.FlowPage<>(List.of(row),1,1,20));
        mockMvc.perform(get(BASE).header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value("1")).andExpect(jsonPath("$.data.items[0].owner.receiptId").value("400"))
                .andExpect(jsonPath("$.data.items[0].owner.groupId").value("41")).andExpect(jsonPath("$.data.items[0].purpose").value("PURE_REPLAY"))
                .andExpect(jsonPath("$.data.items[0].flowRunId").doesNotExist()).andExpect(jsonPath("$.data.items[0].attemptId").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].value").doesNotExist());
    }
    @Test void protectedOutputUsesNoStoreAndIndependentCurrentAccess() throws Exception {
        when(service.readOutput(any(),eq(OWNER))).thenReturn(FileParseFlowViews.AuthorizedFlowBody.json(objectMapper.readTree("{\"candidate\":\"controlled\"}")));
        mockMvc.perform(get(BASE+"/41/CLEAN/output").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL,"no-store")).andExpect(jsonPath("$.data.value.candidate").value("controlled"));
        when(service.readOutput(any(),eq(OWNER))).thenThrow(new ApplicationException(ErrorType.FORBIDDEN,"FILE_PARSE_PROJECTION_FORBIDDEN","FILE_PARSE_PROJECTION_FORBIDDEN"));
        mockMvc.perform(get(BASE+"/41/CLEAN/output").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isForbidden()).andExpect(jsonPath("$.data").isEmpty());
    }
    @Test void evidenceUsesActualRetainedOrdinalsAndSeparateProtectedBodyRoutes() throws Exception {
        var kind=FileParseProjectionFlowQueryService.EvidenceKind.INVOCATION;
        var evidence=new FileParseProjectionFlowQueryService.Evidence(kind,0,"a".repeat(64),"b".repeat(64),120,true);
        when(service.evidence(any(),eq(OWNER),eq(kind),any())).thenReturn(new FileParseFlowViews.FlowPage<>(List.of(evidence),1,1,20));
        mockMvc.perform(get(BASE+"/41/CLEAN/evidence/INVOCATION").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].index").value(0)).andExpect(jsonPath("$.data.items[0].value").doesNotExist());
        when(service.readEvidence(any(),eq(OWNER),eq(kind),eq(0))).thenReturn(FileParseFlowViews.AuthorizedFlowBody.json(objectMapper.readTree("{\"retained\":true}")));
        mockMvc.perform(get(BASE+"/41/CLEAN/evidence/INVOCATION/0/body").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL,"no-store")).andExpect(jsonPath("$.data.value.retained").value(true));
        when(service.readEvidence(any(),eq(OWNER),eq(kind),eq(0))).thenThrow(new ApplicationException(ErrorType.FORBIDDEN,"FILE_PARSE_PROJECTION_FORBIDDEN","FILE_PARSE_PROJECTION_FORBIDDEN"));
        mockMvc.perform(get(BASE+"/41/CLEAN/evidence/INVOCATION/0/body").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isForbidden());
    }
    @Test void evidenceRejectsUnknownKindsAndNonCanonicalOrUnboundedOrdinalsBeforeService() throws Exception {
        for(String suffix:List.of("UNKNOWN","INVOCATION/-1/body","INVOCATION/00/body","INVOCATION/100000/body"))
            mockMvc.perform(get(BASE+"/41/CLEAN/evidence/"+suffix).header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isBadRequest());
        mockMvc.perform(get(BASE+"/41/CLEAN/evidence/INVOCATION").param("pageSize","101").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
    @Test void invalidIdsPagesOrNonPureStagesFailBeforeTheService() throws Exception {
        mockMvc.perform(get(BASE).param("pageSize","101").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isBadRequest());
        for(String path:List.of(BASE.replace("/400/","/01/"),BASE+"/0/CLEAN/structure",BASE+"/41/NORMALIZE/structure"))
            mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
    @Test void applicationScopeComesFromTheActualAuthenticatedSession() throws Exception {
        var first=adminContext();var second=new SecurityContext(first.tenantContext(),new io.saasforge.security.AppContext(2L,"app-two","App Two",0L),first.tenantIds(),first.actor(),
                first.roleCodes(),first.permissionCodes(),first.dataScopes(),first.primaryOrgId(),first.orgIds(),first.positionIds(),first.traceId(),first.authMethod(),first.sessionId(),first.executionReference());
        when(service.production(any(),any(),any(),any())).thenReturn(new FileParseFlowViews.FlowPage<>(List.of(),0,1,20));
        mockMvc.perform(get(BASE).param("sourceAppId","1").header(HttpHeaders.AUTHORIZATION,bearer(second))).andExpect(status().isOk());
        var context=ArgumentCaptor.forClass(SecurityContext.class);verify(service).production(context.capture(),eq(100L),eq(400L),any());assertThat(context.getValue().appId()).isEqualTo(2L);
    }
}
