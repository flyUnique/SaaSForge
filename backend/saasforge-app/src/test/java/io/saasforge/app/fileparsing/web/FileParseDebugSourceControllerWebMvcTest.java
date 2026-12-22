package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseService;
import io.saasforge.fileparsing.application.debug.FileParseDebugRunService;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceSelectionQuery;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceSelectionViews;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;
import java.util.List;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

@WebMvcTest(controllers={FileParseDebugSourceController.class,FileParseDebugRunController.class},properties={"saasforge.auth.token-secret=file-parse-source-web-test-secret-with-enough-length","saasforge.auth.token-ttl=30m"})
class FileParseDebugSourceControllerWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean FileParseDebugSourceSelectionQuery queries;
    @MockitoBean FileParseDebugCaseService cases;
    @MockitoBean FileParseDebugRunService runs;
    @Test void sourceAndLifecycleReadsRequireAuthenticatedSysUserAndExistingReadCapability() throws Exception {
        mockMvc.perform(get("/api/v1/file-parsing/debug/sources/42/roots?mode=RULE_REPLAY")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/file-parsing/debug/sources/42/roots?mode=RULE_REPLAY").header(HttpHeaders.AUTHORIZATION,bearer(customerContext()))).andExpect(status().isForbidden());
        when(authorizationPort.authorize(any(),any())).thenReturn(io.saasforge.security.PermissionDecision.denied("DENIED","Denied"));
        mockMvc.perform(get("/api/v1/file-parsing/debug/sources/42/roots/root/items?mode=PARSE_COMPARE").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/file-parsing/debug/revisions/43/lifecycle").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isForbidden());
        verifyNoInteractions(queries,cases);
    }
    @Test void preciseIdsPaginationAndCurrentContextAreNotOverriddenByClientActorOrApp() throws Exception {
        when(queries.roots(any(),eq(42L),eq(FileParseDebugRecords.Mode.RULE_REPLAY),eq(0L),eq(20))).thenReturn(
                new FileParseDebugSourceSelectionViews.Roots(42L,FileParseDebugRecords.Mode.RULE_REPLAY,List.of(),9007199254740993L,true,true,"METADATA_ONLY"));
        mockMvc.perform(get("/api/v1/file-parsing/debug/sources/42/roots?mode=RULE_REPLAY&actorId=999&appId=999&tenantId=999").header(HttpHeaders.AUTHORIZATION,bearer()))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.data.requestId").value("42")).andExpect(jsonPath("$.data.nextAfterId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.requiresAdmission").value(true));
        var ctx=org.mockito.ArgumentCaptor.forClass(io.saasforge.security.SecurityContext.class);
        verify(queries).roots(ctx.capture(),eq(42L),eq(FileParseDebugRecords.Mode.RULE_REPLAY),eq(0L),eq(20));
        org.assertj.core.api.Assertions.assertThat(ctx.getValue().appId()).isEqualTo(adminContext().appId());
        org.assertj.core.api.Assertions.assertThat(ctx.getValue().actor().actorId()).isEqualTo(adminContext().actor().actorId());
    }
    @Test void lifecycleUsesActualActionFactsAndOwningCaseVersionStrings() throws Exception {
        when(cases.lifecycle(any(),eq(43L))).thenReturn(new FileParseDebugRecords.RevisionLifecycle(43L,44L,true,
                java.time.Instant.parse("2026-10-28T00:00:00Z"),9007199254740993L,false,45L,false));
        mockMvc.perform(get("/api/v1/file-parsing/debug/revisions/43/lifecycle").header(HttpHeaders.AUTHORIZATION,bearer()))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.data.isRetired").value(true)).andExpect(jsonPath("$.data.caseVersion").value("9007199254740993"))
                .andExpect(jsonPath("$.data.currentRevisionId").value("45")).andExpect(jsonPath("$.data.actionVersion").doesNotExist());
    }
    @Test void invalidCatalogPagesFailBeforeService() throws Exception {
        for(String path:List.of("/roots?mode=RULE_REPLAY&limit=101","/roots?mode=UNKNOWN","/roots?mode=RULE_REPLAY&afterId=-1",
                "/roots/root/items?mode=RULE_REPLAY&pageOffset=20001")) {
            mockMvc.perform(get("/api/v1/file-parsing/debug/sources/42"+path).header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(queries);
    }
}
