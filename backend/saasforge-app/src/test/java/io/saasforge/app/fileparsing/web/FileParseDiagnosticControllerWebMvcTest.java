package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.fileparsing.application.query.FileParseDiagnosticQueryService;
import io.saasforge.fileparsing.application.query.FileParseDiagnosticViews;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;
import java.util.List;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers=FileParseDiagnosticController.class, properties={"saasforge.auth.token-secret=file-parse-diagnostic-web-test-secret-with-enough-length","saasforge.auth.token-ttl=30m"})
class FileParseDiagnosticControllerWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean FileParseDiagnosticQueryService diagnostics;
    @Test void timelineUsesStringIdsAndExposesOnlyExplicitFacts() throws Exception {
        when(diagnostics.debugTimeline(any(),eq(42L),eq(43L))).thenReturn(List.of(new FileParseDiagnosticViews.Timeline("OCR_CALL",9007199254740993L,
                null,"UNKNOWN",1,"TECHNICAL_CALL",null,null,null,9007199254740994L,null,null)));
        mockMvc.perform(get("/api/v1/file-parsing/debug/runs/42/cases/43/timeline").header(HttpHeaders.AUTHORIZATION,bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.entries[0].id").value("9007199254740993"))
                .andExpect(jsonPath("$.data.entries[0].relatedId").value("9007199254740994"))
                .andExpect(jsonPath("$.data.entries[0].state").value("UNKNOWN")).andExpect(jsonPath("$.data.entries[0].leaseToken").doesNotExist());
    }
    @Test void missingAuthenticationAndDeniedCapabilityNeverReadEvidence() throws Exception {
        mockMvc.perform(get("/api/v1/file-parsing/requests/42/diagnostics/43")).andExpect(status().isUnauthorized());
        when(authorizationPort.authorize(any(),any())).thenReturn(io.saasforge.security.PermissionDecision.denied("DENIED","Denied"));
        mockMvc.perform(get("/api/v1/file-parsing/debug/runs/42/cases/43/diagnostics").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/file-parsing/requests/42/diagnostics/43").header(HttpHeaders.AUTHORIZATION,bearer(customerContext()))).andExpect(status().isForbidden());
        verifyNoInteractions(diagnostics);
    }
    @Test void failureHistorySerializesBothNativeReceiptReferencesAsStringIds() throws Exception {
        var fact=new io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence(55L,1L,1L,42L,44L,"root",1L,2,"a".repeat(64),
                9007199254740993L,9007199254740994L,45L,46L,47L,"a".repeat(64),"b".repeat(64),"c".repeat(64),
                java.time.Instant.parse("2026-10-28T01:00:00Z"),"FIELD_MISSING",false,"STANDARD","file-parse-unit:44:1:2");
        when(diagnostics.failureHistory(any(),eq(42L),eq("root"),eq(0L),eq(100))).thenReturn(new FileParseDiagnosticViews.FailureHistory(List.of(fact),55L,false));
        mockMvc.perform(get("/api/v1/file-parsing/requests/42/failed-diagnostics?rootCode=root").header(HttpHeaders.AUTHORIZATION,bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.entries[0].stageReceiptId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.entries[0].rawStageReceiptId").value("9007199254740994"))
                .andExpect(jsonPath("$.data.entries[0].generation").value("1"));
    }
    @Test void sourceBodyUsesIndependentProtectedNoStoreRead() throws Exception {
        when(diagnostics.debugSource(any(),eq(42L),eq(43L),eq(44L))).thenReturn(new FileParseDiagnosticViews.Body("image/png",new byte[]{1,2,3}));
        mockMvc.perform(get("/api/v1/file-parsing/debug/runs/42/cases/43/sources/44/content").header(HttpHeaders.AUTHORIZATION,bearer()))
                .andExpect(status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("X-Content-Type-Options","nosniff"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().bytes(new byte[]{1,2,3}));
    }
    @Test void ordinaryReceiptDiagnosticsSerializeActualNullUnitIdentityAndReceiptLocation() throws Exception {
        var context=new FileParseDiagnosticViews.Context(null,"stage:EXTRACT/receipt:9007199254740993","SUCCEEDED",null,null,null,2);
        when(diagnostics.production(any(),eq(42L),eq(43L),any())).thenReturn(new FileParseDiagnosticViews.Page(2,"layout-diagnostics-v2",List.of(),0,100,false,false,List.of(),List.of(context)));
        mockMvc.perform(get("/api/v1/file-parsing/requests/42/diagnostics/43").header(HttpHeaders.AUTHORIZATION,bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.contexts[0].rootCode").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.contexts[0].unitId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.contexts[0].generation").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.contexts[0].location").value("stage:EXTRACT/receipt:9007199254740993"))
                .andExpect(jsonPath("$.data.contexts[0].attempt").value(2));
    }
    @Test void invalidPagingDoesNotReachApplicationService() throws Exception {
        mockMvc.perform(get("/api/v1/file-parsing/debug/runs/42/cases/43/diagnostics?limit=101").header(HttpHeaders.AUTHORIZATION,bearer()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/file-parsing/debug/runs/42/cases/43/timeline?limit=101").header(HttpHeaders.AUTHORIZATION,bearer()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(diagnostics);
    }
}
