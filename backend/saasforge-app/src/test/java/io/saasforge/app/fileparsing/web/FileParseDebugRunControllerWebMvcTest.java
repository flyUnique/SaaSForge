package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseService;
import io.saasforge.fileparsing.application.debug.FileParseDebugRunService;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import java.util.List;
import java.time.Instant;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers=FileParseDebugRunController.class, properties={"saasforge.auth.token-secret=file-parse-debug-run-web-test-secret-with-enough-length","saasforge.auth.token-ttl=30m"})
class FileParseDebugRunControllerWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean FileParseDebugRunService runs;
    @MockitoBean FileParseDebugCaseService cases;
    @Test void currentRevisionRetirementReturnsExplicitConflictInsteadOfInternalError() throws Exception {
        org.mockito.Mockito.doThrow(new io.saasforge.error.ApplicationException(
                io.saasforge.error.ErrorType.CONFLICT,"DEBUG_CURRENT_REVISION_REQUIRES_ARCHIVE",
                "当前版本不能单独退役，请归档所属样本。"))
                .when(cases).retire(any(),eq(44L),eq(3L));
        mockMvc.perform(post("/api/v1/file-parsing/debug/revisions/44/retire")
                        .header(HttpHeaders.AUTHORIZATION,bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":\"3\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DEBUG_CURRENT_REVISION_REQUIRES_ARCHIVE"))
                .andExpect(jsonPath("$.message").value("当前版本不能单独退役，请归档所属样本。"));
    }
    @Test void caseCreateUsesCurrentSessionAndStringsEvenWhenBodyClaimsActor() throws Exception {
        when(cases.create(any(),any())).thenAnswer(call -> {
            io.saasforge.security.SecurityContext current=call.getArgument(0);
            org.assertj.core.api.Assertions.assertThat(current.actor().actorId()).isEqualTo(1001L);
            org.assertj.core.api.Assertions.assertThat(current.appId()).isEqualTo(1L);
            return new FileParseDebugRecords.CaseRecord(9007199254740999L,new FileParseDebugRecords.Scope(1L,1L),"golden","Golden",List.of(),null,false,1001L,1001L,0,Instant.EPOCH,Instant.EPOCH);
        });
        mockMvc.perform(post("/api/v1/file-parsing/debug/cases").header(HttpHeaders.AUTHORIZATION,bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"golden\",\"description\":\"Golden\",\"tags\":[],\"actorId\":\"999\",\"appId\":\"999\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.caseId").value("9007199254740999"));
    }
    @Test void missingBearerCannotReadRun() throws Exception {
        mockMvc.perform(get("/api/v1/file-parsing/debug/runs/42")).andExpect(status().isUnauthorized());
        verifyNoInteractions(runs,cases);
    }
    @Test void runCaseResponseNeverExposesLeaseOrNumericInternalIds() throws Exception {
        when(runs.metadataCases(any(),eq(42L))).thenReturn(List.of(new FileParseDebugRecords.RunCase(43L,new FileParseDebugRecords.Scope(1L,1L),42L,0,44L,
                FileParseDebugRecords.CaseState.PENDING,0,null,null,null,null,null,null,null,0,null,null)));
        mockMvc.perform(get("/api/v1/file-parsing/debug/runs/42/cases").header(HttpHeaders.AUTHORIZATION,bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].runCaseId").value("43"))
                .andExpect(jsonPath("$.data[0].revisionId").value("44")).andExpect(jsonPath("$.data[0].leaseToken").doesNotExist());
    }
    @Test void resultAvailabilityUsesPublishedResultReferencesRatherThanTechnicalStagingBytes() throws Exception {
        var scope = new FileParseDebugRecords.Scope(1L, 1L);
        when(runs.metadataCases(any(), eq(42L))).thenReturn(List.of(
                new FileParseDebugRecords.RunCase(43L, scope, 42L, 0, 44L,
                        FileParseDebugRecords.CaseState.ERROR, 1, null, null, null, null,
                        null, null, null, 1282, null, "DEBUG_FLOW_EXECUTION_FAILED"),
                new FileParseDebugRecords.RunCase(45L, scope, 42L, 1, 44L,
                        FileParseDebugRecords.CaseState.ERROR, 1, null, null, null, null,
                        "output", "a".repeat(64), "diff", 1500, "b".repeat(64), "QUALITY_REJECTED"),
                new FileParseDebugRecords.RunCase(46L, scope, 42L, 2, 44L,
                        FileParseDebugRecords.CaseState.ERROR, 1, null, null, null, null,
                        "output", "a".repeat(64), null, 1500, null, "DEBUG_PARTIAL_RESULT")));
        mockMvc.perform(get("/api/v1/file-parsing/debug/runs/42/cases")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].outputBytes").value("1282"))
                .andExpect(jsonPath("$.data[0].resultAvailable").value(false))
                .andExpect(jsonPath("$.data[1].resultAvailable").value(true))
                .andExpect(jsonPath("$.data[2].resultAvailable").value(false))
                .andExpect(jsonPath("$.data[1].outputFileCode").doesNotExist())
                .andExpect(jsonPath("$.data[1].outputDigest").doesNotExist());
    }
    @Test void unpublishedResultsReturnAnExplicitConflictForBothResultEndpoints() throws Exception {
        when(runs.read(any(), eq(42L), eq(43L), anyBoolean())).thenThrow(
                new io.saasforge.error.ApplicationException(io.saasforge.error.ErrorType.CONFLICT,
                        "DEBUG_RESULT_NOT_AVAILABLE", "此执行项尚未生成评估结果，请查看运行状态与错误原因。"));
        for (String body : List.of("output", "diff")) {
            mockMvc.perform(get("/api/v1/file-parsing/debug/runs/42/cases/43/" + body)
                            .header(HttpHeaders.AUTHORIZATION, bearer()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("DEBUG_RESULT_NOT_AVAILABLE"))
                    .andExpect(jsonPath("$.message").value("此执行项尚未生成评估结果，请查看运行状态与错误原因。"));
        }
    }
    @Test void currentCapabilityDenialAndCustomerCannotReadResults() throws Exception {
        when(authorizationPort.authorize(any(),any())).thenReturn(io.saasforge.security.PermissionDecision.denied("DENIED","Denied"));
        mockMvc.perform(get("/api/v1/file-parsing/debug/runs/42").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/file-parsing/debug/runs/42").header(HttpHeaders.AUTHORIZATION,bearer(customerContext()))).andExpect(status().isForbidden());
        verifyNoInteractions(runs,cases);
    }

    @Test void nestedSourceIdsAreStringsAndExpectedUserNumbersRemainNumbers() throws Exception {
        var json=new tools.jackson.databind.json.JsonMapper();
        var revision=new FileParseDebugRecords.Revision(44L,new FileParseDebugRecords.Scope(1L,1L),43L,1,null,9007199254740998L,
                json.createObjectNode(),"a".repeat(64),"expected","b".repeat(64),io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact(),1001L,Instant.EPOCH);
        var frozen=org.mockito.Mockito.mock(io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.class);
        when(frozen.selection()).thenReturn(new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection(9007199254740998L,List.of(
                new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection.Root(9007199254740997L,"root",List.of(9007199254740996L),List.of(9007199254740995L)))));
        var selectedSource=frozen.selection();
        when(cases.revisionDetail(any(),eq(44L))).thenReturn(new FileParseDebugCaseService.RevisionDetail(revision,selectedSource));
        when(cases.readExpected(any(),eq(44L))).thenReturn(json.readTree("{\"id\":42,\"amount\":1.25}"));
        mockMvc.perform(get("/api/v1/file-parsing/debug/revisions/44").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.source.sourceRequestId").value("9007199254740998"))
                .andExpect(jsonPath("$.data.source.roots[0].groupId").value("9007199254740997"))
                .andExpect(jsonPath("$.data.source.roots[0].pageArtifactIds[0]").value("9007199254740996"));
        mockMvc.perform(get("/api/v1/file-parsing/debug/revisions/44/expected").header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").isNumber()).andExpect(jsonPath("$.data.amount").value(1.25));
    }

    @Test void outputDiffAndExpectedKeepExactNumericDecimals() throws Exception {
        String body="{\"amount\":9007199254740993.01,\"nested\":{\"fraction\":0.12345678901234567890123456789},\"id\":42}";
        var strict=io.saasforge.common.json.JsonContractSupport.strictMapper();
        when(runs.read(any(),eq(42L),eq(43L),org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        when(cases.readExpected(any(),eq(44L))).thenReturn(strict.readTree(body));
        for(String path:List.of("runs/42/cases/43/output","runs/42/cases/43/diff","revisions/44/expected")) {
            var response=mockMvc.perform(get("/api/v1/file-parsing/debug/"+path).header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            var data=strict.readTree(response).path("data");
            org.assertj.core.api.Assertions.assertThat(data.path("amount").isNumber()).isTrue();
            org.assertj.core.api.Assertions.assertThat(data.path("amount").decimalValue()).isEqualByComparingTo("9007199254740993.01");
            org.assertj.core.api.Assertions.assertThat(data.at("/nested/fraction").decimalValue()).isEqualByComparingTo("0.12345678901234567890123456789");
        }
    }
    @Test void appendHttpGoldenIsParsedLosslesslyBeforeApplicationCommand() throws Exception {
        var strict=io.saasforge.common.json.JsonContractSupport.strictMapper();
        var revision=new FileParseDebugRecords.Revision(44L,new FileParseDebugRecords.Scope(1L,1L),43L,1,null,45L,strict.createObjectNode(),"a".repeat(64),"expected","b".repeat(64),io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact(),1001L,Instant.EPOCH);
        var frozen=org.mockito.Mockito.mock(io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.class);
        when(frozen.selection()).thenReturn(new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection(45L,List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection.Root(null,null,List.of(46L),List.of()))));
        when(cases.frozen(revision)).thenReturn(frozen);
        when(cases.append(any(),eq(43L),any())).thenAnswer(call -> {
            io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Append command=call.getArgument(2);
            org.assertj.core.api.Assertions.assertThat(command.expected().path("amount").decimalValue()).isEqualByComparingTo("9007199254740993.01");
            return revision;
        });
        var assertions=strict.writeValueAsString(io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact());
        mockMvc.perform(post("/api/v1/file-parsing/debug/cases/43/revisions").header(HttpHeaders.AUTHORIZATION,bearer()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":0,\"source\":{\"sourceRequestId\":\"45\",\"roots\":[{\"groupId\":null,\"rootCode\":null,\"pageArtifactIds\":[\"46\"],\"replayArtifactIds\":[]}]},\"captureMode\":\"PARSE_COMPARE\",\"expected\":{\"amount\":9007199254740993.01},\"assertions\":"+assertions+"}"))
                .andExpect(status().isOk());
    }

    @Test void diffHttpPreservesCurrentKindFactsAndDoesNotInventThemForArchivedFiles() throws Exception {
        String current = "{\"schemaVersion\":\"file-parse-debug-diff/v2\",\"candidateGolden\":{\"status\":\"FAIL\",\"differences\":[{\"path\":\"/amount\",\"reason\":\"DECIMAL\",\"expected\":9007199254740993.01,\"actual\":9007199254740993.02,\"expectedKind\":\"NUMBER\",\"actualKind\":\"NUMBER\"}],\"truncated\":false,\"errorCode\":null}}";
        String archived = "{\"candidateGolden\":{\"status\":\"FAIL\",\"differences\":[{\"path\":\"/pages\",\"reason\":\"VALUE\",\"expected\":null,\"actual\":null}],\"truncated\":false,\"errorCode\":null}}";
        var strict = io.saasforge.common.json.JsonContractSupport.strictMapper();
        for (String source : List.of(current, archived)) {
            when(runs.read(any(), eq(42L), eq(43L), eq(true))).thenReturn(source.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var response = mockMvc.perform(get("/api/v1/file-parsing/debug/runs/42/cases/43/diff").header(HttpHeaders.AUTHORIZATION, bearer()))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            var actual = strict.readTree(response).path("data");
            org.assertj.core.api.Assertions.assertThat(actual).isEqualTo(strict.readTree(source));
        }
    }

    @Test void snapshotUsesOneAuthorizedReadAndStringIdsWithoutLeakingLeases() throws Exception {
        var scope=new FileParseDebugRecords.Scope(1L,1L);
        var run=new FileParseDebugRecords.Run(9007199254740999L,scope,FileParseDebugRecords.Mode.PARSE_COMPARE,
                FileParseDebugRecords.RunState.RUNNING,"snapshot","a".repeat(64),objectMapper.readTree("{\"cases\":[]}"),
                1001L,9007199254740998L,null,0,0,1,0,0,0,0,0,Instant.EPOCH,Instant.EPOCH.plusSeconds(60),null,null,null);
        var item=new FileParseDebugRecords.RunCase(9007199254740997L,scope,run.runId(),0,9007199254740996L,
                FileParseDebugRecords.CaseState.PENDING,0,null,null,null,null,null,null,null,0,null,null);
        when(runs.metadataSnapshot(any(),eq(run.runId()))).thenReturn(new FileParseDebugRunService.MetadataSnapshot(run,List.of(item)));
        mockMvc.perform(get("/api/v1/file-parsing/debug/runs/9007199254740999/snapshot").header(HttpHeaders.AUTHORIZATION,bearer()))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.data.run.runId").value("9007199254740999"))
                .andExpect(jsonPath("$.data.run.asyncJobId").value("9007199254740998"))
                .andExpect(jsonPath("$.data.cases[0].runCaseId").value("9007199254740997"))
                .andExpect(jsonPath("$.data.cases[0].revisionId").value("9007199254740996"))
                .andExpect(jsonPath("$.data.cases[0].leaseToken").doesNotExist());
        org.mockito.Mockito.verify(runs).metadataSnapshot(any(),eq(run.runId()));
        org.mockito.Mockito.verify(runs,org.mockito.Mockito.never()).query(any(),any());
        org.mockito.Mockito.verify(runs,org.mockito.Mockito.never()).cases(any(),any());
    }
    @Test void snapshotRetainsBearerCapabilityAndSourceDenial() throws Exception {
        String path="/api/v1/file-parsing/debug/runs/42/snapshot";
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION,bearer(customerContext()))).andExpect(status().isForbidden());
        when(authorizationPort.authorize(any(),any())).thenReturn(io.saasforge.security.PermissionDecision.denied("DENIED","Denied"));
        mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION,bearer())).andExpect(status().isForbidden());
        verifyNoInteractions(runs,cases);
    }

}
