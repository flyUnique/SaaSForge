package io.saasforge.app.workflow.web;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.iam.application.AuthenticateApiKeyCommand;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.form.WorkflowFormException;
import io.saasforge.workflow.core.form.WorkflowFormFieldError;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.template.CreateWorkflowTemplateDraftCommand;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogItem;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogPage;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;
import io.saasforge.workflow.core.template.WorkflowTemplateVersionItem;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = WorkflowTemplateController.class,
        properties = {
                "saasforge.auth.token-secret=workflow-template-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class WorkflowTemplateWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private WorkflowTemplateManagementUseCase useCase;

    @Test
    void detailReturnsExecutionAndEditorRevisionDigests() throws Exception {
        when(useCase.get(any(), any(), any(Integer.class), org.mockito.ArgumentMatchers.eq(io.saasforge.metadata.MetadataScope.TENANT))).thenReturn(template(WorkflowTemplateStatus.DRAFT));
        mockMvc.perform(get("/api/v1/workflow/templates/company-registration/versions/1?metadataScope=TENANT")
                        .header("Authorization", "Bearer " + token(sysUserContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.scope").doesNotExist())
                .andExpect(jsonPath("$.data.authoringDigest").value(org.hamcrest.Matchers.startsWith("sha256:")))
                .andExpect(jsonPath("$.data.revisionDigest").value(org.hamcrest.Matchers.startsWith("sha256:")));
    }

    @Test
    void guardedPublishForwardsExpectedRevisionAndTrustedContext() throws Exception {
        String digest = "sha256:" + "a".repeat(64);
        when(useCase.publish(any(), any(), any(Integer.class), any(), any(), any()))
                .thenReturn(template(WorkflowTemplateStatus.PUBLISHED));
        mockMvc.perform(post("/api/v1/workflow/templates/company-registration/versions/1/publish")
                        .header("Authorization", "Bearer " + token(sysUserContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"metadataScope\":\"TENANT\",\"expectedAuthoringDigest\":\"" + digest + "\",\"expectedRevisionDigest\":\"" + digest + "\"}"))
                .andExpect(status().isOk());
        ArgumentCaptor<SecurityContext> context = ArgumentCaptor.forClass(SecurityContext.class);
        verify(useCase).publish(context.capture(), org.mockito.ArgumentMatchers.eq("company-registration"), org.mockito.ArgumentMatchers.eq(1), org.mockito.ArgumentMatchers.eq(io.saasforge.metadata.MetadataScope.TENANT), org.mockito.ArgumentMatchers.eq(digest), org.mockito.ArgumentMatchers.eq(digest));
        assertThat(context.getValue().tenantId()).isEqualTo(1001L);
    }

    @Test
    void createDraftUsesTenantFromSecurityContext() throws Exception {
        when(useCase.createDraft(any())).thenReturn(template(WorkflowTemplateStatus.DRAFT));

        mockMvc.perform(post("/api/v1/workflow/templates/company-registration/drafts")
                        .header("Authorization", "Bearer " + token(sysUserContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validDraftJson()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.flowCode").value("company-registration"))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.scope").doesNotExist())
                .andExpect(jsonPath("$.data.tenantId").doesNotExist())
                .andExpect(jsonPath("$.data.nodes[0].id").doesNotExist());

        ArgumentCaptor<io.saasforge.workflow.core.template.CreateWorkflowTemplateDraftCommand> command =
                ArgumentCaptor.forClass(
                        io.saasforge.workflow.core.template.CreateWorkflowTemplateDraftCommand.class
                );
        verify(useCase).createDraft(command.capture());
        assertThat(command.getValue().context().tenantId()).isEqualTo(1001L);
        assertThat(command.getValue().flowCode()).isEqualTo("company-registration");
    }

    @Test
    void createsGraphDraftAndReturnsGraphDefinition() throws Exception {
        WorkflowTemplate graphTemplate = graphTemplate(WorkflowTemplateStatus.DRAFT);
        when(useCase.createDraft(any())).thenReturn(graphTemplate);

        mockMvc.perform(post("/api/v1/workflow/templates/agent-onboarding/drafts")
                        .header("Authorization", "Bearer " + token(sysUserContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(graphDraftJson()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.flowCode").value("agent-onboarding"))
                .andExpect(jsonPath("$.data.flowMode").value("GRAPH"))
                .andExpect(jsonPath("$.data.graphDefinition.edges[0].edgeKey").value("start_to_form"))
                .andExpect(jsonPath("$.data.graphDefinition.designerPayload.nodes.start.x").value(80));

        ArgumentCaptor<CreateWorkflowTemplateDraftCommand> command =
                ArgumentCaptor.forClass(CreateWorkflowTemplateDraftCommand.class);
        verify(useCase).createDraft(command.capture());
        assertThat(command.getValue().flowMode()).isEqualTo(WorkflowFlowMode.GRAPH);
        assertThat(command.getValue().graphDefinition().edges()).hasSize(1);
        assertThat(command.getValue().graphDefinition().designerPayload()).containsKey("nodes");
    }

    @ParameterizedTest
    @EnumSource(value = MetadataScope.class, names = {"APP", "TENANT"})
    void listsTemplatesWithExplicitMetadataScope(MetadataScope scope) throws Exception {
        when(useCase.page(any(), any())).thenReturn(new WorkflowTemplateCatalogPage(
                List.of(new WorkflowTemplateCatalogItem(scope,
                        "agent-onboarding",
                        "Agent onboarding",
                        WorkflowFlowMode.GRAPH,
                        3,
                        WorkflowTemplateStatus.DRAFT,
                        2,
                        Instant.parse("2026-08-26T08:00:00Z"),
                        Instant.parse("2026-08-26T09:00:00Z")
                )),
                1,
                1,
                20
        ));

        mockMvc.perform(get("/api/v1/workflow/templates")
                        .param("metadataScope", scope.name())
                        .param("pageNo", "1").param("pageSize", "20")
                        .param("flowMode", "GRAPH").param("keyword", "agent")
                        .header("Authorization", "Bearer " + token(sysUserContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].metadataScope").value(scope.name()))
                .andExpect(jsonPath("$.data.items[0].scope").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].resourceScope").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].flowCode").value("agent-onboarding"))
                .andExpect(jsonPath("$.data.items[0].flowName").value("Agent onboarding"))
                .andExpect(jsonPath("$.data.items[0].flowMode").value("GRAPH"))
                .andExpect(jsonPath("$.data.items[0].latestVersion").value(3))
                .andExpect(jsonPath("$.data.items[0].latestStatus").value("DRAFT"))
                .andExpect(jsonPath("$.data.items[0].publishedVersion").value(2))
                .andExpect(jsonPath("$.data.items[0].publishedAt").isString())
                .andExpect(jsonPath("$.data.items[0].updatedAt").isString())
                .andExpect(jsonPath("$.data.total").value("1"))
                .andExpect(jsonPath("$.data.pageNo").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(20));

        ArgumentCaptor<io.saasforge.workflow.core.template.WorkflowTemplateCatalogQuery> query =
                ArgumentCaptor.forClass(io.saasforge.workflow.core.template.WorkflowTemplateCatalogQuery.class);
        verify(useCase).page(any(), query.capture());
        assertThat(query.getValue().scope()).isEqualTo(scope);
    }

    @ParameterizedTest
    @EnumSource(value = MetadataScope.class, names = {"APP", "TENANT"})
    void listsTemplateVersionsWithExplicitMetadataScope(MetadataScope scope) throws Exception {
        when(useCase.listVersions(any(), any(), org.mockito.ArgumentMatchers.eq(scope))).thenReturn(List.of(new WorkflowTemplateVersionItem(scope,
                "agent-onboarding",
                2,
                WorkflowFlowMode.GRAPH,
                WorkflowTemplateStatus.PUBLISHED,
                Instant.parse("2026-08-26T08:00:00Z"),
                Instant.parse("2026-08-26T09:00:00Z")
        )));

        mockMvc.perform(get("/api/v1/workflow/templates/agent-onboarding/versions")
                        .param("metadataScope", scope.name())
                        .header("Authorization", "Bearer " + token(sysUserContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].metadataScope").value(scope.name()))
                .andExpect(jsonPath("$.data[0].scope").doesNotExist())
                .andExpect(jsonPath("$.data[0].resourceScope").doesNotExist())
                .andExpect(jsonPath("$.data[0].flowCode").value("agent-onboarding"))
                .andExpect(jsonPath("$.data[0].version").value(2))
                .andExpect(jsonPath("$.data[0].flowMode").value("GRAPH"))
                .andExpect(jsonPath("$.data[0].status").value("PUBLISHED"))
                .andExpect(jsonPath("$.data[0].publishedAt").isString())
                .andExpect(jsonPath("$.data[0].updatedAt").isString());

        verify(useCase).listVersions(any(), org.mockito.ArgumentMatchers.eq("agent-onboarding"),
                org.mockito.ArgumentMatchers.eq(scope));
    }

    @Test
    void listsDraftWithoutInventingPublishedVersionOrTime() throws Exception {
        when(useCase.page(any(), any())).thenReturn(new WorkflowTemplateCatalogPage(
                List.of(new WorkflowTemplateCatalogItem(MetadataScope.APP, "draft", "Draft",
                        WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT,
                        null, null, Instant.parse("2026-08-26T09:00:00Z"))),
                1, 1, 20
        ));

        mockMvc.perform(get("/api/v1/workflow/templates?metadataScope=APP")
                        .header("Authorization", "Bearer " + token(sysUserContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].metadataScope").value("APP"))
                .andExpect(jsonPath("$.data.items[0].publishedVersion").isEmpty())
                .andExpect(jsonPath("$.data.items[0].publishedAt").isEmpty())
                .andExpect(jsonPath("$.data.items[0].scope").doesNotExist());
    }

    @Test
    void preservesEmptyCatalogAndVersionLists() throws Exception {
        when(useCase.page(any(), any())).thenReturn(new WorkflowTemplateCatalogPage(List.of(), 0, 1, 20));
        when(useCase.listVersions(any(), any(), any())).thenReturn(List.of());
        String bearer = "Bearer " + token(sysUserContext());

        mockMvc.perform(get("/api/v1/workflow/templates?metadataScope=APP")
                        .header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.total").value("0"))
                .andExpect(jsonPath("$.data.hasNext").value(false));
        mockMvc.perform(get("/api/v1/workflow/templates/missing/versions?metadataScope=APP")
                        .header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void validatesGraphDraftWithoutSaving() throws Exception {
        when(useCase.validateDraft(any())).thenReturn(WorkflowTemplateValidationResult.success());

        mockMvc.perform(post("/api/v1/workflow/templates/validate")
                        .header("Authorization", "Bearer " + token(sysUserContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(graphDraftJson()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(true));

        verify(useCase).validateDraft(any());
        verify(useCase, times(0)).createDraft(any());
        verify(useCase, times(0)).updateDraft(any());
    }

    @Test
    void supportsGetUpdatePublishAndArchiveRoutesUsingPathIdentity() throws Exception {
        WorkflowTemplate draft = template(WorkflowTemplateStatus.DRAFT);
        when(useCase.get(any(), any(), any(Integer.class), org.mockito.ArgumentMatchers.eq(io.saasforge.metadata.MetadataScope.TENANT))).thenReturn(draft);
        when(useCase.updateDraft(any())).thenReturn(draft);
        when(useCase.publish(any(), any(), any(Integer.class), any(), any(), any()))
                .thenReturn(template(WorkflowTemplateStatus.PUBLISHED));
        when(useCase.archive(any(), any(), any(Integer.class), org.mockito.ArgumentMatchers.eq(io.saasforge.metadata.MetadataScope.TENANT)))
                .thenReturn(template(WorkflowTemplateStatus.ARCHIVED));
        String token = token(sysUserContext());

        mockMvc.perform(get("/api/v1/workflow/templates/company-registration/versions/1?metadataScope=TENANT")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.scope").doesNotExist())
                .andExpect(jsonPath("$.data.flowCode").value("company-registration"));
        mockMvc.perform(put("/api/v1/workflow/templates/company-registration/versions/1")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validDraftJson()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.scope").doesNotExist());
        mockMvc.perform(post("/api/v1/workflow/templates/company-registration/versions/1/publish")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"metadataScope\":\"TENANT\",\"expectedAuthoringDigest\":\"sha256:" + "a".repeat(64) + "\",\"expectedRevisionDigest\":\"sha256:" + "a".repeat(64) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.scope").doesNotExist())
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"));
        mockMvc.perform(post("/api/v1/workflow/templates/company-registration/versions/1/archive?metadataScope=TENANT")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metadataScope").value("TENANT"))
                .andExpect(jsonPath("$.data.scope").doesNotExist())
                .andExpect(jsonPath("$.data.status").value("ARCHIVED"));

        ArgumentCaptor<io.saasforge.workflow.core.template.UpdateWorkflowTemplateDraftCommand> update =
                ArgumentCaptor.forClass(
                        io.saasforge.workflow.core.template.UpdateWorkflowTemplateDraftCommand.class
                );
        verify(useCase).updateDraft(update.capture());
        assertThat(update.getValue().flowCode()).isEqualTo("company-registration");
        assertThat(update.getValue().version()).isEqualTo(1);
        ArgumentCaptor<AuthorizationRequest> authorization = ArgumentCaptor.forClass(
                AuthorizationRequest.class
        );
        verify(authorizationPort, times(4)).authorize(any(), authorization.capture());
        assertThat(authorization.getAllValues())
                .extracting(AuthorizationRequest::permissionCode)
                .containsExactly(
                        "workflow:template:edit",
                        "workflow:template:edit",
                        "workflow:template:publish",
                        "workflow:template:publish"
                );
        assertThat(authorization.getAllValues())
                .extracting(AuthorizationRequest::requiredScope)
                .containsOnly(DataScopeType.ALL);
    }

    @Test
    void rejectsNonSysUserAndApiKeyAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/workflow/templates/company-registration/versions/1?metadataScope=TENANT")
                        .header("Authorization", "Bearer " + token(workflowCustomerContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_PRINCIPAL_DENIED"));

        when(apiKeyApplicationService.authenticateApiKey(any(AuthenticateApiKeyCommand.class)))
                .thenReturn(workflowApiKeyContext());
        mockMvc.perform(get("/api/v1/workflow/templates/company-registration/versions/1?metadataScope=TENANT")
                        .header("X-Api-Key", "template-key"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
    }

    @Test
    void returnsStructuredFormSchemaErrors() throws Exception {
        when(useCase.createDraft(any())).thenThrow(WorkflowFormException.validationFailed(List.of(
                new WorkflowFormFieldError("fields[0].key", "DUPLICATE_FIELD", "field key must be unique")
        )));

        mockMvc.perform(post("/api/v1/workflow/templates/company-registration/drafts")
                        .header("Authorization", "Bearer " + token(sysUserContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validDraftJson()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("WORKFLOW_FORM_VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.fieldErrors[0].field").value("fields[0].key"))
                .andExpect(jsonPath("$.details.fieldErrors[0].code").value("DUPLICATE_FIELD"));
    }

    private SecurityContext sysUserContext() {
        return context(PrincipalType.SYS_USER, AuthenticationMethod.BEARER);
    }

    private SecurityContext workflowCustomerContext() {
        return context(PrincipalType.CUSTOMER, AuthenticationMethod.BEARER);
    }

    private SecurityContext workflowApiKeyContext() {
        return context(PrincipalType.SYS_USER, AuthenticationMethod.API_KEY);
    }

    private SecurityContext context(PrincipalType principalType, AuthenticationMethod authenticationMethod) {
        return new SecurityContext(
                new TenantContext(1001L, "platform", "PLATFORM", "Platform", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                Set.of(1001L),
                new io.saasforge.security.SecurityActor(principalType, 9001L, "Actor", principalType == io.saasforge.security.PrincipalType.SYS_USER ? "INTERNAL" : null),
                Set.of("ADMIN"),
                Set.of("workflow:template:edit", "workflow:template:publish"),
                List.of(new SecurityDataScope("workflow:template", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-template-web",
                authenticationMethod
        );
    }

    private WorkflowTemplate template(WorkflowTemplateStatus status) {
        return new WorkflowTemplate(null, 1L, 1001L, "company-registration", "Company registration", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, status, null, List.of(new WorkflowNodeTemplate("company", "Company", io.saasforge.workflow.core.graph.WorkflowNodeType.FORM, WorkflowOwnerType.CUSTOMER, "workflow.form", 10, true, Map.of("mode", "sequence"), Map.of("actions", List.of("save_draft", "submit")), Map.of("form", Map.of("formCode", "company_registration", "schemaVersion", 1)), Map.of())), Map.of(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty(), Map.of(), null, null, status == WorkflowTemplateStatus.DRAFT ? null : Instant.parse("2026-07-15T08:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowTemplateWebMvcTest"), java.time.Instant.EPOCH));
    }

    private WorkflowTemplate graphTemplate(WorkflowTemplateStatus status) {
        return new WorkflowTemplate(null, 1L, 1001L, "agent-onboarding", "Agent onboarding", WorkflowFlowMode.GRAPH, 1, status, null, List.of(
                        node("start", "Start", WorkflowOwnerType.PLATFORM, Map.of("nodeType", "START")),
                        node("collect", "Collect", WorkflowOwnerType.CUSTOMER, Map.of("nodeType", "FORM"))
                ), Map.of(), new WorkflowGraphDefinition(
                        List.of(new WorkflowGraphEdge("start_to_form", "start", "success", "collect", Map.of())),
                        Map.of("maxNodeExecutions", 100),
                        Map.of("nodes", Map.of("start", Map.of("x", 80, "y", 120)))
                ), Map.of(), null, null, status == WorkflowTemplateStatus.DRAFT ? null : Instant.parse("2026-08-26T08:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowTemplateWebMvcTest"), java.time.Instant.EPOCH));
    }

    private WorkflowNodeTemplate node(
            String key,
            String name,
            WorkflowOwnerType ownerType,
            Map<String, Object> extension
    ) {
        return new WorkflowNodeTemplate(key, name, io.saasforge.workflow.core.graph.WorkflowNodeType.valueOf((String) extension.get("nodeType")), ownerType, "workflow.node", key.equals("start") ? 10 : 20, true, Map.of(), Map.of("actions", List.of("submit")), Map.of(), extension);
    }

    private String validDraftJson() {
        return """
                {
                  "expectedAuthoringDigest": "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                  "expectedRevisionDigest": "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                  "metadataScope": "TENANT",
                  "flowName": "Company registration",
                  "flowMode": "GRAPH",
                  "graphDefinition": {"edges": [], "limits": {}, "designerPayload": {}},
                  "nodes": [
                    {
                      "nodeKey": "company",
                      "nodeName": "Company",
                      "nodeType": "FORM",
                      "ownerType": "CUSTOMER",
                      "viewCode": "workflow.form",
                      "sortNo": 10,
                      "required": true,
                      "nextRules": {"mode": "sequence"},
                      "actionSchema": {"actions": ["save_draft", "submit"]},
                      "config": {
                        "form": {
                          "formCode": "company_registration",
                          "schemaVersion": 1,
                          "fields": []
                        }
                      },
                      "extension": {}
                    }
                  ]
                }
                """;
    }

    private String graphDraftJson() {
        return """
                {
                  "metadataScope": "TENANT",
                  "flowName": "Agent onboarding",
                  "flowMode": "GRAPH",
                  "nodes": [
                    {
                      "nodeKey": "start",
                      "nodeName": "Start",
                      "nodeType": "START",
                      "ownerType": "PLATFORM",
                      "viewCode": "workflow.node",
                      "sortNo": 10,
                      "required": true,
                      "nextRules": {},
                      "actionSchema": {"actions": ["submit"]},
                      "config": {},
                      "extension": {"nodeType": "START"}
                    },
                    {
                      "nodeKey": "collect",
                      "nodeName": "Collect",
                      "nodeType": "FORM",
                      "ownerType": "CUSTOMER",
                      "viewCode": "workflow.node",
                      "sortNo": 20,
                      "required": true,
                      "nextRules": {},
                      "actionSchema": {"actions": ["submit"]},
                      "config": {},
                      "extension": {"nodeType": "FORM"}
                    }
                  ],
                  "graphDefinition": {
                    "edges": [
                      {
                        "edgeKey": "start_to_form",
                        "sourceNodeKey": "start",
                        "sourcePort": "success",
                        "targetNodeKey": "collect",
                        "inputMapping": {}
                      }
                    ],
                    "limits": {"maxNodeExecutions": 100},
                    "designerPayload": {
                      "nodes": {"start": {"x": 80, "y": 120}}
                    }
                  }
                }
                """;
    }
}
