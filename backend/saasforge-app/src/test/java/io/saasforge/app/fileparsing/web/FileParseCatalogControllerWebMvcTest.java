package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.fileparsing.application.catalog.FileParseCapabilityCatalogQueryService;
import io.saasforge.fileparsing.application.catalog.FileParseCapabilityCatalogQueryService.BusinessHandlerOption;
import io.saasforge.fileparsing.application.catalog.FileParseCapabilityCatalogQueryService.FileParseCapabilityCatalog;
import io.saasforge.fileparsing.application.catalog.FileParseCapabilityCatalogQueryService.ProcessorOption;
import io.saasforge.fileparsing.application.catalog.FileParseCapabilityCatalogQueryService.RoutePolicyOption;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpHeaders;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = FileParseCatalogController.class,
        properties = {
                "saasforge.auth.token-secret=file-parse-catalog-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
@org.springframework.context.annotation.Import(io.saasforge.expression.aviator.autoconfigure.AviatorExpressionProviderAutoConfiguration.class)
class FileParseCatalogControllerWebMvcTest extends AbstractWebMvcSliceTest {

    @org.springframework.context.annotation.Import(io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas.class)
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class StageSchemasConfiguration { }

    @Test
    void flowStageSchemaCatalogUsesTheActualRegisteredContractAndExistingReadPermission() throws Exception {
        mockMvc.perform(get("/api/v1/file-parsing/catalog/flow-stage-schemas")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(13))
                .andExpect(jsonPath("$.data[?(@.stage == 'EXTRACT')].input.schema.properties.pages['x-flow-port']").value("PAGE_MANIFEST"))
                .andExpect(jsonPath("$.data[?(@.stage == 'EXTRACT')].output.schema.type").value("object"));
        assertAuthorization("file-parsing:profile:read");
        org.mockito.Mockito.verifyNoInteractions(service, tools);
    }

    @Test
    void flowStageSchemaCatalogRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/file-parsing/catalog/flow-stage-schemas"))
                .andExpect(status().isUnauthorized());
        org.mockito.Mockito.verifyNoInteractions(service, tools);
    }

    @Test
    void expressionCatalogReportsTheActualSafeV1BooleanCapability() throws Exception {
        mockMvc.perform(get("/api/v1/file-parsing/catalog/expressions").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].coordinates.providerCode").value("AVIATOR"))
                .andExpect(jsonPath("$.data[0].capabilities.supportedResultTypes.length()").value(1))
                .andExpect(jsonPath("$.data[0].capabilities.supportedResultTypes[0]").value("BOOLEAN"));
        org.mockito.Mockito.verifyNoInteractions(service);
    }


    @MockitoBean
    private FileParseCapabilityCatalogQueryService service;

    @MockitoBean
    private io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry tools;

    @Test
    void registeredToolCatalogIsPagedFilteredAndContainsNoRuntimeTransport() throws Exception {
        var empty = objectMapper.readTree("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}");
        var descriptor = new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor("test.inspect", "1", "a".repeat(64),
                Set.of(FileParseStageCode.EXTRACT), Set.of(FileParseExecutionTarget.IN_PROCESS), empty, empty, empty,
                io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.EffectClass.PURE,
                io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.ResourceLimits.defaults(), Set.of(),
                io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.ReplayContract.PURE_RECOMPUTE, Set.of(), Set.of(), "pure-value/v1",
                new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.RetryContract(Set.of(), 1, false, false), Set.of());
        when(service.tools(eq(tools), eq(FileParseStageCode.EXTRACT), eq(null), any())).thenReturn(
                new io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPage<>(
                        List.of(new FileParseCapabilityCatalogQueryService.ToolOption(descriptor, false)), 1, 1, 20));
        var result = mockMvc.perform(get("/api/v1/file-parsing/catalog/tools").param("stageCode", "EXTRACT")
                        .header(HttpHeaders.AUTHORIZATION, bearer())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].descriptor.code").value("test.inspect"))
                .andExpect(jsonPath("$.data.items[0].requiresTargetBinding").value(false))
                .andExpect(jsonPath("$.data.pageSize").value(20)).andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain("uploadUrl", "uploadHeaders", "leaseToken");
        assertAuthorization("file-parsing:profile:read");
    }

    @Test
    void catalogRejectsUnknownCapabilitiesAndOversizedPages() throws Exception {
        for (var parameter : List.of(new String[]{"pageSize", "101"}, new String[]{"capability", "NETWORK_IO"})) {
            mockMvc.perform(get("/api/v1/file-parsing/catalog/tools").param("stageCode", "EXTRACT").param(parameter[0], parameter[1])
                            .header(HttpHeaders.AUTHORIZATION, bearer())).andExpect(status().isBadRequest());
        }
        org.mockito.Mockito.verifyNoInteractions(service);
    }


    @Test
    void returnsRegisteredCapabilityCatalogWithReadPermission() throws Exception {
        when(service.catalog()).thenReturn(new FileParseCapabilityCatalog(
                List.of(new BusinessHandlerOption("platform.kyc")),
                List.of(new ProcessorOption(
                        "builtin.input-validate",
                        "1",
                        FileParseStageCode.INPUT_VALIDATE,
                        Set.of(FileParseExecutionTarget.IN_PROCESS),
                        false
                )),
                List.of(new RoutePolicyOption("local-only-v1")),
                List.of("application/pdf", "image/png")
        ));

        mockMvc.perform(get("/api/v1/file-parsing/catalog")
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.businessHandlers[0].handlerCode").value("platform.kyc"))
                .andExpect(jsonPath("$.data.processors[0].processorCode").value("builtin.input-validate"))
                .andExpect(jsonPath("$.data.processors[0].stageCode").value("INPUT_VALIDATE"))
                .andExpect(jsonPath("$.data.routePolicies[0].policyCode").value("local-only-v1"))
                .andExpect(jsonPath("$.data.contentTypes[0]").value("application/pdf"));

        verify(service).catalog();
        assertAuthorization("file-parsing:profile:read");
    }

    private void assertAuthorization(String permissionCode) {
        ArgumentCaptor<AuthorizationRequest> captor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, org.mockito.Mockito.atLeastOnce()).authorize(any(), captor.capture());
        AuthorizationRequest request = captor.getAllValues().getLast();
        assertThat(request.permissionCode()).isEqualTo(permissionCode);
        assertThat(request.resourceCode()).isEqualTo("file-parsing:profile");
        assertThat(request.requiredScope()).isEqualTo(DataScopeType.ALL);
    }
}
