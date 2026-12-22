package io.saasforge.app.fileparsing.web;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.fileparsing.application.profile.FileParseProfileDetailView;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.profile.FileParseProfileSummaryView;
import io.saasforge.fileparsing.application.profile.FileParseProfileValidationResult;
import io.saasforge.fileparsing.application.profile.FileParseProfileVersionView;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.business.FileParseSummaryColumn;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = FileParseProfileController.class,
        properties = {
                "saasforge.auth.token-secret=file-parse-profile-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class FileParseProfileControllerWebMvcTest extends AbstractWebMvcSliceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @MockitoBean
    private FileParseProfileManagementApplicationService service;

    @MockitoBean
    private io.saasforge.fileparsing.application.toolflow.query.FileParseFlowAuthoringService authoring;

    private static String flowPreviewBody() {
        return """
                {"flow":{"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"inspect",
                "tool":{"code":"test.inspect","version":"1"},"inputs":{},"parameters":{},"retry":{"maxAttempts":1}}}}
                """;
    }

    @Test
    void pureFlowPreviewUsesTheCurrentProfileDraftAndWritePermission() throws Exception {
        when(authoring.preview(any(), eq("parse"), eq(FileParseStageCode.EXTRACT), any())).thenReturn(
                new io.saasforge.fileparsing.application.toolflow.query.FileParseFlowAuthoringService.AuthoringPreview(500L, 0, null));
        mockMvc.perform(post("/api/v1/file-parsing/profiles/parse/draft/tool-flows/EXTRACT/preview")
                        .header(HttpHeaders.AUTHORIZATION, bearer()).contentType(MediaType.APPLICATION_JSON).content(flowPreviewBody()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.profileVersionId").value("500"))
                .andExpect(jsonPath("$.data.rowVersionNo").value("0"));
        var authorization = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, org.mockito.Mockito.atLeastOnce()).authorize(any(), authorization.capture());
        assertThat(authorization.getAllValues().getLast().permissionCode()).isEqualTo("file-parsing:profile:write");
        verifyNoInteractions(service);
    }

    @Test
    void previewRejectsClientScopeFrozenProofAndNumericContractVersionsBeforeCompilation() throws Exception {
        for (String field : List.of("appId", "tenantId", "actorId", "frozenFlow")) {
            var body = (tools.jackson.databind.node.ObjectNode) objectMapper.readTree(flowPreviewBody());
            body.put(field, "999");
            mockMvc.perform(post("/api/v1/file-parsing/profiles/parse/draft/tool-flows/EXTRACT/preview")
                            .header(HttpHeaders.AUTHORIZATION, bearer()).contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(post("/api/v1/file-parsing/profiles/parse/draft/tool-flows/EXTRACT/preview")
                        .header(HttpHeaders.AUTHORIZATION, bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content(flowPreviewBody().replace("\"version\":\"1\"", "\"version\":1")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(authoring, service);
    }


    @Test
    void listsProfilesWithSysUserBearerAndReadPermission() throws Exception {
        when(service.list(any())).thenReturn(List.of(summaryView()));

        mockMvc.perform(get("/api/v1/file-parsing/profiles")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].profileId").value("7001"))
                .andExpect(jsonPath("$.data[0].profileCode").value("invoice"))
                .andExpect(jsonPath("$.data[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.data[0].rowVersionNo").value("2"))
                .andExpect(jsonPath("$.data[0].summaryColumns[0].key").value("reference"))
                .andExpect(jsonPath("$.data[0].summaryColumns[0].title").value("Reference"))
                .andExpect(jsonPath("$.data[0].summaryColumns[0].width").value(180));

        verify(service).list(any());
        assertAuthorization("file-parsing:profile:read");
    }

    @Test
    void getsCreatesSavesValidatesAndPublishesProfileWithCurrentContextOnly() throws Exception {
        when(service.get(any(), eq("invoice"))).thenReturn(detailView(FileParseProfile.Status.ACTIVE));
        when(service.create(any(), any())).thenReturn(detailView(FileParseProfile.Status.DRAFT));
        when(service.saveDraft(any(), any())).thenReturn(versionView(FileParseProfileVersion.Status.DRAFT, 0L));
        when(service.validateDraft(any(), eq("invoice"))).thenReturn(FileParseProfileValidationResult.ok());
        when(service.publishDraft(any(), any())).thenReturn(detailView(FileParseProfile.Status.ACTIVE));

        mockMvc.perform(get("/api/v1/file-parsing/profiles/invoice")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profileCode").value("invoice"))
                .andExpect(jsonPath("$.data.currentVersion.versionNo").value(1));
        assertAuthorization("file-parsing:profile:read");

        mockMvc.perform(post("/api/v1/file-parsing/profiles")
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validCreatePayload()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profileCode").value("invoice"));
        assertAuthorization("file-parsing:profile:write");

        mockMvc.perform(put("/api/v1/file-parsing/profiles/invoice/draft")
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validSavePayload()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DRAFT"));
        assertAuthorization("file-parsing:profile:write");

        mockMvc.perform(post("/api/v1/file-parsing/profiles/invoice/draft/validate")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(true));
        assertAuthorization("file-parsing:profile:write");

        mockMvc.perform(post("/api/v1/file-parsing/profiles/invoice/draft/publish")
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersionNo\":\"0\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        assertAuthorization("file-parsing:profile:publish");

        ArgumentCaptor<FileParseProfileManagementApplicationService.SaveDraftCommand> saveCaptor =
                ArgumentCaptor.forClass(FileParseProfileManagementApplicationService.SaveDraftCommand.class);
        verify(service).saveDraft(any(), saveCaptor.capture());
        assertThat(saveCaptor.getValue().profileCode()).isEqualTo("invoice");
        assertThat(saveCaptor.getValue().expectedVersionNo()).isZero();
    }

    @Test
    void createsDraftAndTogglesProfileWithSeparateDisablePermission() throws Exception {
        when(service.createDraft(any(), eq("invoice"))).thenReturn(detailView(FileParseProfile.Status.ACTIVE));
        when(service.disable(any(), eq("invoice"), eq(2L))).thenReturn(detailView(FileParseProfile.Status.DISABLED));
        when(service.enable(any(), eq("invoice"), eq(2L))).thenReturn(detailView(FileParseProfile.Status.ACTIVE));

        mockMvc.perform(post("/api/v1/file-parsing/profiles/invoice/draft")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk());
        assertAuthorization("file-parsing:profile:write");

        mockMvc.perform(post("/api/v1/file-parsing/profiles/invoice/disable")
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersionNo\":\"2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISABLED"));
        assertAuthorization("file-parsing:profile:disable");

        mockMvc.perform(post("/api/v1/file-parsing/profiles/invoice/enable")
                        .header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersionNo\":\"2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        assertAuthorization("file-parsing:profile:disable");
    }

    @Test
    void rejectsCustomerBearerAndApiKey() throws Exception {
        mockMvc.perform(get("/api/v1/file-parsing/profiles")
                        .header(HttpHeaders.AUTHORIZATION, bearer(customerContext())))
                .andExpect(status().isForbidden());

        when(apiKeyApplicationService.authenticateApiKey(any()))
                .thenReturn(apiKeyContext());

        mockMvc.perform(get("/api/v1/file-parsing/profiles")
                        .header(HttpHeaders.AUTHORIZATION, "ApiKey file-parse-profile-key"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(service);
    }

    private void assertAuthorization(String permissionCode) {
        ArgumentCaptor<AuthorizationRequest> captor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, org.mockito.Mockito.atLeastOnce()).authorize(any(), captor.capture());
        AuthorizationRequest request = captor.getAllValues().getLast();
        assertThat(request.permissionCode()).isEqualTo(permissionCode);
        assertThat(request.resourceCode()).isEqualTo("file-parsing:profile");
        assertThat(request.requiredScope()).isEqualTo(DataScopeType.ALL);
    }

    private static FileParseProfileSummaryView summaryView() {
        return new FileParseProfileSummaryView(
                7001L,
                "invoice",
                "Invoice Parser",
                "invoice-handler",
                7101L,
                FileParseProfile.Status.ACTIVE,
                2L,
                List.of(new FileParseSummaryColumn("reference", "Reference", 180))
        );
    }

    private static FileParseProfileDetailView detailView(FileParseProfile.Status status) {
        FileParseProfileVersionView current = versionView(FileParseProfileVersion.Status.PUBLISHED, 1L);
        Optional<FileParseProfileVersionView> currentVersion =
                status == FileParseProfile.Status.DRAFT ? Optional.empty() : Optional.of(current);
        Optional<FileParseProfileVersionView> draftVersion =
                status == FileParseProfile.Status.DRAFT
                        ? Optional.of(versionView(FileParseProfileVersion.Status.DRAFT, 0L))
                        : Optional.empty();
        return new FileParseProfileDetailView(
                7001L,
                "invoice",
                "Invoice Parser",
                "invoice-handler",
                status == FileParseProfile.Status.DRAFT ? null : 7101L,
                status,
                2L,
                currentVersion,
                draftVersion,
                draftVersion.map(List::of).orElseGet(() -> List.of(current))
        );
    }

    private static FileParseProfileVersionView versionView(
            FileParseProfileVersion.Status status,
            long rowVersionNo
    ) {
        return new FileParseProfileVersionView(
                7101L,
                7001L,
                "invoice",
                1,
                "invoice-handler",
                status,
                inputPolicy(),
                stageConfig(),
                outputSchema(),
                new FileParseProfileDefinition.QualityPolicy(80),
                new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(7),
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                rowVersionNo
        );
    }

    private static FileParseProfileDefinition.InputPolicy inputPolicy() {
        return new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 1, 1000);
    }

    private static List<FileParseProfileDefinition.StageDefinition> stageConfig() {
        return List.of(
                stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", 5),
                stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", 20),
                stage(FileParseStageCode.EXTRACT, "document.extract", 45),
                stage(FileParseStageCode.NORMALIZE, "builtin.normalize", 10),
                stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", 5),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", 5),
                stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", 10)
        );
    }

    private static FileParseProfileDefinition.StageDefinition stage(
            FileParseStageCode stageCode,
            String processorCode,
            int weight
    ) {
        return new FileParseProfileDefinition.StageDefinition(
                stageCode,
                processorCode,
                stageCode == FileParseStageCode.BUSINESS_MATCH ? "2" : "1",
                "local-only-v1",
                weight,
                false,
                Map.of()
        );
    }

    private static ObjectNode outputSchema() {
        ObjectNode schema = OBJECT_MAPPER.createObjectNode();
        schema.put("type", "object");
        schema.set("properties", OBJECT_MAPPER.createObjectNode());
        return schema;
    }

    private static String validCreatePayload() {
        return """
                {
                  "profileCode": "invoice",
                  "displayName": "Invoice Parser",
                  "businessHandlerCode": "invoice-handler",
                  "inputPolicy": {
                    "allowedContentTypes": ["image/png"],
                    "maxBytes": 1024,
                    "maxPages": 1,
                    "maxPixelsPerPage": 1000
                  },
                  "stageConfig": [
                    {"stageCode":"INPUT_VALIDATE","processorCode":"builtin.input-validate","processorVersion":"1","routePolicyCode":"local-only-v1","weight":5,"skipped":false,"safeParameters":{}},
                    {"stageCode":"PREPROCESS","processorCode":"builtin.document-preprocess","processorVersion":"1","routePolicyCode":"local-only-v1","weight":20,"skipped":false,"safeParameters":{}},
                    {"stageCode":"EXTRACT","processorCode":"document.extract","processorVersion":"1","routePolicyCode":"local-only-v1","weight":45,"skipped":false,"safeParameters":{}},
                    {"stageCode":"NORMALIZE","processorCode":"builtin.normalize","processorVersion":"1","routePolicyCode":"local-only-v1","weight":10,"skipped":false,"safeParameters":{}},
                    {"stageCode":"BUSINESS_MATCH","processorCode":"business-handler.match","processorVersion":"2","routePolicyCode":"local-only-v1","weight":5,"skipped":false,"safeParameters":{}},
                    {"stageCode":"BUSINESS_VALIDATE","processorCode":"business-handler.validate","processorVersion":"1","routePolicyCode":"local-only-v1","weight":5,"skipped":false,"safeParameters":{}},
                    {"stageCode":"BUILD_CANDIDATE","processorCode":"builtin.build-candidate","processorVersion":"1","routePolicyCode":"local-only-v1","weight":10,"skipped":false,"safeParameters":{}}
                  ],
                  "outputSchema": {"type":"object","properties":{}},
                  "qualityPolicy": {"minQualityScore": 80},
                  "reviewPolicy": {"required": true},
                  "retentionPolicy": {"intermediateDays": 7}
                }
                """;
    }

    private static String validSavePayload() {
        return """
                {
                  "businessHandlerCode": "invoice-handler",
                  "inputPolicy": {
                    "allowedContentTypes": ["image/png"],
                    "maxBytes": 1024,
                    "maxPages": 1,
                    "maxPixelsPerPage": 1000
                  },
                  "stageConfig": [
                    {"stageCode":"INPUT_VALIDATE","processorCode":"builtin.input-validate","processorVersion":"1","routePolicyCode":"local-only-v1","weight":5,"skipped":false,"safeParameters":{}},
                    {"stageCode":"PREPROCESS","processorCode":"builtin.document-preprocess","processorVersion":"1","routePolicyCode":"local-only-v1","weight":20,"skipped":false,"safeParameters":{}},
                    {"stageCode":"EXTRACT","processorCode":"document.extract","processorVersion":"1","routePolicyCode":"local-only-v1","weight":45,"skipped":false,"safeParameters":{}},
                    {"stageCode":"NORMALIZE","processorCode":"builtin.normalize","processorVersion":"1","routePolicyCode":"local-only-v1","weight":10,"skipped":false,"safeParameters":{}},
                    {"stageCode":"BUSINESS_MATCH","processorCode":"business-handler.match","processorVersion":"2","routePolicyCode":"local-only-v1","weight":5,"skipped":false,"safeParameters":{}},
                    {"stageCode":"BUSINESS_VALIDATE","processorCode":"business-handler.validate","processorVersion":"1","routePolicyCode":"local-only-v1","weight":5,"skipped":false,"safeParameters":{}},
                    {"stageCode":"BUILD_CANDIDATE","processorCode":"builtin.build-candidate","processorVersion":"1","routePolicyCode":"local-only-v1","weight":10,"skipped":false,"safeParameters":{}}
                  ],
                  "outputSchema": {"type":"object","properties":{}},
                  "qualityPolicy": {"minQualityScore": 80},
                  "reviewPolicy": {"required": true},
                  "retentionPolicy": {"intermediateDays": 7},
                  "expectedVersionNo": "0"
                }
                """;
    }
}
